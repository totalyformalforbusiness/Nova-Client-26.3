package dev.nova.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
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
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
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

public class NovaClient
implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger((String)"Nova");

    public void onInitializeClient() {
        Waypoints.load();
        Picked.load();
        Menu.init();
        Fullbright.init();
        Esp.init();
        SusChunkModule.init();
        Visuals.init();
        Radar.init();
        LOG.info("[Nova] loaded");
    }

    private static long key(int x, int z) {
        return (long)x << 32 | (long)z & 0xFFFFFFFFL;
    }

    public static final class Waypoints {
        public static final List<BlockPos> LIST = new CopyOnWriteArrayList<BlockPos>();

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("nova_waypoints.txt");
        }

        static void load() {
            try {
                if (!Files.exists(Waypoints.file(), new LinkOption[0])) {
                    return;
                }
                for (String line : Files.readAllLines(Waypoints.file())) {
                    String[] p = line.trim().split(",");
                    if (p.length != 3) continue;
                    LIST.add(new BlockPos(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())));
                }
            }
            catch (Exception e) {
                LOG.warn("[Nova] could not load waypoints", (Throwable)e);
            }
        }

        private static void save() {
            try {
                StringBuilder sb = new StringBuilder();
                for (BlockPos p : LIST) {
                    sb.append(p.getX()).append(',').append(p.getY()).append(',').append(p.getZ()).append('\n');
                }
                Files.writeString(Waypoints.file(), (CharSequence)sb.toString(), new OpenOption[0]);
            }
            catch (IOException e) {
                LOG.warn("[Nova] could not save waypoints", (Throwable)e);
            }
        }

        public static void add(BlockPos pos) {
            LIST.add(pos);
            Waypoints.save();
        }

        public static void clear() {
            LIST.clear();
            Waypoints.save();
        }
    }

    private static final class Menu {
        private static KeyMapping openKey;

        private Menu() {
        }

        static void init() {
            KeyMapping.Category category = KeyMapping.Category.register((Identifier)Identifier.fromNamespaceAndPath((String)"nova", (String)"nova_client"));
            openKey = KeyMappingHelper.registerKeyMapping((KeyMapping)new KeyMapping("key.nova.open_menu", InputConstants.Type.KEYBOARD, 229, category));
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                while (openKey.consumeClick()) {
                    if (client.player == null) continue;
                    client.gui.setScreen((Screen)new MenuScreen());
                }
            });
        }
    }

    private static final class Fullbright {
        private static boolean applied = false;

        private Fullbright() {
        }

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

    private static final class Esp {
        private static boolean applied = false;

        private Esp() {
        }

        static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.level == null || client.player == null) {
                    applied = false;
                    return;
                }
                if (Settings.esp) {
                    for (AbstractClientPlayer other : client.level.players()) {
                        if (other == client.player) continue;
                        other.setGlowingTag(true);
                    }
                    applied = true;
                } else if (applied) {
                    for (AbstractClientPlayer other : client.level.players()) {
                        other.setGlowingTag(false);
                    }
                    applied = false;
                }
            });
        }
    }

    public static final class SusChunkModule {
        private static final double ALERT_THRESHOLD = 12.0;
        private static final int CHUNKS_PER_TICK = 4;
        private static final ConcurrentLinkedQueue<LevelChunk> QUEUE = new ConcurrentLinkedQueue();
        private static final Map<Long, Result> RESULTS = new ConcurrentHashMap<Long, Result>();
        private static final Map<Long, Boolean> ALERTED = new ConcurrentHashMap<Long, Boolean>();

        private SusChunkModule() {
        }

        public static void init() {
            ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
                if (Settings.susChunk) {
                    QUEUE.add(chunk);
                }
            });
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                LevelChunk chunk;
                if (client.player == null || !Settings.susChunk) {
                    QUEUE.clear();
                    return;
                }
                for (int i = 0; i < 4 && (chunk = QUEUE.poll()) != null; ++i) {
                    SusChunkModule.scan(chunk);
                }
            });
        }

        private static void scan(LevelChunk chunk) {
            SusScore sc = new SusScore();
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity || be instanceof ShulkerBoxBlockEntity) {
                    ++sc.storage;
                    continue;
                }
                if (be instanceof AbstractFurnaceBlockEntity) {
                    ++sc.furnaces;
                    continue;
                }
                if (!(be instanceof HopperBlockEntity)) continue;
                ++sc.hoppers;
            }
            int bedBlocks = 0;
            for (LevelChunkSection section : chunk.getSections()) {
                if (section == null || section.hasOnlyAir() || !section.maybeHas(state -> state.is(BlockTags.BEDS))) continue;
                for (int x = 0; x < 16; ++x) {
                    for (int y = 0; y < 16; ++y) {
                        for (int z = 0; z < 16; ++z) {
                            if (!section.getBlockState(x, y, z).is(BlockTags.BEDS)) continue;
                            ++bedBlocks;
                        }
                    }
                }
            }
            sc.beds = bedBlocks / 2;
            int cx = chunk.getPos().x();
            int cz = chunk.getPos().z();
            Result r = new Result(cx, cz, sc.score(), sc.level(), sc.storage, sc.furnaces, sc.hoppers, sc.beds);
            RESULTS.put(NovaClient.key(cx, cz), r);
            if (r.score() >= 12.0 && ALERTED.putIfAbsent(NovaClient.key(cx, cz), true) == null) {
                LOG.info(String.format("[Nova] %s chunk at block (%d, %d): score %.1f (storage %d, furnaces %d, hoppers %d, beds %d)", r.level(), cx * 16 + 8, cz * 16 + 8, r.score(), r.storage(), r.furnaces(), r.hoppers(), r.beds()));
                SusChunkModule.append(r);
            }
        }

        public static List<Result> top(int n) {
            ArrayList<Result> all = new ArrayList<Result>(RESULTS.values());
            all.sort(Comparator.comparingDouble(Result::score).reversed());
            return all.subList(0, Math.min(n, all.size()));
        }

        private static void append(Result r) {
            try {
                Path file = FabricLoader.getInstance().getConfigDir().resolve("nova_suschunk.csv");
                if (!Files.exists(file, new LinkOption[0])) {
                    Files.writeString(file, (CharSequence)"chunkX,chunkZ,blockX,blockZ,score,level,storage,furnaces,hoppers,beds\n", StandardOpenOption.CREATE);
                }
                String line = String.format("%d,%d,%d,%d,%.1f,%s,%d,%d,%d,%d%n", r.chunkX(), r.chunkZ(), r.chunkX() * 16 + 8, r.chunkZ() * 16 + 8, r.score(), r.level(), r.storage(), r.furnaces(), r.hoppers(), r.beds());
                Files.writeString(file, (CharSequence)line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            catch (IOException e) {
                LOG.warn("[Nova] could not save results", (Throwable)e);
            }
        }

        public record Result(int chunkX, int chunkZ, double score, String level, int storage, int furnaces, int hoppers, int beds) {
        }
    }

    private static final class Visuals {
        private static final Map<Long, List<StorageEntry>> FOUND = new ConcurrentHashMap<>();
        private static final int RADIUS = 8;
        private static int cursor = 0;
        private static ClientLevel lastLevel;

        static void reset() {
            FOUND.clear();
            cursor = 0;
        }

        static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.level != lastLevel) {
                    lastLevel = client.level;
                    reset();
                }
                if (client.player == null || client.level == null || !Settings.storageEsp) {
                    FOUND.clear();
                    return;
                }
                int width = RADIUS * 2 + 1;
                int pcx = client.player.blockPosition().getX() >> 4;
                int pcz = client.player.blockPosition().getZ() >> 4;
                for (int i = 0; i < 6; i++) {
                    int n = cursor++ % (width * width);
                    scan(client.level, pcx + n % width - RADIUS, pcz + n / width - RADIUS);
                }
                FOUND.keySet().removeIf(k -> Math.abs((int)(k >> 32) - pcx) > RADIUS
                        || Math.abs((int)k.longValue() - pcz) > RADIUS);
            });
            LevelRenderEvents.BEFORE_GIZMOS.register(ctx -> Visuals.render());
        }

        private static void scan(ClientLevel level, int cx, int cz) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            if (chunk == null) {
                FOUND.remove(NovaClient.key(cx, cz));
                return;
            }
            List<StorageEntry> out = new ArrayList<>();
            LevelChunkSection[] sections = chunk.getSections();
            for (int s = 0; s < sections.length && out.size() < 500; s++) {
                LevelChunkSection section = sections[s];
                if (section == null || section.hasOnlyAir()
                        || !section.maybeHas(st -> Picked.BLOCKS.contains(st.getBlock()))) continue;
                int baseY = (chunk.getMinSectionY() + s) * 16;
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16 && out.size() < 500; z++) {
                            Block block = section.getBlockState(x, y, z).getBlock();
                            if (!Picked.BLOCKS.contains(block)) continue;
                            int color = 0xFF000000 | block.defaultMapColor().col;
                            out.add(new StorageEntry(new BlockPos(cx * 16 + x, baseY + y, cz * 16 + z),
                                    color, 0x35000000 | color & 0xFFFFFF));
                        }
                    }
                }
            }
            FOUND.put(NovaClient.key(cx, cz), out);
        }

        private static void render() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.level == null) {
                return;
            }
            if (Settings.storageEsp) {
                int drawn = 0;
                for (List<StorageEntry> list : FOUND.values()) for (StorageEntry e : list) {
                    if (drawn++ >= 3000) break;
                    Gizmos.cuboid((AABB)new AABB(e.pos()), (GizmoStyle)GizmoStyle.strokeAndFill((int)e.stroke(), (float)2.0f, (int)e.fill())).setAlwaysOnTop();
                }
            }
            if (Settings.chunkBoxes) {
                double py = player.getY();
                for (SusChunkModule.Result r : SusChunkModule.top(10)) {
                    if (r.score() < 12.0) continue;
                    int color = r.score() >= 20.0 ? -53200 : -24528;
                    AABB box = new AABB((double)(r.chunkX() * 16), py - 6.0, (double)(r.chunkZ() * 16), (double)(r.chunkX() * 16 + 16), py + 10.0, (double)(r.chunkZ() * 16 + 16));
                    Gizmos.cuboid((AABB)box, (GizmoStyle)GizmoStyle.stroke((int)color, (float)2.0f)).setAlwaysOnTop();
                }
            }
            if (Settings.waypoints) {
                for (BlockPos wp : Waypoints.LIST) {
                    Vec3 c = Vec3.atCenterOf((Vec3i)wp);
                    Gizmos.cuboid((AABB)new AABB(wp), (GizmoStyle)GizmoStyle.strokeAndFill((int)-16718337, (float)2.0f, (int)805365247)).setAlwaysOnTop();
                    Gizmos.line((Vec3)c, (Vec3)c.add(0.0, 40.0, 0.0), (int)-16718337, (float)2.0f).setAlwaysOnTop();
                }
            }
            if (Settings.tracers) {
                Vec3 start = player.getEyePosition().add(player.getLookAngle().scale(0.6));
                for (AbstractClientPlayer other : mc.level.players()) {
                    if (other == player) continue;
                    Gizmos.line((Vec3)start, (Vec3)other.getBoundingBox().getCenter(), (int)-1, (float)1.5f).setAlwaysOnTop();
                }
                if (Settings.waypoints) {
                    for (BlockPos wp : Waypoints.LIST) {
                        Gizmos.line((Vec3)start, (Vec3)Vec3.atCenterOf((Vec3i)wp), (int)-16718337, (float)1.5f).setAlwaysOnTop();
                    }
                }
            }
        }

        private record StorageEntry(BlockPos pos, int stroke, int fill) {
        }
    }

    private static final class Radar {
        private Radar() {
        }

        static void init() {
            HudElementRegistry.attachElementAfter((Identifier)VanillaHudElements.HOTBAR, (Identifier)Identifier.fromNamespaceAndPath((String)"nova", (String)"radar"), (graphics, delta) -> Radar.draw(graphics));
        }

        private static void dot(GuiGraphicsExtractor g, int cx, int cy, int half, double dx, double dz, int color) {
            int ox = (int)Math.round(dx);
            int oz = (int)Math.round(dz);
            if (Math.abs(ox) > half - 2 || Math.abs(oz) > half - 2) {
                return;
            }
            g.fill(cx + ox - 1, cy + oz - 1, cx + ox + 2, cy + oz + 2, color);
        }

        static void draw(GuiGraphicsExtractor g) {
            if (!Settings.radar) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) {
                return;
            }
            int size = 84;
            int half = size / 2;
            int x0 = mc.getWindow().getGuiScaledWidth() - size - 6;
            int y0 = 6;
            int cx = x0 + half;
            int cy = y0 + half;
            double scale = 0.25;
            g.fill(x0, y0, x0 + size, y0 + size, -1879048192);
            g.fill(x0, y0, x0 + size, y0 + 1, -1);
            g.fill(x0, y0 + size - 1, x0 + size, y0 + size, -1);
            g.fill(x0, y0, x0 + 1, y0 + size, -1);
            g.fill(x0 + size - 1, y0, x0 + size, y0 + size, -1);
            double px = mc.player.getX();
            double pz = mc.player.getZ();
            for (SusChunkModule.Result r : SusChunkModule.top(10)) {
                if (r.score() < 12.0) continue;
                int color = r.score() >= 20.0 ? -53200 : -24528;
                Radar.dot(g, cx, cy, half, ((double)(r.chunkX() * 16 + 8) - px) * 0.25, ((double)(r.chunkZ() * 16 + 8) - pz) * 0.25, color);
            }
            if (Settings.waypoints) {
                for (BlockPos wp : Waypoints.LIST) {
                    Radar.dot(g, cx, cy, half, ((double)wp.getX() + 0.5 - px) * 0.25, ((double)wp.getZ() + 0.5 - pz) * 0.25, -16718337);
                }
            }
            for (AbstractClientPlayer other : mc.level.players()) {
                if (other == mc.player) continue;
                Radar.dot(g, cx, cy, half, (other.getX() - px) * 0.25, (other.getZ() - pz) * 0.25, -1);
            }
            g.fill(cx - 1, cy - 1, cx + 2, cy + 2, -11141291);
            g.text(mc.font, "N", cx - 2, y0 + 2, -1, true);
        }
    }

    private static final class Picked {
        static final Set<Block> BLOCKS = ConcurrentHashMap.newKeySet();

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("nova_blocks.txt");
        }

        static String id(Block b) {
            return BuiltInRegistries.BLOCK.getKey(b).toString();
        }

        static void load() {
            try {
                Set<String> ids = new LinkedHashSet<>(Files.exists(file()) ? Files.readAllLines(file())
                        : List.of("minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest",
                                "minecraft:barrel", "minecraft:shulker_box", "minecraft:hopper", "minecraft:spawner"));
                for (Block b : BuiltInRegistries.BLOCK) {
                    if (ids.contains(id(b))) BLOCKS.add(b);
                }
            } catch (IOException e) {
                LOG.warn("[Nova] could not load blocks", e);
            }
        }

        static void toggle(Block b) {
            if (!BLOCKS.remove(b)) BLOCKS.add(b);
            Visuals.reset();
            try {
                Files.write(file(), BLOCKS.stream().map(Picked::id).sorted().toList());
            } catch (IOException e) {
                LOG.warn("[Nova] could not save blocks", e);
            }
        }
    }

    private record Row(int x, int y, int w, String name, BooleanSupplier on, Runnable click) {
        boolean has(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + 16;
        }
    }

    private static final class MenuScreen extends Screen {
        private static final int ACCENT = 0xFF8B5CF6;
        private final List<Row> rows = new ArrayList<>();
        private int left, top, pw;

        MenuScreen() {
            super(Component.literal("Nova Client"));
        }

        protected void init() {
            rows.clear();
            pw = Math.min(110, (this.width - 30) / 4);
            left = (this.width - (pw * 4 + 18)) / 2;
            top = Math.max(24, this.height / 2 - 90);
            add(0, 0, "Fullbright", () -> Settings.fullbright, () -> Settings.fullbright ^= true);
            add(0, 1, "Player ESP", () -> Settings.esp, () -> Settings.esp ^= true);
            add(0, 2, "Tracers", () -> Settings.tracers, () -> Settings.tracers ^= true);
            add(1, 0, "Block ESP", () -> Settings.storageEsp, () -> Settings.storageEsp ^= true);
            add(1, 1, "Pick blocks >", null, () -> this.minecraft.gui.setScreen(new PickScreen()));
            add(2, 0, "Sus Chunk", () -> Settings.susChunk, () -> Settings.susChunk ^= true);
            add(2, 1, "Chunk Boxes", () -> Settings.chunkBoxes, () -> Settings.chunkBoxes ^= true);
            add(2, 2, "Radar", () -> Settings.radar, () -> Settings.radar ^= true);
            add(3, 0, "Show", () -> Settings.waypoints, () -> Settings.waypoints ^= true);
            add(3, 1, "Add here", null, () -> Waypoints.add(this.minecraft.player.blockPosition()));
            add(3, 2, "Top chunk", null, () -> {
                for (SusChunkModule.Result r : SusChunkModule.top(1)) {
                    Waypoints.add(new BlockPos(r.chunkX() * 16 + 8, this.minecraft.player.blockPosition().getY(), r.chunkZ() * 16 + 8));
                }
            });
            add(3, 3, "Clear all", null, Waypoints::clear);
        }

        private void add(int panel, int row, String name, BooleanSupplier on, Runnable click) {
            rows.add(new Row(left + panel * (pw + 6), top + 20 + row * 18, pw, name, on, click));
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            super.extractRenderState(g, mx, my, delta);
            String[] titles = {"Render", "Blocks", "Finder", "Waypoints"};
            for (int i = 0; i < 4; i++) {
                int x = left + i * (pw + 6);
                g.fill(x, top, x + pw, top + 96, 0xE6121218);
                g.fill(x, top, x + pw, top + 2, ACCENT);
                g.text(this.font, titles[i], x + 6, top + 7, 0xFFFFFFFF, true);
            }
            for (Row r : rows) {
                if (r.has(mx, my)) g.fill(r.x(), r.y(), r.x() + r.w(), r.y() + 16, 0x30FFFFFF);
                g.text(this.font, r.name(), r.x() + 6, r.y() + 4, 0xFFDDDDDD, false);
                if (r.on() == null) continue;
                boolean on = r.on().getAsBoolean();
                int px = r.x() + r.w() - 22;
                g.fill(px, r.y() + 4, px + 16, r.y() + 12, on ? ACCENT : 0xFF3A3A46);
                int knob = on ? px + 9 : px + 1;
                g.fill(knob, r.y() + 5, knob + 6, r.y() + 11, 0xFFFFFFFF);
            }
            int y = top + 106;
            for (SusChunkModule.Result r : SusChunkModule.top(5)) {
                g.text(this.font, String.format("%s  %d, %d  (%.1f)", r.level(), r.chunkX() * 16 + 8, r.chunkZ() * 16 + 8, r.score()), left, y, 0xFFAAAAAA, true);
                y += 11;
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            for (Row r : rows) {
                if (event.button() == 0 || event.button() == 1) {
                    if (r.has(event.x(), event.y())) {
                        r.click().run();
                        return true;
                    }
                }
            }
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }

    private static final class PickScreen extends Screen {
        private static final int SHOWN = 10;
        private final List<Block> matches = new ArrayList<>();
        private String query = "";
        private int scroll;

        PickScreen() {
            super(Component.literal("Block ESP"));
        }

        protected void init() {
            EditBox box = new EditBox(this.font, this.width / 2 - 100, 24, 200, 18, Component.literal("Search"));
            box.setValue(query);
            box.setResponder(this::filter);
            this.addRenderableWidget(box);
            this.setInitialFocus(box);
            this.addRenderableWidget(Button.builder(Component.literal("Back"),
                    b -> this.minecraft.gui.setScreen(new MenuScreen()))
                    .bounds(this.width / 2 - 40, 50 + SHOWN * 15, 80, 20).build());
            filter(query);
        }

        private void filter(String text) {
            query = text;
            scroll = 0;
            matches.clear();
            String q = text.toLowerCase().replace(' ', '_');
            for (Block b : BuiltInRegistries.BLOCK) {
                if (Picked.id(b).contains(q)) matches.add(b);
            }
            matches.sort(Comparator.comparing((Block b) -> !Picked.BLOCKS.contains(b)).thenComparing(Picked::id));
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            super.extractRenderState(g, mx, my, delta);
            g.text(this.font, "Click a block to turn its ESP on or off", this.width / 2 - 100, 10, 0xFFFFFFFF, true);
            for (int i = 0; i < SHOWN && scroll + i < matches.size(); i++) {
                Block b = matches.get(scroll + i);
                boolean on = Picked.BLOCKS.contains(b);
                int y = 46 + i * 15;
                g.fill(this.width / 2 - 100, y, this.width / 2 + 100, y + 14, on ? 0xE64C3391 : 0xE6121218);
                g.text(this.font, Picked.id(b).replace("minecraft:", ""), this.width / 2 - 94, y + 3, 0xFFFFFFFF, false);
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            int i = (int)Math.floor((event.y() - 46) / 15);
            if (Math.abs(event.x() - this.width / 2) <= 100 && i >= 0 && i < SHOWN && scroll + i < matches.size()) {
                Picked.toggle(matches.get(scroll + i));
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            scroll = Math.max(0, Math.min(scroll - (int)Math.signum(sy) * 3, matches.size() - SHOWN));
            return true;
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }

    public static final class SusScore {
        public int storage;
        public int furnaces;
        public int hoppers;
        public int beds;

        public double score() {
            double s = 3.0 * Math.sqrt(this.storage) + 2.0 * Math.sqrt(this.furnaces) + 2.0 * Math.sqrt(this.beds) + 1.0 * Math.sqrt(this.hoppers);
            int kinds = (this.storage > 0 ? 1 : 0) + (this.furnaces > 0 ? 1 : 0) + (this.beds > 0 ? 1 : 0) + (this.hoppers > 0 ? 1 : 0);
            if (kinds >= 3) {
                s += 4.0;
            }
            return s;
        }

        public String level() {
            double s = this.score();
            if (s >= 20.0) {
                return "LIKELY_BASE";
            }
            if (s >= 12.0) {
                return "SUSPICIOUS";
            }
            if (s >= 6.0) {
                return "MILD";
            }
            return "CLEAN";
        }
    }

    public static final class Settings {
        public static boolean susChunk = true;
        public static boolean fullbright = false;
        public static boolean esp = false;
        public static boolean storageEsp = false;
        public static boolean tracers = false;
        public static boolean chunkBoxes = true;
        public static boolean waypoints = true;
        public static boolean radar = true;
    }
}
