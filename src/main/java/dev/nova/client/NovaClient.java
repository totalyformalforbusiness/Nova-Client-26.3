package dev.nova.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Properties;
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
import net.minecraft.gizmos.TextGizmo;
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
        Settings.load();
        Picked.load();
        Menu.init();
        Fullbright.init();
        Esp.init();
        SusChunkModule.init();
        Visuals.init();
        Radar.init();
        Extras.init();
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
        private static ClientLevel seen;
        private static int cursor;
        private static final Map<Long, Result> RESULTS = new ConcurrentHashMap<Long, Result>();
        private static final Map<Long, Boolean> ALERTED = new ConcurrentHashMap<Long, Boolean>();

        private SusChunkModule() {
        }

        public static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.level != seen) {
                    seen = client.level;
                    RESULTS.clear();
                    ALERTED.clear();
                    Extras.GEODES.clear();
                }
                if (client.player == null || client.level == null || !(Settings.susChunk || Settings.geode)) return;
                int width = 17;
                for (int i = 0; i < 4; i++) {
                    int n = cursor++ % (width * width);
                    LevelChunk chunk = client.level.getChunkSource().getChunkNow(
                            (client.player.blockPosition().getX() >> 4) + n % width - 8,
                            (client.player.blockPosition().getZ() >> 4) + n / width - 8);
                    if (chunk == null) continue;
                    if (Settings.susChunk) scan(chunk);
                    if (Settings.geode) Extras.geode(chunk);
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
            if (r.score() >= Settings.sens && ALERTED.putIfAbsent(NovaClient.key(cx, cz), true) == null) {
                LOG.info(String.format("[Nova] %s chunk at block (%d, %d): score %.1f (storage %d, furnaces %d, hoppers %d, beds %d)", r.level(), cx * 16 + 8, cz * 16 + 8, r.score(), r.storage(), r.furnaces(), r.hoppers(), r.beds()));
                SusChunkModule.append(r);
            }
        }

        public static String title(double s) {
            return s >= 28.0 ? "VERY LIKELY BASE" : s >= 20.0 ? "LIKELY BASE" : s >= 12.0 ? "SUSPICIOUS" : s >= 6.0 ? "MILD" : "SOME ACTIVITY";
        }

        public static List<Result> top(int n) {
            ArrayList<Result> all = new ArrayList<Result>(RESULTS.values());
            all.sort(Comparator.comparingDouble(Result::score).reversed());
            return all.subList(0, Math.min(n, all.size()));
        }

        public static int count() {
            return RESULTS.size();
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

    static final class Visuals {
        static final Map<Long, List<StorageEntry>> FOUND = new ConcurrentHashMap<>();
        private static int RADIUS = 8;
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
                if (client.player == null || client.level == null || !(Settings.storageEsp || Settings.lights)) {
                    FOUND.clear();
                    return;
                }
                RADIUS = Settings.range;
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
                        || !section.maybeHas(st -> wanted(st.getBlock(), st.getLightEmission()))) continue;
                int baseY = (chunk.getMinSectionY() + s) * 16;
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16 && out.size() < 500; z++) {
                            var state = section.getBlockState(x, y, z);
                            Block block = state.getBlock();
                            if (!wanted(block, state.getLightEmission())) continue;
                            boolean light = Settings.lights && isLight(block, state.getLightEmission());
                            int color = light && !(Settings.storageEsp && Picked.BLOCKS.contains(block)) ? 0xFFFFE066 : Picked.color(block);
                            out.add(new StorageEntry(new BlockPos(cx * 16 + x, baseY + y, cz * 16 + z),
                                    color, 0x35000000 | color & 0xFFFFFF, Picked.id(block).replace("minecraft:", ""),
                                    light && !(Settings.storageEsp && Picked.BLOCKS.contains(block))));
                        }
                    }
                }
            }
            FOUND.put(NovaClient.key(cx, cz), out);
        }

        private static boolean isLight(Block b, int emission) {
            if (emission <= 0) return false;
            String id = Picked.id(b);
            for (String k : new String[]{"torch", "lantern", "lamp", "candle", "campfire", "end_rod", "copper_bulb", "beacon", "froglight"}) {
                if (id.contains(k)) return true;
            }
            return false;
        }

        private static boolean wanted(Block b, int emission) {
            return Settings.storageEsp && Picked.BLOCKS.contains(b) || Settings.lights && isLight(b, emission);
        }

        private static void text(String t, Vec3 at, int color, float scale) {
            Gizmos.billboardText(t, at, TextGizmo.Style.forColorAndCentered(color).withScale(scale)).setAlwaysOnTop();
        }

        // strong box: thick outline + bright pulsing fill, always on top of walls
        private static void box(AABB box, int color) {
            double pulse = 0.8 + 0.2 * Math.sin(System.currentTimeMillis() / 180.0);
            int alpha = (int)(Settings.fillA() * pulse);
            int rgb = color & 0xFFFFFF;
            Gizmos.cuboid(box, GizmoStyle.strokeAndFill(0xFF000000 | rgb, Settings.lineW(), alpha << 24 | rgb)).setAlwaysOnTop();
        }

        private static void line(Vec3 a, Vec3 b, int color, float width) {
            Gizmos.line(a, b, 0xFF000000 | color & 0xFFFFFF, width).setAlwaysOnTop();
        }

        private static void render() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.level == null) return;
            // interpolate between ticks so nothing stutters when you jump or move
            float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
            int accent = Settings.accent();
            BlockPos pp = player.blockPosition();
            Vec3 look = player.getViewVector(pt);
            double yaw = Math.toRadians(player.getViewYRot(pt));
            Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
            Vec3 up = right.cross(look);
            // every tracer starts from this one spot: low and centered on your screen
            Vec3 start = player.getEyePosition(pt).add(look.scale(1.0)).subtract(up.scale(0.6));
            float lw = Settings.lineW();

            if (Settings.storageEsp || Settings.lights) {
                List<StorageEntry> all = new ArrayList<>();
                for (List<StorageEntry> list : FOUND.values()) all.addAll(list);
                all.sort(Comparator.comparingDouble((StorageEntry e) -> e.pos().distSqr(pp)));
                int picks = 0, lights = 0;
                for (StorageEntry e : all) {
                    if (e.light()) {
                        // lights get a small box only, no tracers, so they do not clutter the screen
                        if (lights++ >= 60) continue;
                        box(new AABB(e.pos()).deflate(0.25), e.stroke());
                    } else {
                        if (picks >= 300) continue;
                        Vec3 c = Vec3.atCenterOf(e.pos());
                        if (Settings.blockBoxes) box(new AABB(e.pos()).inflate(0.03), e.stroke());
                        if (Settings.blockTracers && picks < Settings.tracerCount) line(start, c, e.stroke(), lw * 0.7f);
                        if (picks < 3) {
                            text(e.name() + " " + (int)Math.sqrt(e.pos().distSqr(pp)) + "m", c.add(0, 1.1, 0), 0xFFFFFFFF, 0.8f);
                        }
                        picks++;
                    }
                }
            }
            if (Settings.chunkBoxes) {
                for (SusChunkModule.Result r : SusChunkModule.top(3)) {
                    if (r.score() < Settings.sens) continue;
                    int color = r.score() >= 28.0 ? 0xFFFF2D2D : r.score() >= 20.0 ? 0xFFFF7A18 : r.score() >= 12.0 ? 0xFFFFD23F : 0xFF55CCFF;
                    double x = r.chunkX() * 16, z = r.chunkZ() * 16;
                    // fixed height band, so jumping does not move the box
                    double y = Math.floor(player.getY() / 32.0) * 32.0;
                    Gizmos.cuboid(new AABB(x, y, z, x + 16, y + 32, z + 16), GizmoStyle.stroke(0xFF000000 | color & 0xFFFFFF, lw * 0.6f)).setAlwaysOnTop();
                    if (Settings.get("chunkBeam")) line(new Vec3(x + 8, y - 32, z + 8), new Vec3(x + 8, y + 96, z + 8), color, lw * 0.5f);
                    if (!Settings.chunkLabels) continue;
                    Vec3 at = new Vec3(x + 8, y + 22, z + 8);
                    int dist = (int)Math.sqrt(Math.pow(x + 8 - player.getX(), 2) + Math.pow(z + 8 - player.getZ(), 2));
                    text(SusChunkModule.title(r.score()) + "  " + dist + "m", at, color, 1.4f);
                    text(String.format("score %.1f | storage %d | furnaces %d | hoppers %d | beds %d",
                            r.score(), r.storage(), r.furnaces(), r.hoppers(), r.beds()), at.add(0, -1.6, 0), 0xFFFFFFFF, 0.8f);
                }
            }
            if (Settings.hole) {
                for (Extras.Hole h : Extras.HOLES) {
                    BlockPos hp = h.pos();
                    box(new AABB(hp.getX() + 0.05, hp.getY(), hp.getZ() + 0.05, hp.getX() + 0.95, hp.getY() + 0.12, hp.getZ() + 0.95), h.color());
                }
            }
            if (Settings.get("chunkBorders")) {
                double bx = (pp.getX() >> 4) * 16, bz = (pp.getZ() >> 4) * 16;
                double by = Math.floor(player.getY() / 16.0) * 16.0;
                Gizmos.cuboid(new AABB(bx, by - 16, bz, bx + 16, by + 32, bz + 16), GizmoStyle.stroke(0xFF000000 | accent & 0xFFFFFF, lw * 0.4f)).setAlwaysOnTop();
            }
            for (AbstractClientPlayer other : mc.level.players()) {
                if (other == player) continue;
                Vec3 p = other.getPosition(pt);
                if (Settings.esp) {
                    box(new AABB(p.x - 0.45, p.y - 0.05, p.z - 0.45, p.x + 0.45, p.y + other.getBbHeight() + 0.1, p.z + 0.45), accent);
                    if (Settings.names) {
                        int hp = (int)other.getHealth();
                        int hpColor = hp >= 14 ? 0xFF55FF55 : hp >= 7 ? 0xFFFFDD55 : 0xFFFF5555;
                        Vec3 tag = p.add(0, other.getBbHeight() + 0.7, 0);
                        text(other.getName().getString(), tag.add(0, 0.35, 0), 0xFFFFFFFF, 1.0f);
                        text((int)player.distanceTo(other) + "m   " + hp + " hp", tag, hpColor, 0.8f);
                    }
                }
                if (Settings.tracers) line(start, p.add(0, other.getBbHeight() / 2, 0), accent, lw);
            }
            AABB area = player.getBoundingBox().inflate(48);
            if (Settings.get("mobEsp")) {
                int n = 0;
                for (Monster m : mc.level.getEntitiesOfClass(Monster.class, area)) {
                    if (n++ >= 20) break;
                    Vec3 p = m.getPosition(pt);
                    double hw = m.getBbWidth() / 2.0;
                    box(new AABB(p.x - hw, p.y, p.z - hw, p.x + hw, p.y + m.getBbHeight(), p.z + hw), 0xFFFF4D4D);
                    if (Settings.get("mobTracers")) line(start, p.add(0, m.getBbHeight() / 2, 0), 0xFFFF4D4D, lw * 0.7f);
                }
            }
            if (Settings.get("itemEsp")) {
                int n = 0;
                for (ItemEntity ie : mc.level.getEntitiesOfClass(ItemEntity.class, area)) {
                    if (n++ >= 15) break;
                    Vec3 p = ie.getPosition(pt);
                    box(new AABB(p.x - 0.25, p.y, p.z - 0.25, p.x + 0.25, p.y + 0.5, p.z + 0.25), 0xFF66FFB2);
                    text(ie.getItem().getHoverName().getString() + " x" + ie.getItem().getCount(), p.add(0, 0.9, 0), 0xFF66FFB2, 0.7f);
                }
            }
            if (Settings.waypoints) {
                for (BlockPos wp : Waypoints.LIST) {
                    Vec3 c = Vec3.atCenterOf(wp);
                    box(new AABB(wp), 0xFF00E5FF);
                    line(c, c.add(0, 40, 0), 0xFF00E5FF, lw * 0.6f);
                    text((int)Math.sqrt(pp.distSqr(wp)) + "m", c.add(0, 1.5, 0), 0xFF00E5FF, 1.0f);
                    if (Settings.tracers) line(start, c, 0xFF00E5FF, lw * 0.6f);
                }
            }
        }

        record StorageEntry(BlockPos pos, int stroke, int fill, String name, boolean light) {
        }
    }

    private static final class Radar {
        private Radar() {
        }

        static void init() {
            HudElementRegistry.attachElementAfter((Identifier)VanillaHudElements.HOTBAR, (Identifier)Identifier.fromNamespaceAndPath((String)"nova", (String)"radar"), (graphics, delta) -> Radar.draw(graphics));
        }

        static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int c) {
            g.fill(x + 3, y, x + w - 3, y + 1, c);
            g.fill(x + 1, y + 1, x + w - 1, y + 3, c);
            g.fill(x, y + 3, x + w, y + h - 3, c);
            g.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, c);
            g.fill(x + 3, y + h - 1, x + w - 3, y + h, c);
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
            Minecraft m = Minecraft.getInstance();
            if (m.player != null && Settings.hud) {
                var f = m.font;
                int y = 6;
                round(g, 4, y - 2, f.width("NOVA CLIENT") + 8, 13, 0xC0101016);
                g.text(f, "NOVA CLIENT", 8, y + 1, Settings.accent(), true);
                for (String[] mod : new String[][]{{"Fullbright", "fullbright"}, {"Player ESP", "esp"}, {"Tracers", "tracers"},
                        {"Block ESP", "storageEsp"}, {"Light Finder", "lights"}, {"Sus Chunk", "susChunk"}}) {
                    if (!Settings.get(mod[1])) continue;
                    y += 11;
                    g.fill(4, y + 3, 6, y + 12, Settings.accent());
                    g.text(f, mod[0], 9, y + 4, 0xFFFFFFFF, true);
                }
                BlockPos b = m.player.blockPosition();
                g.text(f, "XYZ " + b.getX() + " " + b.getY() + " " + b.getZ(), 6, y + 18, 0xFFCCCCCC, true);
            }
            Extras.overlay(g);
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
                if (r.score() < Settings.sens) continue;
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

        static final int[] PALETTE = {0xFFFF3B3B, 0xFFFF8C1A, 0xFFFFE066, 0xFF4ADE4A, 0xFF22E5C8,
                0xFF2F8CFF, 0xFF8B5CF6, 0xFFFF55CC, 0xFFFFFFFF, 0xFF8A5A2B};

        static int color(Block b) {
            String saved = Settings.P.getProperty("color." + id(b));
            if (saved != null) {
                try {
                    return PALETTE[Math.floorMod(Integer.parseInt(saved), PALETTE.length)];
                } catch (NumberFormatException e) {
                    LOG.warn("[Nova] bad color for {}", id(b));
                }
            }
            String id = id(b);
            if (id.contains("diamond")) return 0xFF22E5C8;
            if (id.contains("emerald")) return 0xFF4ADE4A;
            if (id.contains("gold")) return 0xFFFFE066;
            if (id.contains("iron")) return 0xFFFF8C1A;
            if (id.contains("coal")) return 0xFFFFFFFF;
            if (id.contains("redstone")) return 0xFFFF3B3B;
            if (id.contains("lapis")) return 0xFF2F8CFF;
            if (id.contains("copper")) return 0xFFFF8C1A;
            if (id.contains("debris")) return 0xFFFF55CC;
            if (id.contains("quartz")) return 0xFFFFFFFF;
            return 0xFF000000 | b.defaultMapColor().col;
        }

        static void setColor(Block b, int index) {
            if (index < 0) Settings.P.remove("color." + id(b));
            else Settings.P.setProperty("color." + id(b), String.valueOf(index));
            Settings.save();
            Visuals.reset();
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

        static void saveFile() {
            try {
                Files.write(file(), BLOCKS.stream().map(Picked::id).sorted().toList());
            } catch (IOException e) {
                LOG.warn("[Nova] could not save blocks", e);
            }
        }

        static void addAll(String... ids) {
            Set<String> want = new LinkedHashSet<>(List.of(ids));
            for (Block b : BuiltInRegistries.BLOCK) {
                if (want.contains(id(b))) BLOCKS.add(b);
            }
            Visuals.reset();
            saveFile();
        }

        static void clearAll() {
            BLOCKS.clear();
            Visuals.reset();
            saveFile();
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

    private static final class Extras {
        static final Map<Long, Geode> GEODES = new ConcurrentHashMap<>();
        private static KeyMapping zoomKey;
        private static int oldFov = -1;

        record Geode(BlockPos pos, int clusters, int budding) {}

        record Hole(BlockPos pos, int color) {}

        static volatile List<Hole> HOLES = new ArrayList<>();

        private static boolean solid(ClientLevel lv, BlockPos q) {
            return !lv.getBlockState(q).getCollisionShape(lv, q).isEmpty();
        }

        // a hole is a 1x1 spot with 2 air blocks, solid floor and solid walls on all 4 sides
        static void scanHoles(Minecraft mc) {
            ClientLevel lv = mc.level;
            BlockPos c = mc.player.blockPosition();
            int r = Settings.holeRange;
            List<Hole> out = new ArrayList<>();
            for (int dx = -r; dx <= r && out.size() < 300; dx++) {
                for (int dz = -r; dz <= r && out.size() < 300; dz++) {
                    for (int dy = -5; dy <= 5; dy++) {
                        BlockPos p = c.offset(dx, dy, dz);
                        if (!lv.getBlockState(p).isAir() || !lv.getBlockState(p.above()).isAir()) continue;
                        BlockPos[] around = {p.below(), p.north(), p.south(), p.east(), p.west()};
                        boolean allSolid = true, allBedrock = true, allSafe = true;
                        for (BlockPos q : around) {
                            if (!solid(lv, q)) { allSolid = false; break; }
                            Block b = lv.getBlockState(q).getBlock();
                            boolean bed = b == Blocks.BEDROCK;
                            boolean safe = bed || b == Blocks.OBSIDIAN || b == Blocks.CRYING_OBSIDIAN;
                            allBedrock &= bed;
                            allSafe &= safe;
                        }
                        if (!allSolid) continue;
                        if (!allSafe && !Settings.holeAll) continue;
                        int color = allBedrock ? 0xFF55FF55 : allSafe ? 0xFFFF9F1C : 0xFF55CCFF;
                        out.add(new Hole(p, color));
                    }
                }
            }
            HOLES = out;
        }

        static void init() {
            zoomKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.nova.zoom", InputConstants.Type.KEYBOARD, 6, KeyMapping.Category.MISC));
            ClientTickEvents.END_CLIENT_TICK.register(mc -> {
                if (mc.player == null) return;
                if (Settings.hole && mc.level != null) {
                    if (mc.player.tickCount % 5 == 0) scanHoles(mc);
                } else if (!HOLES.isEmpty()) {
                    HOLES = new ArrayList<>();
                }
                if (Settings.sprint && mc.options.keyUp.isDown()) mc.player.setSprinting(true);
                boolean zoom = Settings.zoom && zoomKey.isDown();
                if (zoom && oldFov < 0) {
                    oldFov = mc.options.fov().get();
                    mc.options.fov().set(30);
                } else if (!zoom && oldFov >= 0) {
                    mc.options.fov().set(oldFov);
                    oldFov = -1;
                }
                // remember the old values so turning the booster off restores them
                boolean saved = Settings.P.getProperty("oldDistance") != null;
                if (Settings.fps && !saved) {
                    Settings.P.setProperty("oldDistance", String.valueOf(mc.options.renderDistance().get()));
                    Settings.P.setProperty("oldShadows", String.valueOf(mc.options.entityShadows().get()));
                    mc.options.renderDistance().set(Math.min(8, mc.options.renderDistance().get()));
                    mc.options.entityShadows().set(false);
                    Settings.save();
                } else if (!Settings.fps && saved) {
                    mc.options.renderDistance().set(Integer.parseInt(Settings.P.getProperty("oldDistance")));
                    mc.options.entityShadows().set(Boolean.parseBoolean(Settings.P.getProperty("oldShadows")));
                    Settings.P.remove("oldDistance");
                    Settings.P.remove("oldShadows");
                    Settings.save();
                }
            });
        }

        static void geode(LevelChunk chunk) {
            int clusters = 0, budding = 0;
            long sx = 0, sy = 0, sz = 0;
            LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection sec = sections[i];
                if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(st -> Picked.id(st.getBlock()).contains("amethyst"))) continue;
                for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) {
                    String id = Picked.id(sec.getBlockState(x, y, z).getBlock());
                    if (id.equals("minecraft:budding_amethyst")) budding++;
                    if (!id.equals("minecraft:amethyst_cluster")) continue;
                    clusters++;
                    sx += chunk.getPos().x() * 16 + x;
                    sy += (chunk.getMinSectionY() + i) * 16 + y;
                    sz += chunk.getPos().z() * 16 + z;
                }
            }
            long key = NovaClient.key(chunk.getPos().x(), chunk.getPos().z());
            if (clusters < 8) GEODES.remove(key);
            else GEODES.put(key, new Geode(new BlockPos((int)(sx / clusters), (int)(sy / clusters), (int)(sz / clusters)), clusters, budding));
        }

        // turns a world position into a screen position; null when it is behind you
        private static int[] project(Minecraft mc, GuiGraphicsExtractor g, Vec3 point, float pt) {
            Vec3 look = mc.player.getViewVector(pt);
            Vec3 rel = point.subtract(mc.player.getEyePosition(pt));
            double depth = rel.dot(look);
            if (depth < 0.2) return null;
            double yaw = Math.toRadians(mc.player.getViewYRot(pt));
            Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
            Vec3 up = right.cross(look);
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            double f = h / 2.0 / Math.tan(Math.toRadians(mc.options.fov().get()) / 2);
            return new int[]{(int)(w / 2.0 + rel.dot(right) * f / depth), (int)(h / 2.0 - rel.dot(up) * f / depth)};
        }

        private static void line2d(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color) {
            int dx = x1 - x0, dy = y1 - y0;
            int steps = Math.min(Math.max(Math.abs(dx), Math.abs(dy)) / 2, 800);
            if (steps <= 0) return;
            for (int i = 0; i <= steps; i++) {
                int px = x0 + dx * i / steps, py = y0 + dy * i / steps;
                g.fill(px - 1, py - 1, px + 1, py + 1, color);
            }
        }

        // screen tracer: a line from the bottom of the screen to the target, a dot, and a label
        private static void mark(Minecraft mc, GuiGraphicsExtractor g, Vec3 at, int color, String label, float pt) {
            int[] p = project(mc, g, at, pt);
            if (p == null) return;
            int x = p[0], y = p[1];
            if (Math.abs(x) > 4000 || Math.abs(y) > 4000) return;
            int c = 0xFF000000 | color & 0xFFFFFF;
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            line2d(g, w / 2, h, x, y, c);
            g.fill(x - 3, y - 3, x + 3, y + 3, c);
            if (label != null) {
                int lw = mc.font.width(label);
                g.fill(x - lw / 2 - 2, y - 16, x + lw / 2 + 2, y - 5, 0xAA000000);
                g.text(mc.font, label, x - lw / 2, y - 14, c, true);
            }
        }

        private static void key(GuiGraphicsExtractor g, Minecraft mc, int kx, int ky, int size, String label, boolean down) {
            Radar.round(g, kx, ky, size, size, down ? Settings.accent() : 0xB0101016);
            g.text(mc.font, label, kx + size / 2 - mc.font.width(label) / 2, ky + 4, 0xFFFFFFFF, true);
        }

        static void overlay(GuiGraphicsExtractor g) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null) return;
            float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
            int w = mc.getWindow().getGuiScaledWidth();
            int sw = mc.getWindow().getGuiScaledWidth(), sh = mc.getWindow().getGuiScaledHeight();
            if (Settings.get("crosshair")) {
                int cx = sw / 2, cy = sh / 2, ac = Settings.accent();
                g.fill(cx - 7, cy - 1, cx - 2, cy + 1, ac);
                g.fill(cx + 2, cy - 1, cx + 7, cy + 1, ac);
                g.fill(cx - 1, cy - 7, cx + 1, cy - 2, ac);
                g.fill(cx - 1, cy + 2, cx + 1, cy + 7, ac);
            }
            if (Settings.get("keys")) {
                int kx = 8, ky = sh - 76;
                key(g, mc, kx + 18, ky, 16, "W", mc.options.keyUp.isDown());
                key(g, mc, kx, ky + 18, 16, "A", mc.options.keyLeft.isDown());
                key(g, mc, kx + 18, ky + 18, 16, "S", mc.options.keyDown.isDown());
                key(g, mc, kx + 36, ky + 18, 16, "D", mc.options.keyRight.isDown());
                Radar.round(g, kx, ky + 36, 52, 10, mc.options.keyJump.isDown() ? Settings.accent() : 0xB0101016);
            }
            if (Settings.get("speed")) {
                Vec3 dm = mc.player.getDeltaMovement();
                String sp = String.format("%.1f b/s", Math.sqrt(dm.x * dm.x + dm.z * dm.z) * 20.0);
                g.text(mc.font, sp, 8, sh - 24, 0xFFFFFFFF, true);
            }
            if (Settings.info) {
                String info = "FPS " + mc.getFps() + "  |  " + mc.player.getDirection().getName()
                        + "  |  x8 " + mc.player.blockPosition().getX() * 8 + " " + mc.player.blockPosition().getZ() * 8
                        + "  |  /8 " + mc.player.blockPosition().getX() / 8 + " " + mc.player.blockPosition().getZ() / 8;
                g.text(mc.font, info, 6, mc.getWindow().getGuiScaledHeight() - 12, Settings.accent(), true);
            }
            int near = 0;
            for (AbstractClientPlayer o : mc.level.players()) {
                if (o == mc.player) continue;
                near++;
                if (Settings.overlay && Settings.esp) {
                    mark(mc, g, o.getPosition(pt).add(0, 1, 0), Settings.accent(), o.getName().getString() + " " + (int)mc.player.distanceTo(o) + "m", pt);
                }
            }
            if (Settings.alert && near > 0) {
                String warn = "! " + near + " player(s) nearby !";
                g.text(mc.font, warn, (w - mc.font.width(warn)) / 2, 24, 0xFFFF4444, true);
            }
            if (Settings.susChunk && Settings.hud) {
                List<SusChunkModule.Result> best = SusChunkModule.top(1);
                String st = "Sus Chunk: " + SusChunkModule.count() + " scanned, best " + (best.isEmpty() ? "-" : String.format("%.1f", best.get(0).score())) + ", min score " + Settings.sens;
                g.text(mc.font, st, (w - mc.font.width(st)) / 2, 12, 0xFFAAAAAA, true);
            }
            if (Settings.geode) {
                for (Geode ge : GEODES.values()) {
                    mark(mc, g, Vec3.atCenterOf(ge.pos()), 0xFFC77DFF, "GEODE " + ge.clusters() + " clusters, " + ge.budding() + " budding", pt);
                }
            }
            if (!Settings.overlay) return;
            if (Settings.storageEsp || Settings.lights) {
                int n = 0;
                for (List<Visuals.StorageEntry> list : Visuals.FOUND.values()) {
                    for (Visuals.StorageEntry e : list) {
                        if (n++ >= 40) break;
                        mark(mc, g, Vec3.atCenterOf(e.pos()), e.stroke(), null, pt);
                    }
                }
            }
            if (Settings.susChunk && Settings.chunkLabels) {
                for (SusChunkModule.Result r : SusChunkModule.top(8)) {
                    if (r.score() < Settings.sens) continue;
                    mark(mc, g, new Vec3(r.chunkX() * 16 + 8, mc.player.getY() + 1, r.chunkZ() * 16 + 8), 0xFFFF9F1C,
                            SusChunkModule.title(r.score()) + " " + (int)r.score(), pt);
                }
            }
        }
    }

    private record Row(String name, String key, Runnable click, List<Row> sub, String desc) {}

    private record Hit(int y, int h, int x, int w, Row row) {}

    private static final class MenuScreen extends Screen {
        private static final String[] TABS = {"Render", "Entities", "Finder", "HUD", "Utility", "Waypoints", "Themes"};
        private static int tab = 0;
        private static String open = "";
        private static int scroll = 0;
        private final List<Hit> hits = new ArrayList<>();
        private final long opened = System.currentTimeMillis();
        private int x, y, w, h, top, bottom, contentH;

        MenuScreen() {
            super(Component.literal("Nova Client"));
        }

        private static Row row(String name, String key, String desc, Row... sub) {
            return new Row(name, key, () -> Settings.flip(key), List.of(sub), desc);
        }

        private static Row action(String name, String desc, Runnable run) {
            return new Row(name, null, run, List.of(), desc);
        }

        private List<Row> rows() {
            if (tab == 0) return List.of(
                    row("Fullbright", "fullbright", "See clearly everywhere"),
                    row("Block ESP", "storageEsp", "Tracers to the blocks you pick",
                            action("Pick blocks...", "Search blocks and set colors", () -> this.minecraft.gui.setScreen(new PickScreen())),
                            row("Block tracers", "blockTracers", "Lines to the nearest blocks"),
                            row("Block boxes", "blockBoxes", "Outline boxes around blocks"),
                            action("Max tracers: " + Settings.tracerCount, "How many lines at once", () -> { Settings.tracerCount = Settings.tracerCount >= 32 ? 4 : Settings.tracerCount * 2; Settings.save(); }),
                            action("Range: " + Settings.range + " chunks", "How far to scan", () -> { Settings.range = Settings.range >= 12 ? 4 : Settings.range + 4; Settings.save(); Visuals.reset(); }),
                            action("Preset: Ores", "Pick every ore at once", () -> Picked.addAll("minecraft:coal_ore", "minecraft:iron_ore", "minecraft:copper_ore", "minecraft:gold_ore",
                                    "minecraft:redstone_ore", "minecraft:lapis_ore", "minecraft:diamond_ore", "minecraft:emerald_ore", "minecraft:deepslate_coal_ore",
                                    "minecraft:deepslate_iron_ore", "minecraft:deepslate_copper_ore", "minecraft:deepslate_gold_ore", "minecraft:deepslate_redstone_ore",
                                    "minecraft:deepslate_lapis_ore", "minecraft:deepslate_diamond_ore", "minecraft:deepslate_emerald_ore", "minecraft:ancient_debris",
                                    "minecraft:nether_gold_ore", "minecraft:nether_quartz_ore")),
                            action("Preset: Storage", "Chests, barrels, spawners...", () -> Picked.addAll("minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest",
                                    "minecraft:barrel", "minecraft:shulker_box", "minecraft:hopper", "minecraft:spawner")),
                            action("Clear all picks", "Unpick every block", Picked::clearAll)),
                    action("ESP strength: " + Settings.POWER[Settings.power], "Line thickness and glow", () -> { Settings.power = (Settings.power + 1) % Settings.POWER.length; Settings.save(); }),
                    row("Screen markers", "markers", "Backup lines drawn on your screen"));
            if (tab == 1) return List.of(
                    row("Player ESP", "esp", "Box and glow on other players",
                            row("Name tags", "names", "Name, distance and health")),
                    row("Player Tracers", "tracers", "Lines to other players"),
                    row("Mob ESP", "mobEsp", "Boxes on hostile mobs",
                            row("Mob tracers", "mobTracers", "Lines to hostile mobs")),
                    row("Item ESP", "itemEsp", "Boxes on dropped items"),
                    row("Player Alert", "alert", "Warns when someone is near"));
            if (tab == 2) return List.of(
                    row("Sus Chunk", "susChunk", "Finds chunks that look like bases",
                            row("Chunk boxes", "chunkBoxes", "Outline the top 3 chunks"),
                            row("Chunk titles", "chunkLabels", "Rating and block counts"),
                            row("Chunk beam", "chunkBeam", "Tall beam through the chunk"),
                            action("Min score: " + Settings.sens, "Lower shows more chunks", () -> { Settings.sens = Settings.sens == 2 ? 3 : Settings.sens == 3 ? 6 : Settings.sens == 6 ? 12 : Settings.sens == 12 ? 20 : 2; Settings.save(); })),
                    row("Geode Finder", "geode", "Marks big amethyst geodes"),
                    row("Light Finder", "lights", "Torches, lanterns, lamps"),
                    row("Hole ESP", "hole", "Safe 1x1 holes on the floor",
                            row("Show all holes", "holeAll", "Include non-obsidian holes"),
                            action("Hole range: " + Settings.holeRange, "How far to look", () -> { Settings.holeRange = Settings.holeRange >= 14 ? 6 : Settings.holeRange + 4; Settings.save(); })));
            if (tab == 3) return List.of(
                    row("Module list", "hud", "Active modules and coordinates",
                            row("Radar", "radar", "Mini map of players and chunks")),
                    row("Info bar", "info", "FPS, direction, Nether coords"),
                    row("Keystrokes", "keys", "WASD and jump display"),
                    row("Speedometer", "speed", "Your speed in blocks per second"),
                    row("Crosshair", "crosshair", "Themed crosshair on screen"));
            if (tab == 4) return List.of(
                    row("Auto Sprint", "sprint", "Always sprint while walking"),
                    row("Zoom", "zoom", "Hold C to zoom in"),
                    row("FPS Booster", "fps", "Lower render distance, no shadows"),
                    row("Chunk Borders", "chunkBorders", "Outline the chunk you are in"));
            if (tab == 5) return List.of(
                    row("Show waypoints", "waypoints", "Boxes and beams at saved spots"),
                    action("Add waypoint here", "Saves your current position", () -> Waypoints.add(this.minecraft.player.blockPosition())),
                    action("Waypoint on top chunk", "Saves the best Sus Chunk", () -> {
                        for (SusChunkModule.Result r : SusChunkModule.top(1)) {
                            Waypoints.add(new BlockPos(r.chunkX() * 16 + 8, this.minecraft.player.blockPosition().getY(), r.chunkZ() * 16 + 8));
                        }
                    }),
                    action("Clear all (" + Waypoints.LIST.size() + ")", "Deletes every waypoint", Waypoints::clear));
            List<Row> themes = new ArrayList<>();
            for (int i = 0; i < Settings.THEMES.length; i++) {
                int n = i;
                themes.add(action((Settings.theme == n ? "> " : "") + Settings.THEMES[n], Settings.theme == n ? "Selected" : "Click to use", () -> { Settings.theme = n; Settings.save(); }));
            }
            return themes;
        }

        protected void init() {}

        @Override
        public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            super.extractRenderState(g, mx, my, delta);
            float t = Math.min(1f, (System.currentTimeMillis() - opened) / 180f);
            int accent = Settings.accent();
            w = Math.min(this.width - 16, 480);
            h = Math.min(this.height - 16, 330);
            x = (this.width - w) / 2;
            y = (this.height - h) / 2 + (int)((1 - t) * (1 - t) * 30);
            Radar.round(g, x - 1, y - 1, w + 2, h + 2, accent);
            Radar.round(g, x, y, w, h, 0xFF101016);
            Radar.round(g, x + 4, y + 4, 86, h - 8, 0xFF181822);
            g.text(this.font, "NOVA", x + 14, y + 12, accent, true);
            g.text(this.font, "CLIENT", x + 14, y + 23, 0xFF8888AA, false);
            for (int i = 0; i < TABS.length; i++) {
                int ty = y + 40 + i * 24;
                if (i == tab) Radar.round(g, x + 8, ty, 78, 20, accent);
                else if (mx >= x + 8 && mx < x + 86 && my >= ty && my < ty + 20) Radar.round(g, x + 8, ty, 78, 20, 0xFF2A2A38);
                g.text(this.font, TABS[i], x + 18, ty + 6, 0xFFFFFFFF, i == tab);
                g.fill(x + 11, ty + 6, x + 13, ty + 14, i == tab ? 0xFFFFFFFF : accent);
            }
            g.text(this.font, TABS[tab], x + 100, y + 10, accent, true);
            g.fill(x + 98, y + 24, x + w - 8, y + 25, 0xFF2A2A38);
            top = y + 30;
            bottom = y + h - 18;
            int cx = x + 98, cw = w - 106;
            hits.clear();
            int ry = top - scroll;
            int total = 0;
            for (Row r : rows()) {
                total += 28;
                ry = drawRow(g, r, cx, ry, cw, mx, my);
                if (!r.sub().isEmpty() && open.equals(r.name())) {
                    for (Row child : r.sub()) {
                        total += 28;
                        ry = drawRow(g, child, cx + 14, ry, cw - 14, mx, my);
                    }
                }
            }
            contentH = total;
            int view = bottom - top;
            scroll = Math.max(0, Math.min(scroll, Math.max(0, contentH - view)));
            if (contentH > view) {
                int barH = Math.max(16, view * view / contentH);
                int barY = top + (view - barH) * scroll / Math.max(1, contentH - view);
                g.fill(x + w - 6, top, x + w - 4, bottom, 0xFF22222E);
                g.fill(x + w - 6, barY, x + w - 4, barY + barH, accent);
            }
            g.text(this.font, "Right-click or + for options  |  scroll for more", x + 100, y + h - 12, 0xFF666677, false);
        }

        private int drawRow(GuiGraphicsExtractor g, Row r, int rx, int ry, int rw, int mx, int my) {
            if (ry < top || ry + 26 > bottom) return ry + 28;
            boolean hover = mx >= rx && mx < rx + rw && my >= ry && my < ry + 26;
            Radar.round(g, rx, ry, rw, 26, hover ? 0xFF2A2A38 : 0xFF1C1C27);
            boolean on = r.key() != null && Settings.get(r.key());
            if (on) g.fill(rx + 1, ry + 6, rx + 3, ry + 20, Settings.accent());
            g.text(this.font, r.name(), rx + 9, ry + 5, 0xFFEEEEEE, false);
            if (r.desc() != null) {
                String d = r.desc();
                while (d.length() > 3 && this.font.width(d) > rw - 70) d = d.substring(0, d.length() - 1);
                g.text(this.font, d, rx + 9, ry + 16, 0xFF77778A, false);
            }
            if (!r.sub().isEmpty()) g.text(this.font, open.equals(r.name()) ? "-" : "+", rx + rw - 44, ry + 9, 0xFF9999AA, false);
            else if (r.key() == null) g.text(this.font, ">", rx + rw - 14, ry + 9, Settings.accent(), false);
            if (r.key() != null) {
                Radar.round(g, rx + rw - 30, ry + 8, 24, 10, on ? Settings.accent() : 0xFF3A3A46);
                Radar.round(g, rx + rw - (on ? 15 : 29), ry + 9, 8, 8, 0xFFFFFFFF);
            }
            hits.add(new Hit(ry, 26, rx, rw, r));
            return ry + 28;
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            double mx = event.x(), my = event.y();
            for (int i = 0; i < TABS.length; i++) {
                int ty = y + 40 + i * 24;
                if (mx >= x + 8 && mx < x + 86 && my >= ty && my < ty + 20) {
                    tab = i;
                    open = "";
                    scroll = 0;
                    return true;
                }
            }
            for (Hit hh : List.copyOf(hits)) {
                if (mx < hh.x() || mx > hh.x() + hh.w() || my < hh.y() || my >= hh.y() + hh.h()) continue;
                Row r = hh.row();
                boolean plus = mx >= hh.x() + hh.w() - 56 && mx < hh.x() + hh.w() - 34;
                // right click, the +/- sign, or a row with no switch opens its dropdown
                if (!r.sub().isEmpty() && (event.button() == 1 || r.key() == null || plus)) {
                    open = open.equals(r.name()) ? "" : r.name();
                } else {
                    r.click().run();
                }
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            scroll = Math.max(0, scroll - (int)Math.signum(sy) * 28);
            return true;
        }

        @Override
        public boolean isPauseScreen() {
            return false;
        }
    }

    private static final class PickScreen extends Screen {
        private static final int SHOWN = 7;
        private final List<Block> matches = new ArrayList<>();
        private String query = "";
        private Block editing;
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
                    .bounds(this.width / 2 - 40, 48 + SHOWN * 18, 80, 20).build());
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
            int left = this.width / 2 - 100;
            g.text(this.font, "Click a block to toggle it, click its square for color", left - 20, 10, 0xFFFFFFFF, true);
            for (int n = 0; n < SHOWN && scroll + n < matches.size(); n++) {
                Block b = matches.get(scroll + n);
                boolean on = Picked.BLOCKS.contains(b);
                int y = 46 + n * 18;
                Radar.round(g, left, y, 200, 17, on ? 0xE64C3391 : 0xE6181822);
                // some blocks (like wall torches) have no item, so they get no icon
                if (b.asItem() != Items.AIR) g.item(new ItemStack(b), left + 3, y);
                g.text(this.font, Picked.id(b).replace("minecraft:", ""), left + 24, y + 5, 0xFFFFFFFF, false);
                Radar.round(g, left + 182, y + 3, 12, 11, 0xFFFFFFFF);
                Radar.round(g, left + 183, y + 4, 10, 9, Picked.color(b));
            }
            if (editing != null) {
                int y = 74 + SHOWN * 18;
                g.text(this.font, "Color for " + Picked.id(editing).replace("minecraft:", ""), left, y, 0xFFFFFFFF, true);
                for (int c = 0; c < Picked.PALETTE.length; c++) {
                    Radar.round(g, left + c * 18, y + 12, 16, 16, Picked.PALETTE[c]);
                }
                g.text(this.font, "Reset", left + 184, y + 16, 0xFFAAAAAA, true);
            }
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            double dx = event.x() - (this.width / 2 - 100);
            int n = (int)Math.floor((event.y() - 46) / 18);
            if (dx >= 0 && dx < 200 && n >= 0 && n < SHOWN && scroll + n < matches.size()) {
                Block b = matches.get(scroll + n);
                if (dx >= 178) editing = b;
                else Picked.toggle(b);
                return true;
            }
            double py = event.y() - (86 + SHOWN * 18);
            if (editing != null && py >= 0 && py < 16 && dx >= 0 && dx < 215) {
                int c = (int)(dx / 18);
                Picked.setColor(editing, c < Picked.PALETTE.length ? c : -1);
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
        public static final String[] THEMES = {"Violet", "Ocean", "Crimson", "Mint", "Rainbow"};
        public static final String[] POWER = {"Normal", "Strong", "Max"};
        private static final int[] COLORS = {0xFF8B5CF6, 0xFF2F8CFF, 0xFFE5484D, 0xFF2FBF8F};
        static final Properties P = new Properties();
        public static boolean susChunk, fullbright, esp, storageEsp, tracers, chunkBoxes, waypoints, radar, lights, names, chunkLabels, hud, geode, sprint, zoom, fps, alert, info, overlay, blockTracers, blockBoxes, hole, holeAll;
        public static int theme = 0, range = 8, sens = 3, power = 2, holeRange = 8, tracerCount = 8;

        // outline thickness and fill opacity for every ESP box
        static float lineW() {
            return power == 0 ? 2.5f : power == 1 ? 4f : 6f;
        }

        static int fillA() {
            return power == 0 ? 0x45 : power == 1 ? 0x78 : 0xA8;
        }

        static int accent() {
            if (theme < COLORS.length) return COLORS[theme];
            return 0xFF000000 | java.awt.Color.HSBtoRGB(System.currentTimeMillis() % 4000 / 4000f, 0.65f, 1f);
        }

        static boolean get(String key) {
            return Boolean.parseBoolean(P.getProperty(key));
        }

        static void flip(String key) {
            P.setProperty(key, String.valueOf(!get(key)));
            apply();
            save();
            Visuals.reset();
        }

        private static void apply() {
            susChunk = get("susChunk"); fullbright = get("fullbright"); esp = get("esp");
            storageEsp = get("storageEsp"); tracers = get("tracers"); chunkBoxes = get("chunkBoxes");
            waypoints = get("waypoints"); radar = get("radar"); lights = get("lights");
            names = get("names"); chunkLabels = get("chunkLabels"); hud = get("hud");
            geode = get("geode"); sprint = get("sprint"); zoom = get("zoom"); fps = get("fps");
            alert = get("alert"); info = get("info"); overlay = get("markers");
            blockTracers = get("blockTracers"); blockBoxes = get("blockBoxes"); hole = get("hole"); holeAll = get("holeAll");
        }

        private static Path file() {
            return FabricLoader.getInstance().getConfigDir().resolve("nova_settings.properties");
        }

        static void load() {
            for (String k : new String[]{"susChunk", "chunkBoxes", "chunkLabels", "waypoints", "radar", "names", "hud", "blockTracers"}) {
                P.setProperty(k, "true");
            }
            try {
                if (Files.exists(file())) {
                    try (var in = Files.newInputStream(file())) { P.load(in); }
                }
                theme = Math.floorMod(Integer.parseInt(P.getProperty("theme", "0")), THEMES.length);
                range = Integer.parseInt(P.getProperty("range", "8"));
                sens = Integer.parseInt(P.getProperty("sens2", "3"));
                holeRange = Integer.parseInt(P.getProperty("holeRange", "8"));
                tracerCount = Integer.parseInt(P.getProperty("tracerCount", "8"));
                power = Math.floorMod(Integer.parseInt(P.getProperty("power", "2")), POWER.length);
            } catch (IOException | NumberFormatException e) {
                LOG.warn("[Nova] could not load settings", e);
            }
            apply();
        }

        static void save() {
            P.setProperty("theme", String.valueOf(theme));
            P.setProperty("range", String.valueOf(range));
            P.setProperty("sens2", String.valueOf(sens));
            P.setProperty("holeRange", String.valueOf(holeRange));
            P.setProperty("tracerCount", String.valueOf(tracerCount));
            P.setProperty("power", String.valueOf(power));
            try (var out = Files.newOutputStream(file())) {
                P.store(out, "Nova");
            } catch (IOException e) {
                LOG.warn("[Nova] could not save settings", e);
            }
        }
    }
}
