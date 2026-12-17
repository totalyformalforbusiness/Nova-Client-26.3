package dev.nova.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/**
 * Nova Client for Minecraft 26.3 (Fabric). Everything lives in this one file.
 *
 * Modules: Sus Chunk scanner, Fullbright, player glow ESP, storage ESP, tracers,
 * chunk boxes, waypoints, radar. Open the menu with Right Shift.
 *
 * Everything here only reads data the server already sends to the client.
 */
public class NovaClient implements ClientModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("Nova");

    @Override
    public void onInitializeClient() {
        Waypoints.load();
        Menu.init();
        Fullbright.init();
        Esp.init();
        SusChunkModule.init();
        Visuals.init();
        Radar.init();
        LOG.info("[Nova] loaded");
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    // ------------------------------------------------------------------
    // Settings (module on/off flags)
    // ------------------------------------------------------------------
    public static final class Settings {
        public static boolean susChunk = true;
        public static boolean fullbright = false;
        public static boolean esp = false;          // glow outline on other players
        public static boolean storageEsp = false;   // boxes on storage blocks, through walls
        public static boolean tracers = false;      // lines to players and waypoints
        public static boolean chunkBoxes = true;    // boxes around suspicious chunks
        public static boolean waypoints = true;     // show saved waypoints
        public static boolean radar = true;         // small radar on the HUD
    }

    // ------------------------------------------------------------------
    // Scoring (no Minecraft types, easy to tune)
    // ------------------------------------------------------------------
    public static final class SusScore {
        public int storage;
        public int furnaces;
        public int hoppers;
        public int beds;

        public double score() {
            double s = 3.0 * Math.sqrt(storage)
                    + 2.0 * Math.sqrt(furnaces)
                    + 2.0 * Math.sqrt(beds)
                    + 1.0 * Math.sqrt(hoppers);
            int kinds = (storage > 0 ? 1 : 0) + (furnaces > 0 ? 1 : 0)
                    + (beds > 0 ? 1 : 0) + (hoppers > 0 ? 1 : 0);
            if (kinds >= 3) s += 4.0;
            return s;
        }

        public String level() {
            double s = score();
            if (s >= 20) return "LIKELY_BASE";
            if (s >= 12) return "SUSPICIOUS";
            if (s >= 6) return "MILD";
            return "CLEAN";
        }
    }

    // ------------------------------------------------------------------
    // Sus chunk scanner
    // ------------------------------------------------------------------
    public static final class SusChunkModule {

        public record Result(int chunkX, int chunkZ, double score, String level,
                             int storage, int furnaces, int hoppers, int beds) {}

        private static final double ALERT_THRESHOLD = 12.0;
        private static final int CHUNKS_PER_TICK = 4;

        private static final ConcurrentLinkedQueue<LevelChunk> QUEUE = new ConcurrentLinkedQueue<>();
        private static final Map<Long, Result> RESULTS = new ConcurrentHashMap<>();
        private static final Map<Long, Boolean> ALERTED = new ConcurrentHashMap<>();

        private SusChunkModule() {}

        public static void init() {
            ClientChunkEvents.CHUNK_LOAD.register((ClientLevel level, LevelChunk chunk) -> {
                if (Settings.susChunk) {
                    QUEUE.add(chunk);
                }
            });

            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.player == null || !Settings.susChunk) {
                    QUEUE.clear();
                    return;
                }
                for (int i = 0; i < CHUNKS_PER_TICK; i++) {
                    LevelChunk chunk = QUEUE.poll();
                    if (chunk == null) break;
                    scan(chunk);
                }
            });
        }

        private static void scan(LevelChunk chunk) {
            SusScore sc = new SusScore();

            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (be instanceof ChestBlockEntity
                        || be instanceof BarrelBlockEntity
                        || be instanceof ShulkerBoxBlockEntity) {
                    sc.storage++;
                } else if (be instanceof AbstractFurnaceBlockEntity) {
                    sc.furnaces++;
                } else if (be instanceof HopperBlockEntity) {
                    sc.hoppers++;
                }
            }

            int bedBlocks = 0;
            for (LevelChunkSection section : chunk.getSections()) {
                if (section == null || section.hasOnlyAir()) continue;
                if (!section.maybeHas(state -> state.is(BlockTags.BEDS))) continue;
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            if (section.getBlockState(x, y, z).is(BlockTags.BEDS)) bedBlocks++;
                        }
                    }
                }
            }
            sc.beds = bedBlocks / 2;

            int cx = chunk.getPos().x();
            int cz = chunk.getPos().z();
            Result r = new Result(cx, cz, sc.score(), sc.level(),
                    sc.storage, sc.furnaces, sc.hoppers, sc.beds);
            RESULTS.put(key(cx, cz), r);

            if (r.score() >= ALERT_THRESHOLD && ALERTED.putIfAbsent(key(cx, cz), true) == null) {
                LOG.info(String.format("[Nova] %s chunk at block (%d, %d): score %.1f "
                                + "(storage %d, furnaces %d, hoppers %d, beds %d)",
                        r.level(), cx * 16 + 8, cz * 16 + 8, r.score(),
                        r.storage(), r.furnaces(), r.hoppers(), r.beds()));
                append(r);
            }
        }

        public static List<Result> top(int n) {
            List<Result> all = new ArrayList<>(RESULTS.values());
            all.sort(Comparator.comparingDouble(Result::score).reversed());
            return all.subList(0, Math.min(n, all.size()));
        }

        private static void append(Result r) {
            try {
                Path file = FabricLoader.getInstance().getConfigDir().resolve("nova_suschunk.csv");
                if (!Files.exists(file)) {
                    Files.writeString(file, "chunkX,chunkZ,blockX,blockZ,score,level,storage,furnaces,hoppers,beds\n",
                            StandardOpenOption.CREATE);
                }
                String line = String.format("%d,%d,%d,%d,%.1f,%s,%d,%d,%d,%d%n",
                        r.chunkX(), r.chunkZ(), r.chunkX() * 16 + 8, r.chunkZ() * 16 + 8,
                        r.score(), r.level(), r.storage(), r.furnaces(), r.hoppers(), r.beds());
                Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                LOG.warn("[Nova] could not save results", e);
            }
        }
    }

    // ------------------------------------------------------------------
    // Fullbright: hidden local night vision effect
    // ------------------------------------------------------------------
    private static final class Fullbright {
        private static boolean applied = false;

        static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                LocalPlayer p = client.player;
                if (p == null) {
                    applied = false;
                    return;
                }
                if (Settings.fullbright) {
                    MobEffectInstance cur = p.getEffect(MobEffects.NIGHT_VISION);
                    if (cur == null || cur.getDuration() <= 220) {
                        p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 400, 0, false, false, false));
                    }
                    applied = true;
                } else if (applied) {
                    p.removeEffect(MobEffects.NIGHT_VISION);
                    applied = false;
                }
            });
        }
    }

    // ------------------------------------------------------------------
    // Player ESP: vanilla glow outline (client-side flag, visible through walls)
    // ------------------------------------------------------------------
    private static final class Esp {
        private static boolean applied = false;

        static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.level == null || client.player == null) {
                    applied = false;
                    return;
                }
                if (Settings.esp) {
                    for (var other : client.level.players()) {
                        if (other != client.player) {
                            other.setGlowingTag(true);
                        }
                    }
                    applied = true;
                } else if (applied) {
                    for (var other : client.level.players()) {
                        other.setGlowingTag(false);
                    }
                    applied = false;
                }
            });
        }
    }

    // ------------------------------------------------------------------
    // Waypoints (saved to config/nova_waypoints.txt)
    // ------------------------------------------------------------------
    public static final class Waypoints {
        public static final List<BlockPos> LIST = new CopyOnWriteArrayList<>();

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("nova_waypoints.txt");
        }

        static void load() {
            try {
                if (!Files.exists(file())) return;
                for (String line : Files.readAllLines(file())) {
                    String[] p = line.trim().split(",");
                    if (p.length == 3) {
                        LIST.add(new BlockPos(Integer.parseInt(p[0].trim()),
                                Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())));
                    }
                }
            } catch (Exception e) {
                LOG.warn("[Nova] could not load waypoints", e);
            }
        }

        private static void save() {
            try {
                StringBuilder sb = new StringBuilder();
                for (BlockPos p : LIST) {
                    sb.append(p.getX()).append(',').append(p.getY()).append(',').append(p.getZ()).append('\n');
                }
                Files.writeString(file(), sb.toString());
            } catch (IOException e) {
                LOG.warn("[Nova] could not save waypoints", e);
            }
        }

        public static void add(BlockPos pos) {
            LIST.add(pos);
            save();
        }

        public static void clear() {
            LIST.clear();
            save();
        }
    }

    // ------------------------------------------------------------------
    // World visuals via vanilla Gizmos (drawn through walls):
    // storage ESP, tracers, chunk boxes, waypoints
    // ------------------------------------------------------------------
    private static final class Visuals {

        private record StorageEntry(BlockPos pos, int stroke, int fill) {}

        private static final Map<Long, LevelChunk> LOADED = new ConcurrentHashMap<>();
        private static volatile ClientLevel lastLevel;
        private static volatile List<StorageEntry> storage = List.of();
        private static int tick = 0;

        private static final int RADIUS_CHUNKS = 8;

        static void init() {
            ClientChunkEvents.CHUNK_LOAD.register((ClientLevel level, LevelChunk chunk) -> {
                if (level != lastLevel) {
                    LOADED.clear();
                    lastLevel = level;
                }
                LOADED.put(key(chunk.getPos().x(), chunk.getPos().z()), chunk);
            });
            ClientChunkEvents.CHUNK_UNLOAD.register((ClientLevel level, LevelChunk chunk) ->
                    LOADED.remove(key(chunk.getPos().x(), chunk.getPos().z())));

            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.player == null) {
                    LOADED.clear();
                    storage = List.of();
                    return;
                }
                if (!Settings.storageEsp) {
                    if (!storage.isEmpty()) storage = List.of();
                    return;
                }
                if (++tick % 20 != 0) return;
                rebuildStorage(client.player);
            });

            LevelRenderEvents.BEFORE_GIZMOS.register(ctx -> render());
        }

        private static int fill(int argbStroke) {
            return (0x35 << 24) | (argbStroke & 0x00FFFFFF);
        }

        private static void rebuildStorage(LocalPlayer player) {
            int pcx = player.blockPosition().getX() >> 4;
            int pcz = player.blockPosition().getZ() >> 4;
            List<StorageEntry> out = new ArrayList<>();
            for (LevelChunk chunk : LOADED.values()) {
                int dx = chunk.getPos().x() - pcx;
                int dz = chunk.getPos().z() - pcz;
                if (Math.abs(dx) > RADIUS_CHUNKS || Math.abs(dz) > RADIUS_CHUNKS) continue;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    int color;
                    if (be instanceof EnderChestBlockEntity) color = 0xFFB000FF;
                    else if (be instanceof ChestBlockEntity) color = 0xFFFFA500;
                    else if (be instanceof BarrelBlockEntity) color = 0xFF9B6B3A;
                    else if (be instanceof ShulkerBoxBlockEntity) color = 0xFFFF55FF;
                    else if (be instanceof AbstractFurnaceBlockEntity) color = 0xFFBBBBBB;
                    else if (be instanceof HopperBlockEntity) color = 0xFF5588FF;
                    else if (be instanceof DispenserBlockEntity) color = 0xFF55FF55;
                    else if (be instanceof SpawnerBlockEntity) color = 0xFFFF3030;
                    else continue;
                    out.add(new StorageEntry(be.getBlockPos(), color, fill(color)));
                    if (out.size() >= 3000) break;
                }
            }
            storage = out;
        }

        private static void render() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.level == null) return;

            // Storage boxes
            if (Settings.storageEsp) {
                for (StorageEntry e : storage) {
                    Gizmos.cuboid(new AABB(e.pos()), GizmoStyle.strokeAndFill(e.stroke(), 2.0f, e.fill()))
                            .setAlwaysOnTop();
                }
            }

            // Boxes around suspicious chunks
            if (Settings.chunkBoxes) {
                double py = player.getY();
                for (SusChunkModule.Result r : SusChunkModule.top(10)) {
                    if (r.score() < 12.0) continue;
                    int color = r.score() >= 20.0 ? 0xFFFF3030 : 0xFFFFA030;
                    AABB box = new AABB(r.chunkX() * 16, py - 6, r.chunkZ() * 16,
                            r.chunkX() * 16 + 16, py + 10, r.chunkZ() * 16 + 16);
                    Gizmos.cuboid(box, GizmoStyle.stroke(color, 2.0f)).setAlwaysOnTop();
                }
            }

            // Waypoints: a box plus a tall marker line
            if (Settings.waypoints) {
                for (BlockPos wp : Waypoints.LIST) {
                    Vec3 c = Vec3.atCenterOf(wp);
                    Gizmos.cuboid(new AABB(wp), GizmoStyle.strokeAndFill(0xFF00E5FF, 2.0f, 0x3000E5FF))
                            .setAlwaysOnTop();
                    Gizmos.line(c, c.add(0.0, 40.0, 0.0), 0xFF00E5FF, 2.0f).setAlwaysOnTop();
                }
            }

            // Tracers to other players and waypoints
            if (Settings.tracers) {
                Vec3 start = player.getEyePosition().add(player.getLookAngle().scale(0.6));
                for (var other : mc.level.players()) {
                    if (other == player) continue;
                    Gizmos.line(start, other.getBoundingBox().getCenter(), 0xFFFFFFFF, 1.5f).setAlwaysOnTop();
                }
                if (Settings.waypoints) {
                    for (BlockPos wp : Waypoints.LIST) {
                        Gizmos.line(start, Vec3.atCenterOf(wp), 0xFF00E5FF, 1.5f).setAlwaysOnTop();
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Radar HUD (north is up): players, waypoints, suspicious chunks
    // ------------------------------------------------------------------
    private static final class Radar {
        static void init() {
            HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR,
                    Identifier.fromNamespaceAndPath("nova", "radar"),
                    (graphics, delta) -> draw(graphics));
        }

        private static void dot(GuiGraphicsExtractor g, int cx, int cy, int half,
                                double dx, double dz, int color) {
            int ox = (int) Math.round(dx);
            int oz = (int) Math.round(dz);
            if (Math.abs(ox) > half - 2 || Math.abs(oz) > half - 2) return;
            g.fill(cx + ox - 1, cy + oz - 1, cx + ox + 2, cy + oz + 2, color);
        }

        static void draw(GuiGraphicsExtractor g) {
            if (!Settings.radar) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;

            int size = 84;
            int half = size / 2;
            int x0 = mc.getWindow().getGuiScaledWidth() - size - 6;
            int y0 = 6;
            int cx = x0 + half;
            int cy = y0 + half;
            final double scale = 0.25; // 1 pixel = 4 blocks

            g.fill(x0, y0, x0 + size, y0 + size, 0x90000000);
            g.fill(x0, y0, x0 + size, y0 + 1, 0xFFFFFFFF);
            g.fill(x0, y0 + size - 1, x0 + size, y0 + size, 0xFFFFFFFF);
            g.fill(x0, y0, x0 + 1, y0 + size, 0xFFFFFFFF);
            g.fill(x0 + size - 1, y0, x0 + size, y0 + size, 0xFFFFFFFF);

            double px = mc.player.getX();
            double pz = mc.player.getZ();

            for (SusChunkModule.Result r : SusChunkModule.top(10)) {
                if (r.score() < 12.0) continue;
                int color = r.score() >= 20.0 ? 0xFFFF3030 : 0xFFFFA030;
                dot(g, cx, cy, half, (r.chunkX() * 16 + 8 - px) * scale, (r.chunkZ() * 16 + 8 - pz) * scale, color);
            }
            if (Settings.waypoints) {
                for (BlockPos wp : Waypoints.LIST) {
                    dot(g, cx, cy, half, (wp.getX() + 0.5 - px) * scale, (wp.getZ() + 0.5 - pz) * scale, 0xFF00E5FF);
                }
            }
            for (var other : mc.level.players()) {
                if (other == mc.player) continue;
                dot(g, cx, cy, half, (other.getX() - px) * scale, (other.getZ() - pz) * scale, 0xFFFFFFFF);
            }

            g.fill(cx - 1, cy - 1, cx + 2, cy + 2, 0xFF55FF55);
            g.text(mc.font, "N", cx - 2, y0 + 2, 0xFFFFFFFF, true);
        }
    }

    // ------------------------------------------------------------------
    // Menu: Right Shift
    // ------------------------------------------------------------------
    private static final class Menu {
        private static KeyMapping openKey;

        static void init() {
            KeyMapping.Category category = KeyMapping.Category.register(
                    Identifier.fromNamespaceAndPath("nova", "nova_client"));

            openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                    "key.nova.open_menu",
                    InputConstants.Type.KEYBOARD,
                    InputConstants.KEY_RSHIFT,
                    category));

            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                while (openKey.consumeClick()) {
                    if (client.player != null) {
                        client.gui.setScreen(new MenuScreen());
                    }
                }
            });
        }
    }

    private static final class MenuScreen extends Screen {

        private record Toggle(String name, BooleanSupplier get, Runnable flip) {}

        MenuScreen() {
            super(Component.literal("Nova Client"));
        }

        private static Component label(String name, boolean on) {
            return Component.literal(name + ": " + (on ? "ON" : "OFF"));
        }

        @Override
        protected void init() {
            List<Toggle> toggles = List.of(
                    new Toggle("Sus Chunk", () -> Settings.susChunk, () -> Settings.susChunk = !Settings.susChunk),
                    new Toggle("Fullbright", () -> Settings.fullbright, () -> Settings.fullbright = !Settings.fullbright),
                    new Toggle("Player ESP", () -> Settings.esp, () -> Settings.esp = !Settings.esp),
                    new Toggle("Storage ESP", () -> Settings.storageEsp, () -> Settings.storageEsp = !Settings.storageEsp),
                    new Toggle("Tracers", () -> Settings.tracers, () -> Settings.tracers = !Settings.tracers),
                    new Toggle("Chunk Boxes", () -> Settings.chunkBoxes, () -> Settings.chunkBoxes = !Settings.chunkBoxes),
                    new Toggle("Waypoints", () -> Settings.waypoints, () -> Settings.waypoints = !Settings.waypoints),
                    new Toggle("Radar", () -> Settings.radar, () -> Settings.radar = !Settings.radar)
            );

            int left = this.width / 2 - 125;
            int base = this.height / 2 - 60;

            for (int i = 0; i < toggles.size(); i++) {
                final Toggle t = toggles.get(i);
                int x = left + (i % 2) * 130;
                int y = base + (i / 2) * 24;
                addRenderableWidget(Button.builder(label(t.name(), t.get().getAsBoolean()), b -> {
                    t.flip().run();
                    b.setMessage(label(t.name(), t.get().getAsBoolean()));
                }).bounds(x, y, 120, 20).build());
            }

            int wy = base + 4 * 24 + 6;

            addRenderableWidget(Button.builder(Component.literal("Waypoint here"), b -> {
                if (this.minecraft != null && this.minecraft.player != null) {
                    Waypoints.add(this.minecraft.player.blockPosition());
                }
            }).bounds(left, wy, 80, 20).build());

            addRenderableWidget(Button.builder(Component.literal("Top chunk WP"), b -> {
                List<SusChunkModule.Result> top = SusChunkModule.top(1);
                if (!top.isEmpty() && this.minecraft != null && this.minecraft.player != null) {
                    SusChunkModule.Result r = top.get(0);
                    Waypoints.add(new BlockPos(r.chunkX() * 16 + 8,
                            this.minecraft.player.blockPosition().getY(), r.chunkZ() * 16 + 8));
                }
            }).bounds(left + 85, wy, 80, 20).build());

            addRenderableWidget(Button.builder(Component.literal("Clear WPs"), b -> Waypoints.clear())
                    .bounds(left + 170, wy, 80, 20).build());
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractRenderState(graphics, mouseX, mouseY, delta);

            graphics.text(this.font, "Nova Client", this.width / 2 - 30, this.height / 2 - 74, 0xFFFFFFFF, true);

            int ly = 10;
            graphics.text(this.font, "Top chunks (block coords)", 10, ly, 0xFFFFFFFF, true);
            ly += 12;
            List<SusChunkModule.Result> top = SusChunkModule.top(8);
            if (top.isEmpty()) {
                graphics.text(this.font, "none yet", 10, ly, 0xFFAAAAAA, true);
            }
            for (SusChunkModule.Result r : top) {
                String line = String.format("%s  %d, %d  (%.1f)",
                        r.level(), r.chunkX() * 16 + 8, r.chunkZ() * 16 + 8, r.score());
                graphics.text(this.font, line, 10, ly, 0xFFFFFFFF, true);
                ly += 11;
            }

            graphics.text(this.font, "Waypoints: " + Waypoints.LIST.size(),
                    this.width / 2 - 125, this.height / 2 + 66, 0xFFAAAAAA, true);
        }
    }
}
