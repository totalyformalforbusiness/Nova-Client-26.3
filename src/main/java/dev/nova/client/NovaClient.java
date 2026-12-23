package dev.nova.client;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.LightLayer;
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
import java.util.HashMap;
import java.util.Properties;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.api.ClientModInitializer;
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
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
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
        Freecam.init();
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
        // every toggle that gets its own key: {setting key, label}
        private static final String[][] BINDS = {
                {"esp", "Player ESP"}, {"tracers", "Tracers"}, {"storageEsp", "Block ESP"}, {"mobEsp", "Mob ESP"},
                {"itemEsp", "Item ESP"}, {"hole", "Hole ESP"}, {"susChunk", "Sus Chunk"}, {"lights", "Light Finder"},
                {"geode", "Geode Finder"}, {"freecam", "Freecam"}, {"fullbright", "Fullbright"}, {"all", "All ESP"},
                {"blockTracers", "Block Tracers"}, {"mobTracers", "Mob Tracers"}, {"itemTracers", "Item Tracers"},
                {"chunkTracer", "Chunk Tracer"}, {"geodeTracers", "Geode Tracers"}, {"allTracers", "All Tracers"},
                {"waypointTracers", "Waypoint Tracers"}, {"refresh", "Refresh All ESP"}};
        // default keys: numpad 1-9 and 0, plus numpad . and +. Every key needs a real code (never -1, that crashes the key check).
        // Change them in Options > Controls > Key Binds
        private static final int[] DEFAULTS = {321, 322, 323, 324, 325, 326, 327, 328, 330, 329, 334, 320, 268, 269, 266, 267, 260, 261, 331, 335};
        private static final KeyMapping[] KEYS = new KeyMapping[BINDS.length];
        static final String[] ALL = {"esp", "tracers", "storageEsp", "mobEsp", "itemEsp", "hole", "lights", "geode", "susChunk"};
        // every tracer in Nova; "All Tracers" flips them together
        static final String[] TRACERS = {"tracers", "blockTracers", "mobTracers", "itemTracers", "chunkTracer", "geodeTracers", "waypointTracers"};

        private Menu() {
        }

        static void init() {
            KeyMapping.Category category = KeyMapping.Category.register((Identifier)Identifier.fromNamespaceAndPath((String)"nova", (String)"nova_client"));
            openKey = KeyMappingHelper.registerKeyMapping((KeyMapping)new KeyMapping("key.nova.open_menu", InputConstants.Type.KEYBOARD, 229, category));
            for (int i = 0; i < BINDS.length; i++) {
                KEYS[i] = KeyMappingHelper.registerKeyMapping(new KeyMapping("Nova key - " + BINDS[i][1], InputConstants.Type.KEYBOARD, DEFAULTS[i], category));
            }
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                while (openKey.consumeClick()) {
                    if (client.player == null) continue;
                    client.gui.setScreen((Screen)new MenuScreen());
                }
                for (int i = 0; i < KEYS.length; i++) {
                    while (KEYS[i].consumeClick()) {
                        if (client.player == null) continue;
                        toggle(BINDS[i][0], BINDS[i][1]);
                    }
                }
            });
        }

        // throws away every scan result so everything is searched again from scratch
        static void refreshAll() {
            Visuals.reset();
            SusChunkModule.refresh();
            Extras.GEODES.clear();
            Extras.HOLES = new ArrayList<>();
            Extras.toast("Refreshed all ESP");
        }

        static void toggle(String key, String label) {
            if (key.equals("refresh")) {
                refreshAll();
            } else if (key.equals("allTracers")) {
                boolean any = false;
                for (String k : TRACERS) any |= Settings.get(k);
                Settings.setMany(TRACERS, !any);
                Extras.toast("All tracers " + (!any ? "ON" : "OFF"));
            } else if (key.equals("all")) {
                boolean any = false;
                for (String k : ALL) any |= Settings.get(k);
                Settings.setMany(ALL, !any);
                Extras.toast("All ESP " + (!any ? "ON" : "OFF"));
            } else {
                Settings.flip(key);
                Extras.toast(label + (Settings.get(key) ? " ON" : " OFF"));
            }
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
                if (Settings.esp && Settings.get("glow")) {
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
        private static ClientLevel seen;
        private static int cursor;
        private static long tickNo;
        private static final Map<Long, Result> RAW = new ConcurrentHashMap<Long, Result>();
        private static final Map<Long, Result> RESULTS = new ConcurrentHashMap<Long, Result>();
        private static final Map<Long, Boolean> ALERTED = new ConcurrentHashMap<Long, Boolean>();
        private static final Map<Long, Long> DONE_SUS = new ConcurrentHashMap<Long, Long>();
        private static final Map<Long, Long> DONE_GEO = new ConcurrentHashMap<Long, Long>();
        // block categories: 1 workstations, 2 redstone, 3 player-made building blocks, 4 torches and lanterns, 5 village markers
        private static final Map<Block, Integer> CAT = new java.util.HashMap<Block, Integer>();

        private SusChunkModule() {
        }

        public static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                tickNo++;
                if (client.level != seen) {
                    seen = client.level;
                    RAW.clear();
                    RESULTS.clear();
                    ALERTED.clear();
                    DONE_SUS.clear();
                    DONE_GEO.clear();
                    Extras.GEODES.clear();
                }
                if (client.player == null || client.level == null || !(Settings.susChunk || Settings.geode)) return;
                int range = Settings.susRange;
                int width = range * 2 + 1;
                int pcx = client.player.blockPosition().getX() >> 4;
                int pcz = client.player.blockPosition().getZ() >> 4;
                int scans = 0;
                for (int i = 0; i < 120 && scans < 5; i++) {
                    int n = cursor++ % (width * width);
                    int cx = pcx + n % width - range;
                    int cz = pcz + n / width - range;
                    LevelChunk chunk = client.level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) continue;
                    long k = NovaClient.key(cx, cz);
                    boolean needSus = Settings.susChunk && due(DONE_SUS, k);
                    boolean needGeo = Settings.geode && due(DONE_GEO, k);
                    if (!needSus && !needGeo) continue;
                    if (needSus) {
                        DONE_SUS.put(k, tickNo);
                        scan(chunk);
                    }
                    if (needGeo) {
                        DONE_GEO.put(k, tickNo);
                        Extras.geode(chunk);
                    }
                    scans++;
                }
            });
        }

        // a chunk is scanned once, then again after 30 seconds so new builds show up
        private static boolean due(Map<Long, Long> m, long k) {
            Long last = m.get(k);
            return last == null || tickNo - last > 600;
        }

        private static void buildCats() {
            if (!CAT.isEmpty()) return;
            Set<String> craft = Set.of("crafting_table", "smithing_table", "cartography_table", "fletching_table", "loom", "grindstone",
                    "stonecutter", "enchanting_table", "anvil", "chipped_anvil", "damaged_anvil", "brewing_stand", "beacon", "jukebox");
            Set<String> redstone = Set.of("piston", "sticky_piston", "observer", "repeater", "comparator", "redstone_lamp", "note_block",
                    "daylight_detector", "redstone_block", "target", "tnt");
            Set<String> lightIds = Set.of("torch", "soul_torch", "wall_torch", "soul_wall_torch", "lantern", "soul_lantern", "campfire", "soul_campfire");
            Set<String> village = Set.of("bell", "hay_block", "composter");
            for (Block b : BuiltInRegistries.BLOCK) {
                String n = Picked.id(b).replace("minecraft:", "");
                int c = 0;
                if (craft.contains(n)) c = 1;
                else if (redstone.contains(n)) c = 2;
                else if (n.equals("glass") || n.endsWith("_glass") || n.endsWith("_concrete") || n.endsWith("glazed_terracotta") || n.startsWith("quartz_")
                        || (n.startsWith("polished_") && !n.contains("deepslate") && !n.contains("blackstone") && !n.contains("tuff") && !n.contains("basalt"))) c = 3;
                else if (lightIds.contains(n)) c = 4;
                else if (village.contains(n)) c = 5;
                if (c != 0) CAT.put(b, c);
            }
        }

        private static void scan(LevelChunk chunk) {
            buildCats();
            SusScore sc = new SusScore();
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity || be instanceof ShulkerBoxBlockEntity || be instanceof EnderChestBlockEntity) {
                    ++sc.storage;
                    sc.track(be.getBlockPos().getY());
                    continue;
                }
                if (be instanceof AbstractFurnaceBlockEntity) {
                    ++sc.furnaces;
                    sc.track(be.getBlockPos().getY());
                    continue;
                }
                if (be instanceof HopperBlockEntity) {
                    ++sc.hoppers;
                    sc.track(be.getBlockPos().getY());
                    continue;
                }
                if (be instanceof DispenserBlockEntity) {
                    ++sc.redstone;
                    sc.track(be.getBlockPos().getY());
                }
            }
            int bedBlocks = 0;
            LevelChunkSection[] secs = chunk.getSections();
            for (int si = 0; si < secs.length; si++) {
                LevelChunkSection section = secs[si];
                int baseY = (chunk.getMinSectionY() + si) * 16;
                if (section == null || section.hasOnlyAir() || !section.maybeHas(state -> CAT.containsKey(state.getBlock()) || state.is(BlockTags.BEDS))) continue;
                for (int x = 0; x < 16; ++x) {
                    for (int y = 0; y < 16; ++y) {
                        for (int z = 0; z < 16; ++z) {
                            var st = section.getBlockState(x, y, z);
                            Integer c = CAT.get(st.getBlock());
                            if (c == null) {
                                if (st.is(BlockTags.BEDS)) {
                                    ++bedBlocks;
                                    sc.track(baseY + y);
                                }
                                continue;
                            }
                            switch (c) {
                                case 1: sc.craft++; sc.track(baseY + y); break;
                                case 2: sc.redstone++; sc.track(baseY + y); break;
                                case 3: sc.built++; break;
                                case 4: sc.lights++; break;
                                default: sc.village++; break;
                            }
                        }
                    }
                }
            }
            sc.beds = bedBlocks / 2;
            int cx = chunk.getPos().x();
            int cz = chunk.getPos().z();
            double raw = sc.score();
            RAW.put(NovaClient.key(cx, cz), new Result(cx, cz, raw, title(raw), sc.storage, sc.furnaces, sc.hoppers, sc.beds, sc.detail(), sc.minY, sc.maxY));
            // big bases spread over several chunks, so neighbors add to each other's score
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) recompute(cx + dx, cz + dz);
            }
            Result r = RESULTS.get(NovaClient.key(cx, cz));
            if (r != null && r.score() >= Settings.sens && ALERTED.putIfAbsent(NovaClient.key(cx, cz), true) == null) {
                LOG.info(String.format("[Nova] %s chunk at block (%d, %d): score %.1f (%s)", r.level(), cx * 16 + 8, cz * 16 + 8, r.score(), r.detail()));
                SusChunkModule.append(r);
            }
        }

        private static void recompute(int cx, int cz) {
            Result own = RAW.get(NovaClient.key(cx, cz));
            if (own == null) return;
            double s = own.score();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    Result nb = RAW.get(NovaClient.key(cx + dx, cz + dz));
                    if (nb != null) s += 0.35 * nb.score();
                }
            }
            RESULTS.put(NovaClient.key(cx, cz), new Result(cx, cz, s, title(s), own.storage(), own.furnaces(), own.hoppers(), own.beds(), own.detail(), own.minY(), own.maxY()));
        }

        public static String title(double s) {
            return s >= 28.0 ? "VERY LIKELY BASE" : s >= 20.0 ? "LIKELY BASE" : s >= 12.0 ? "SUSPICIOUS" : s >= 6.0 ? "MILD" : "SOME ACTIVITY";
        }

        public static void refresh() {
            RAW.clear();
            RESULTS.clear();
            ALERTED.clear();
            DONE_SUS.clear();
            DONE_GEO.clear();
            cursor = 0;
        }

        public static int count() {
            return RESULTS.size();
        }

        public static List<Result> top(int n) {
            ArrayList<Result> all = new ArrayList<Result>(RESULTS.values());
            all.sort(Comparator.comparingDouble(Result::score).reversed().thenComparingInt(Result::chunkX).thenComparingInt(Result::chunkZ));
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

        public record Result(int chunkX, int chunkZ, double score, String level, int storage, int furnaces, int hoppers, int beds, String detail, int minY, int maxY) {
            // true when the scan found real depth information (storage, furnaces, beds, workstations, redstone)
            public boolean hasY() {
                return minY <= maxY;
            }
        }
    }

    static final class Visuals {
        static final Map<Long, List<StorageEntry>> FOUND = new ConcurrentHashMap<>();
        private static int RADIUS = 8;
        private static int cursor = 0;
        private static ClientLevel lastLevel;
        // camera eye and look direction for the frame being drawn, used by the shared tracer origin
        private static Vec3 eye = Vec3.ZERO;
        private static Vec3 look = new Vec3(0, 0, 1);
        private static boolean warned = false;

        // everything the screen tracers draw this frame; filled while the world is drawn, read by the HUD
        private static final List<Tgt> SCREEN = new ArrayList<>();
        private static final List<Box2> BOXES = new ArrayList<>();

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
                if (client.player == null || client.level == null || !(Settings.storageEsp || Settings.lights || Settings.get("spawnerEsp"))) {
                    FOUND.clear();
                    return;
                }
                RADIUS = Settings.range;
                int width = RADIUS * 2 + 1;
                int pcx = client.player.blockPosition().getX() >> 4;
                int pcz = client.player.blockPosition().getZ() >> 4;
                int per = Math.min(24, Math.max(6, width * width / 60));
                for (int i = 0; i < per; i++) {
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
            for (int s = 0; s < sections.length && out.size() < 1500; s++) {
                LevelChunkSection section = sections[s];
                if (section == null || section.hasOnlyAir()
                        || !section.maybeHas(st -> wanted(st.getBlock(), st.getLightEmission()))) continue;
                int baseY = (chunk.getMinSectionY() + s) * 16;
                for (int x = 0; x < 16; x++) {
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16 && out.size() < 1500; z++) {
                            var state = section.getBlockState(x, y, z);
                            Block block = state.getBlock();
                            if (!wanted(block, state.getLightEmission())) continue;
                            boolean light = Settings.lights && isLight(block, state.getLightEmission());
                            int color = block == Blocks.SPAWNER && Settings.get("spawnerEsp") ? 0xFFFF3B3B : light && !(Settings.storageEsp && Picked.BLOCKS.contains(block)) ? 0xFFFFE066 : Picked.color(block);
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
            return Settings.storageEsp && Picked.BLOCKS.contains(b) || Settings.lights && isLight(b, emission) || Settings.get("spawnerEsp") && b == Blocks.SPAWNER;
        }

        private static void text(String t, Vec3 at, int color, float scale) {
            // text grows with distance, so labels stay readable from far away
            float s = scale * (float)Math.min(3.5, Math.max(1.0, at.distanceTo(eye) / 24.0));
            Gizmos.billboardText(t, at, TextGizmo.Style.forColorAndCentered(color).withScale(s)).setAlwaysOnTop();
        }

        // boxes keep their real size (growing them with distance looked wrong); far targets get a screen marker instead
        private static double boost(Vec3 at) {
            return 0.0;
        }

        private static void box(AABB box, int color) {
            box(box, color, Settings.fillA(), Settings.lineW());
        }

        // fill 0 = outline only (you can see the skin / block), higher = more see-through color
        private static void box(AABB box, int color, int fill, float width) {
            box(box, color, fill, width, null);
        }

        // Every ESP box goes through here. It is drawn on the screen (a rectangle that is always visible through walls,
        // never smaller than "Min box size", with an optional label) and, if "World boxes" is on, also as a 3D wireframe.
        private static void box(AABB box, int color, int fill, float width, String label) {
            // big boxes (a chunk hotspot, a geode) are volumes you walk around and stand inside. A screen rectangle jumps around
            // when some corners are behind you, so these are drawn only as steady 3D outlines, with no fill and no pulsing.
            boolean big = Math.max(Math.max(box.maxX - box.minX, box.maxY - box.minY), box.maxZ - box.minZ) > 3.0;
            if (!big && Settings.get("espScreen") && BOXES.size() < 700) {
                BOXES.add(new Box2(box, color, fill, Math.max(1, Settings.cyc("boxPx", 1)), label));
            }
            if (!Settings.get("espWorld") && !big) return;
            int rgb = color & 0xFFFFFF;
            if (fill <= 0 || big) {
                Gizmos.cuboid(box, GizmoStyle.stroke(0xFF000000 | rgb, width)).setAlwaysOnTop();
                return;
            }
            int alpha = Math.min(255, fill);
            Gizmos.cuboid(box, GizmoStyle.strokeAndFill(0xFF000000 | rgb, width, alpha << 24 | rgb)).setAlwaysOnTop();
        }

        private static void line(Vec3 a, Vec3 b, int color, float width) {
            Gizmos.line(a, b, 0xFF000000 | color & 0xFFFFFF, width).setAlwaysOnTop();
        }

        // the one shared tracer start point: a few blocks in front of the camera, dead center on the crosshair.
        // It sits ahead of the eye so view bobbing barely moves it, and never closer than the target.
        private static Vec3 origin(Vec3 to) {
            double along = to.subtract(eye).dot(look);
            double dist = Math.max(0.6, Math.min(3.0, along * 0.5));
            return eye.add(look.scale(dist));
        }

        // tracers are drawn on the screen (always from the crosshair, any distance, any thickness).
        // The old 3D line can still be switched on with "World lines".
        private static void tracer(Vec3 to, int color, float width) {
            int maxRange = Settings.cyc("tracerRange", 0);
            if (maxRange > 0 && to.distanceTo(eye) > maxRange) return;
            if (Settings.get("tracerWorld")) line(origin(to), to, color, width);
            if (Settings.get("tracerScreen") && SCREEN.size() < 300) SCREEN.add(new Tgt(to, color, (int)to.distanceTo(eye) + "m", true));
        }

        // a marker only, no line
        private static void pin(Vec3 to, int color, String label) {
            if (Settings.get("tracerMark") && SCREEN.size() < 300) SCREEN.add(new Tgt(to, color, label, false));
        }

        private static void render() {
            try {
                renderInner();
            } catch (Throwable t) {
                if (!warned) {
                    warned = true;
                    LOG.error("[Nova] ESP render failed", t);
                }
            }
        }

        private static void renderInner() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || mc.level == null) return;
            // freecam moves the camera every frame, so it is updated here, before anything is drawn
            Freecam.frame(mc);
            SCREEN.clear();
            BOXES.clear();
            // interpolate between ticks so nothing stutters when you jump or move
            float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
            int accent = Settings.accent();
            Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : player;
            eye = cam.getEyePosition(pt);
            look = cam.getViewVector(pt);
            BlockPos pp = BlockPos.containing(eye.x, eye.y, eye.z);
            float lw = Settings.lineW();
            float tw = Settings.widthOf("tracer");

            if (Settings.storageEsp || Settings.lights || Settings.get("spawnerEsp")) {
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
                        if (picks >= 600) continue;
                        Vec3 c = Vec3.atCenterOf(e.pos());
                        if (Settings.blockBoxes) box(new AABB(e.pos()).inflate(0.03), e.stroke(), Settings.fillA(), Settings.lineW(), picks < 12 ? e.name() + " " + (int)Math.sqrt(e.pos().distSqr(pp)) + "m" : null);
                        if (Settings.blockTracers && picks < Settings.cyc("tracerMax", 24)) tracer(c, e.stroke(), tw);
                        if (picks < 3) {
                            text(e.name() + " " + (int)Math.sqrt(e.pos().distSqr(pp)) + "m", c.add(0, 1.1, 0), 0xFFFFFFFF, 0.8f);
                        }
                        picks++;
                    }
                }
            }
            if (Settings.chunkBoxes || Settings.get("chunkTracer")) {
                int rank = 0;
                int worldMin = mc.level.getMinSectionY() * 16;
                int worldMax = worldMin + mc.level.getHeight();
                for (SusChunkModule.Result r : SusChunkModule.top(Math.max(1, Settings.cyc("susTop", 4)))) {
                    if (r.score() < Settings.sens) continue;
                    int color = r.score() >= 28.0 ? 0xFFFF2D2D : r.score() >= 20.0 ? 0xFFFF7A18 : r.score() >= 12.0 ? 0xFFFFD23F : 0xFF55CCFF;
                    double x = r.chunkX() * 16, z = r.chunkZ() * 16;
                    // the hotspot runs from the lowest to the highest block that counted, so you can see how deep a base is
                    double y0 = r.hasY() ? r.minY() - 1 : eye.y - 6;
                    double y1 = r.hasY() ? r.maxY() + 2 : eye.y + 6;
                    double mid = (y0 + y1) / 2.0;
                    if (Settings.chunkBoxes) {
                        // thin column from bedrock to the sky, visible from anywhere
                        Gizmos.cuboid(new AABB(x, worldMin, z, x + 16, worldMax, z + 16), GizmoStyle.stroke(0xFF000000 | color & 0xFFFFFF, lw * 0.5f)).setAlwaysOnTop();
                        // thick box around the hotspot itself
                        box(new AABB(x, y0, z, x + 16, y1, z + 16), color, Settings.fillOf("chunk", 0), lw * 1.2f, SusChunkModule.title(r.score()));
                        if (Settings.get("chunkBeam")) line(new Vec3(x + 8, worldMin, z + 8), new Vec3(x + 8, worldMax, z + 8), color, lw * 0.6f);
                    }
                    if (Settings.get("chunkTracer") && rank == 0) tracer(new Vec3(x + 8, mid, z + 8), color, tw);
                    pin(new Vec3(x + 8, mid, z + 8), color, SusChunkModule.title(r.score()) + " " + (int)Math.sqrt(Math.pow(x + 8 - eye.x, 2) + Math.pow(z + 8 - eye.z, 2)) + "m");
                    rank++;
                    if (!Settings.chunkLabels || !Settings.chunkBoxes) continue;
                    Vec3 at = new Vec3(x + 8, y1 + 3, z + 8);
                    int dist = (int)Math.sqrt(Math.pow(x + 8 - eye.x, 2) + Math.pow(z + 8 - eye.z, 2));
                    text(SusChunkModule.title(r.score()) + "  " + dist + "m", at, color, 1.4f);
                    text(String.format("score %.1f | ", r.score()) + r.detail() + (r.hasY() ? " | y " + r.minY() + " to " + r.maxY() : ""), at.add(0, -1.6, 0), 0xFFFFFFFF, 0.8f);
                }
            }
            if (Settings.hole) {
                for (Extras.Hole h : Extras.HOLES) {
                    BlockPos hp = h.pos();
                    box(new AABB(hp.getX() + 0.05, hp.getY(), hp.getZ() + 0.05, hp.getX() + 0.95, hp.getY() + 0.12, hp.getZ() + 0.95).inflate(boost(Vec3.atCenterOf(hp))), h.color());
                }
            }
            if (Settings.get("chunkBorders")) {
                double bx = (pp.getX() >> 4) * 16, bz = (pp.getZ() >> 4) * 16;
                double by = Math.floor(eye.y / 16.0) * 16.0;
                Gizmos.cuboid(new AABB(bx, by - 16, bz, bx + 16, by + 32, bz + 16), GizmoStyle.stroke(0xFF000000 | accent & 0xFFFFFF, lw * 0.5f)).setAlwaysOnTop();
            }
            double playerRange = Settings.rangeOf("player", 128);
            for (AbstractClientPlayer other : mc.level.players()) {
                boolean self = other == player;
                // in freecam your own body gets a box too, so you can see where you left it
                if (self && !Freecam.on) continue;
                Vec3 p = other.getPosition(pt);
                if (p.distanceTo(eye) > playerRange) continue;
                int pc = Settings.colorOf("player", accent);
                if (Settings.esp) {
                    String plabel = null;
                    if (Settings.names) {
                        plabel = self ? "You" : other.getName().getString();
                        if (Settings.get("nameDist")) plabel += "  " + (int)p.distanceTo(eye) + "m";
                        if (Settings.get("nameHp")) plabel += "  " + (int)other.getHealth() + " hp";
                    }
                    box(new AABB(p.x - 0.4, p.y - 0.02, p.z - 0.4, p.x + 0.4, p.y + other.getBbHeight() + 0.05, p.z + 0.4),
                            pc, Settings.fillOf("player", 0), Settings.widthOf("player"), plabel);
                    if (Settings.names && Settings.get("espWorld")) {
                        float sc = Settings.nameScale();
                        int hp = (int)other.getHealth();
                        int hpColor = hp >= 14 ? 0xFF55FF55 : hp >= 7 ? 0xFFFFDD55 : 0xFFFF5555;
                        Vec3 tag = p.add(0, other.getBbHeight() + 0.35, 0);
                        text(self ? "You" : other.getName().getString(), tag.add(0, 0.5 * sc, 0), 0xFFFFFFFF, sc);
                        String info = "";
                        if (Settings.get("nameDist")) info += (int)p.distanceTo(eye) + "m";
                        if (Settings.get("nameHp")) info += (info.isEmpty() ? "" : "  ") + hp + " hp";
                        if (!info.isEmpty()) text(info, tag, Settings.get("nameHp") ? hpColor : 0xFFFFFFFF, sc * 0.8f);
                    }
                }
                if (Settings.tracers && !self) tracer(p.add(0, other.getBbHeight() / 2, 0), pc, tw);
            }
            if (Settings.get("mobEsp")) {
                double mr = Settings.rangeOf("mob", 64);
                int mcol = Settings.colorOf("mob", 0xFFFF4D4D);
                int mfill = Settings.fillOf("mob", 0);
                float mlw = Settings.widthOf("mob");
                List<Monster> mobs = new ArrayList<>(mc.level.getEntitiesOfClass(Monster.class,
                        new AABB(eye.x - mr, eye.y - mr, eye.z - mr, eye.x + mr, eye.y + mr, eye.z + mr)));
                mobs.sort(Comparator.comparingDouble((Monster m) -> m.position().distanceToSqr(eye)));
                int n = 0;
                for (Monster m : mobs) {
                    if (n++ >= 40) break;
                    Vec3 p = m.getPosition(pt);
                    double hw = m.getBbWidth() / 2.0;
                    box(new AABB(p.x - hw, p.y, p.z - hw, p.x + hw, p.y + m.getBbHeight(), p.z + hw), mcol, mfill, mlw,
                            m.getName().getString() + " " + (int)p.distanceTo(eye) + "m");
                    if (Settings.get("mobTracers")) tracer(p.add(0, m.getBbHeight() / 2, 0), mcol, tw * 0.8f);
                }
            }
            if (Settings.get("itemEsp")) {
                double ir = Settings.rangeOf("item", 48);
                int icol = Settings.colorOf("item", 0xFF66FFB2);
                int ifill = Settings.fillOf("item", 0);
                float ilw = Settings.widthOf("item");
                List<ItemEntity> items = new ArrayList<>(mc.level.getEntitiesOfClass(ItemEntity.class,
                        new AABB(eye.x - ir, eye.y - ir, eye.z - ir, eye.x + ir, eye.y + ir, eye.z + ir)));
                items.sort(Comparator.comparingDouble((ItemEntity ie) -> ie.position().distanceToSqr(eye)));
                int n = 0;
                for (ItemEntity ie : items) {
                    if (n++ >= 30) break;
                    Vec3 p = ie.getPosition(pt);
                    box(new AABB(p.x - 0.25, p.y, p.z - 0.25, p.x + 0.25, p.y + 0.5, p.z + 0.25), icol, ifill, ilw,
                            n <= 8 ? ie.getItem().getHoverName().getString() + " x" + ie.getItem().getCount() : null);
                    if (Settings.get("itemTracers")) tracer(p.add(0, 0.25, 0), icol, tw * 0.8f);
                    if (n <= 8) text(ie.getItem().getHoverName().getString() + " x" + ie.getItem().getCount(), p.add(0, 0.9, 0), icol, 0.7f);
                }
            }
            if (Settings.get("trajectory")) {
                ItemStack held = player.getMainHandItem();
                double speed = 0.0, grav = 0.03;
                if (held.is(Items.BOW)) {
                    int use = player.getTicksUsingItem();
                    float f = use / 20.0f;
                    f = Math.min(1.0f, (f * f + f * 2.0f) / 3.0f);
                    if (use > 0) {
                        speed = f * 3.0;
                        grav = 0.05;
                    }
                } else if (held.is(Items.ENDER_PEARL) || held.is(Items.SNOWBALL) || held.is(Items.EGG)) {
                    speed = 1.5;
                }
                if (speed > 0.0) {
                    Vec3 tpos = player.getEyePosition(pt).subtract(0, 0.1, 0);
                    Vec3 tvel = player.getViewVector(pt).scale(speed);
                    Vec3 dm = player.getDeltaMovement();
                    tvel = tvel.add(dm.x, 0.0, dm.z);
                    for (int i = 0; i < 160; i++) {
                        Vec3 next = tpos.add(tvel);
                        BlockPos tbp = BlockPos.containing(next.x, next.y, next.z);
                        boolean landed = !mc.level.getBlockState(tbp).getCollisionShape(mc.level, tbp).isEmpty();
                        line(tpos, next, 0xFFFFFFFF, Math.max(2f, lw * 0.5f));
                        tpos = next;
                        if (landed) {
                            box(new AABB(tpos.x - 0.3, tpos.y - 0.3, tpos.z - 0.3, tpos.x + 0.3, tpos.y + 0.3, tpos.z + 0.3), 0xFFFF5555, 60, lw);
                            break;
                        }
                        tvel = tvel.scale(0.99).add(0, -grav, 0);
                        if (tpos.y < mc.level.getMinSectionY() * 16 - 8) break;
                    }
                }
            }
            if (Settings.geode) {
                int gcol = 0xFFC77DFF;
                List<Extras.Geode> geodes = new ArrayList<>(Extras.GEODES.values());
                geodes.sort(Comparator.comparingDouble((Extras.Geode ge) -> Vec3.atCenterOf(ge.pos()).distanceToSqr(eye)));
                int n = 0;
                for (Extras.Geode ge : geodes) {
                    if (n++ >= 8) break;
                    Vec3 c = Vec3.atCenterOf(ge.pos());
                    box(new AABB(c.x - 3.5, c.y - 3.5, c.z - 3.5, c.x + 3.5, c.y + 3.5, c.z + 3.5), gcol, Settings.fillOf("geode", 0), Settings.widthOf("geode"),
                            "GEODE " + (int)c.distanceTo(eye) + "m");
                    if (Settings.get("geodeTracers")) tracer(c, gcol, tw);
                    pin(c, gcol, "GEODE " + (int)c.distanceTo(eye) + "m");
                    text("GEODE " + (int)c.distanceTo(eye) + "m  (" + ge.clusters() + " buds, " + ge.budding() + " budding)", c.add(0, 4.5, 0), gcol, 1.0f);
                }
            }
            if (Settings.waypoints) {
                for (BlockPos wp : Waypoints.LIST) {
                    Vec3 c = Vec3.atCenterOf(wp);
                    box(new AABB(wp), 0xFF00E5FF, Settings.fillA(), Settings.lineW(), (int)Math.sqrt(pp.distSqr(wp)) + "m");
                    line(c, c.add(0, 40, 0), 0xFF00E5FF, lw * 0.6f);
                    text((int)Math.sqrt(pp.distSqr(wp)) + "m", c.add(0, 1.5, 0), 0xFF00E5FF, 1.0f);
                    if (Settings.get("waypointTracers")) tracer(c, 0xFF00E5FF, tw * 0.7f);
                }
            }
        }

        record StorageEntry(BlockPos pos, int stroke, int fill, String name, boolean light) {
        }

        // line = a tracer from the crosshair, otherwise only an end marker (used for far players and mobs)
        record Tgt(Vec3 pos, int color, String label, boolean line) {
        }

        // a box that the HUD draws as a screen rectangle
        record Box2(AABB aabb, int color, int fill, int th, String label) {
        }
    }

    private static final class Radar {
        private static boolean warned = false;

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
                        {"Block ESP", "storageEsp"}, {"Mob ESP", "mobEsp"}, {"Item ESP", "itemEsp"}, {"Hole ESP", "hole"},
                        {"Light Finder", "lights"}, {"Sus Chunk", "susChunk"}, {"Geode Finder", "geode"}, {"Spawner ESP", "spawnerEsp"}, {"Trajectory", "trajectory"}, {"Auto Walk", "autoWalk"}, {"Freecam", "freecam"}}) {
                    if (!Settings.get(mod[1])) continue;
                    y += 11;
                    g.fill(4, y + 3, 6, y + 12, Settings.accent());
                    g.text(f, mod[0], 9, y + 4, 0xFFFFFFFF, true);
                }
                BlockPos b = m.player.blockPosition();
                g.text(f, "XYZ " + b.getX() + " " + b.getY() + " " + b.getZ(), 6, y + 18, 0xFFCCCCCC, true);
            }
            try {
                Extras.overlay(g);
            } catch (Throwable t) {
                if (!warned) {
                    warned = true;
                    LOG.error("[Nova] HUD overlay failed", t);
                }
            }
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
        private static final long SESSION_START = System.currentTimeMillis();
        private static KeyMapping zoomKey;
        private static int oldFov = -1;
        // small message that fades out near the bottom of the screen (shown when a keybind flips a module)
        private static String toastText = "";
        private static long toastAt = 0L;
        private static boolean walking = false, dead = false;
        private static int lastWeather = -1;
        private static BlockPos lastPos = BlockPos.ZERO;

        record Geode(BlockPos pos, int clusters, int budding) {}

        record Hole(BlockPos pos, int color) {}

        static volatile List<Hole> HOLES = new ArrayList<>();

        static void toast(String s) {
            toastText = s;
            toastAt = System.currentTimeMillis();
        }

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
                if (mc.level != null) {
                    int wx = mc.level.isThundering() ? 2 : mc.level.isRaining() ? 1 : 0;
                    if (Settings.get("weatherAlert") && lastWeather >= 0 && wx != lastWeather) {
                        toast(wx == 2 ? "Thunderstorm started" : wx == 1 ? "Rain started" : "Weather cleared");
                    }
                    lastWeather = wx;
                }
                if (Settings.get("autoWalk")) {
                    mc.options.keyUp.setDown(true);
                    walking = true;
                } else if (walking) {
                    mc.options.keyUp.setDown(false);
                    walking = false;
                }
                if (Settings.get("deathWp")) {
                    if (mc.player.isDeadOrDying()) {
                        if (!dead) {
                            dead = true;
                            Waypoints.add(lastPos);
                            toast("Death waypoint saved");
                        }
                    } else {
                        dead = false;
                        lastPos = mc.player.blockPosition();
                    }
                }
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
            int clusters = 0, budding = 0, hits = 0;
            long sx = 0, sy = 0, sz = 0;
            LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection sec = sections[i];
                if (sec == null || sec.hasOnlyAir() || !sec.maybeHas(st -> Picked.id(st.getBlock()).contains("amethyst"))) continue;
                for (int x = 0; x < 16; x++) for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) {
                    String id = Picked.id(sec.getBlockState(x, y, z).getBlock());
                    boolean bud = id.equals("minecraft:budding_amethyst");
                    boolean cl = id.equals("minecraft:amethyst_cluster") || id.endsWith("_amethyst_bud");
                    if (bud) budding++;
                    else if (cl) clusters++;
                    else continue;
                    hits++;
                    sx += chunk.getPos().x() * 16 + x;
                    sy += (chunk.getMinSectionY() + i) * 16 + y;
                    sz += chunk.getPos().z() * 16 + z;
                }
            }
            long key = NovaClient.key(chunk.getPos().x(), chunk.getPos().z());
            // budding amethyst only exists in geodes, so even one is enough
            if (budding < 1 && clusters < 6) GEODES.remove(key);
            else GEODES.put(key, new Geode(new BlockPos((int)(sx / hits), (int)(sy / hits), (int)(sz / hits)), clusters, budding));
        }

        // turns a world position into a screen position; null when it is behind you
        private static int[] project(Minecraft mc, GuiGraphicsExtractor g, Vec3 point, float pt) {
            Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
            Vec3 look = cam.getViewVector(pt);
            Vec3 rel = point.subtract(cam.getEyePosition(pt));
            double depth = rel.dot(look);
            if (depth < 0.2) return null;
            double yaw = Math.toRadians(cam.getViewYRot(pt));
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

        // screen tracer: a line from the crosshair to the target, a dot, and a label
        private static void mark(Minecraft mc, GuiGraphicsExtractor g, Vec3 at, int color, String label, float pt) {
            int[] p = project(mc, g, at, pt);
            if (p == null) return;
            int x = p[0], y = p[1];
            if (Math.abs(x) > 4000 || Math.abs(y) > 4000) return;
            int c = 0xFF000000 | color & 0xFFFFFF;
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            line2d(g, w / 2, h / 2, x, y, c);
            g.fill(x - 3, y - 3, x + 3, y + 3, c);
            if (label != null) {
                int lw = mc.font.width(label);
                g.fill(x - lw / 2 - 2, y - 16, x + lw / 2 + 2, y - 5, 0xAA000000);
                g.text(mc.font, label, x - lw / 2, y - 14, c, true);
            }
        }

        // screen position of a world point, measured from the crosshair. Points behind you or off screen are pushed
        // to the screen edge in the direction you would turn. Returns {x, y, 1 if pushed to the edge}
        private static double[] projectEx(Minecraft mc, Vec3 point, float pt) {
            Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
            Vec3 look = cam.getViewVector(pt);
            Vec3 rel = point.subtract(cam.getEyePosition(pt));
            double depth = rel.dot(look);
            double yaw = Math.toRadians(cam.getViewYRot(pt));
            Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
            Vec3 up = right.cross(look);
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            double f = h / 2.0 / Math.tan(Math.toRadians(mc.options.fov().get()) / 2);
            double rx = rel.dot(right), ry = rel.dot(up);
            double dx, dy;
            if (depth > 0.1) {
                dx = rx * f / depth;
                dy = -ry * f / depth;
            } else {
                double len = Math.sqrt(rx * rx + ry * ry);
                if (len < 1.0e-4) {
                    rx = 0;
                    ry = -1;
                    len = 1;
                }
                dx = rx / len * 5000.0;
                dy = -ry / len * 5000.0;
            }
            double mxl = w / 2.0 - 6, myl = h / 2.0 - 6;
            double t = 1.0;
            boolean edge = false;
            if (Math.abs(dx) > mxl || Math.abs(dy) > myl) {
                t = Math.min(mxl / Math.max(1.0e-6, Math.abs(dx)), myl / Math.max(1.0e-6, Math.abs(dy)));
                edge = true;
            }
            return new double[]{w / 2.0 + dx * t, h / 2.0 + dy * t, edge ? 1.0 : 0.0};
        }

        private static void thickLine(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color, int th) {
            double dx = x1 - x0, dy = y1 - y0;
            double len = Math.sqrt(dx * dx + dy * dy);
            if (len < 1.0) return;
            int steps = (int)Math.min(1400, Math.ceil(len / Math.max(1.0, th * 0.8)));
            int half = th / 2;
            for (int i = 0; i <= steps; i++) {
                int px = (int)Math.round(x0 + dx * i / steps);
                int py = (int)Math.round(y0 + dy * i / steps);
                g.fill(px - half, py - half, px - half + th, py - half + th, color);
            }
        }

        // ESP boxes on the screen: the 8 corners of each box are projected, and the rectangle around them is drawn with a
        // fill, an outline and a label. It never hides behind walls and never gets smaller than "Min box size".
        private static void drawBoxes(Minecraft mc, GuiGraphicsExtractor g, float pt) {
            if (Visuals.BOXES.isEmpty()) return;
            Entity cam = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
            Vec3 look = cam.getViewVector(pt);
            Vec3 eyePos = cam.getEyePosition(pt);
            double yaw = Math.toRadians(cam.getViewYRot(pt));
            Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
            Vec3 up = right.cross(look);
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            double f = h / 2.0 / Math.tan(Math.toRadians(mc.options.fov().get()) / 2);
            int minSize = Math.max(4, Settings.cyc("boxMin", 8));
            int ba = Math.max(20, Math.min(100, Settings.cyc("boxAlpha", 75))) * 255 / 100;
            int labels = 0, shown = 0;
            for (Visuals.Box2 b : new ArrayList<>(Visuals.BOXES)) {
                if (shown++ >= 500) break;
                AABB a = b.aabb();
                double minX = 1.0e9, minY = 1.0e9, maxX = -1.0e9, maxY = -1.0e9;
                boolean any = false;
                for (int i = 0; i < 8; i++) {
                    double wx = (i & 1) == 0 ? a.minX : a.maxX;
                    double wy = (i & 2) == 0 ? a.minY : a.maxY;
                    double wz = (i & 4) == 0 ? a.minZ : a.maxZ;
                    Vec3 rel = new Vec3(wx - eyePos.x, wy - eyePos.y, wz - eyePos.z);
                    double depth = rel.dot(look);
                    if (depth <= 0.1) continue;
                    double sx = w / 2.0 + rel.dot(right) * f / depth;
                    double sy = h / 2.0 - rel.dot(up) * f / depth;
                    minX = Math.min(minX, sx);
                    maxX = Math.max(maxX, sx);
                    minY = Math.min(minY, sy);
                    maxY = Math.max(maxY, sy);
                    any = true;
                }
                if (!any) continue;
                int x0 = (int)minX, x1 = (int)maxX, y0 = (int)minY, y1 = (int)maxY;
                if (x1 - x0 < minSize) {
                    int mid = (x0 + x1) / 2;
                    x0 = mid - minSize / 2;
                    x1 = mid + (minSize + 1) / 2;
                }
                if (y1 - y0 < minSize) {
                    int mid = (y0 + y1) / 2;
                    y0 = mid - minSize / 2;
                    y1 = mid + (minSize + 1) / 2;
                }
                if (x1 < 0 || x0 > w || y1 < 0 || y0 > h) continue;
                int rgb = b.color() & 0xFFFFFF;
                int col = ba << 24 | rgb;
                int th = b.th();
                int fx0 = Math.max(x0, -4), fx1 = Math.min(x1, w + 4), fy0 = Math.max(y0, -4), fy1 = Math.min(y1, h + 4);
                if (b.fill() > 0) g.fill(fx0, fy0, fx1, fy1, Math.min(170, b.fill()) << 24 | rgb);
                // a thin see-through outline; the four edges do not overlap, so the corners are not brighter
                g.fill(x0, y0, x1, y0 + th, col);
                g.fill(x0, y1 - th, x1, y1, col);
                g.fill(x0, y0 + th, x0 + th, y1 - th, col);
                g.fill(x1 - th, y0 + th, x1, y1 - th, col);
                if (b.label() != null && labels++ < 30) {
                    int lw = mc.font.width(b.label());
                    int lx = (x0 + x1) / 2 - lw / 2, ly = y0 - 13;
                    g.fill(lx - 2, ly - 1, lx + lw + 2, ly + 9, 0xB0000000);
                    g.text(mc.font, b.label(), lx, ly, 0xFFFFFFFF, true);
                }
            }
        }

        private static void thinRun(GuiGraphicsExtractor g, boolean xMajor, int s0, int s1, int b, int th, int color) {
            int lo = Math.min(s0, s1), hi = Math.max(s0, s1) + 1;
            int half = th / 2;
            if (xMajor) g.fill(lo, b - half, hi, b - half + th, color);
            else g.fill(b - half, lo, b - half + th, hi, color);
        }

        // a straight line, one pixel wide by default. It is drawn as a few long runs, so it stays cheap at any length.
        private static void thinLine(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color, int th) {
            int dx = x1 - x0, dy = y1 - y0;
            int n = Math.min(6000, Math.max(Math.abs(dx), Math.abs(dy)));
            if (n == 0) return;
            boolean xMajor = Math.abs(dx) >= Math.abs(dy);
            int prevA = 0, runStart = 0, runB = 0;
            for (int i = 0; i <= n; i++) {
                double t = i / (double)n;
                int a = (int)Math.round((xMajor ? x0 : y0) + (xMajor ? dx : dy) * t);
                int b = (int)Math.round((xMajor ? y0 : x0) + (xMajor ? dy : dx) * t);
                if (i == 0) {
                    runStart = a;
                    runB = b;
                    prevA = a;
                    continue;
                }
                if (b != runB) {
                    thinRun(g, xMajor, runStart, prevA, runB, th, color);
                    runStart = a;
                    runB = b;
                }
                prevA = a;
            }
            thinRun(g, xMajor, runStart, prevA, runB, th, color);
        }

        // every tracer: a thin straight line from one shared start point to the target, drawn on the screen.
        // All of its look settings (thickness, opacity, color, start point, range) live in the TRACERS column of the menu.
        private static void drawTracers(Minecraft mc, GuiGraphicsExtractor g, float pt) {
            if (Visuals.SCREEN.isEmpty()) return;
            int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            int th = Math.max(1, Settings.cyc("tracerPx", 1));
            int alpha = Math.max(10, Math.min(100, Settings.cyc("tracerAlpha", 80))) * 255 / 100;
            int colorMode = Settings.cyc("tracerColor", 0);
            int originMode = Settings.cyc("tracerOrigin", 0);
            int ox = w / 2, oy = originMode == 1 ? h - 2 : h / 2;
            boolean marks = Settings.get("tracerMark"), labels = Settings.get("tracerLabels");
            int shown = 0;
            for (Visuals.Tgt t : new ArrayList<>(Visuals.SCREEN)) {
                if (shown++ >= 250) break;
                double[] p = projectEx(mc, t.pos(), pt);
                int ex = (int)p[0], ey = (int)p[1];
                boolean edge = p[2] > 0.5;
                if (!t.line() && edge) continue;
                int rgb = colorMode == 1 ? Settings.accent() & 0xFFFFFF : colorMode == 2 ? 0xFFFFFF : t.color() & 0xFFFFFF;
                int col = alpha << 24 | rgb;
                if (t.line()) {
                    double dx = ex - ox, dy = ey - oy;
                    double len = Math.sqrt(dx * dx + dy * dy);
                    int sx = ox, sy = oy;
                    // from the crosshair, start a few pixels out so the crosshair itself stays clear
                    if (originMode == 0 && len > 16) {
                        sx = ox + (int)(dx / len * 6);
                        sy = oy + (int)(dy / len * 6);
                    }
                    thinLine(g, sx, sy, ex, ey, col, th);
                }
                if (marks || !t.line()) {
                    int half = Math.max(1, th + 1);
                    g.fill(ex - half, ey - half, ex + half + 1, ey + half + 1, col);
                }
                if (labels && !edge && t.label() != null) {
                    int lw = mc.font.width(t.label());
                    int lx = ex - lw / 2, ly = ey - 14;
                    g.fill(lx - 2, ly - 1, lx + lw + 2, ly + 9, 0x80000000);
                    g.text(mc.font, t.label(), lx, ly, 0xFF000000 | rgb, true);
                }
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
            drawBoxes(mc, g, pt);
            drawTracers(mc, g, pt);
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
            if (Freecam.on) {
                int idx = Math.floorMod(Settings.cyc("freecamSpeed", 1), Freecam.NAMES.length);
                String fc = "FREECAM  " + Freecam.NAMES[idx] + "  (Sprint = boost)";
                g.text(mc.font, fc, (sw - mc.font.width(fc)) / 2, 60, Settings.accent(), true);
            }
            if (Settings.get("lightHud")) {
                BlockPos lp = mc.player.blockPosition();
                String lt = "Light  block " + mc.level.getBrightness(LightLayer.BLOCK, lp) + "  sky " + mc.level.getBrightness(LightLayer.SKY, lp);
                g.text(mc.font, lt, (sw - mc.font.width(lt)) / 2, 36, 0xFFFFE066, true);
            }
            if (Settings.get("timer")) {
                long sec = (System.currentTimeMillis() - SESSION_START) / 1000;
                String tm = String.format("Session %d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60);
                g.text(mc.font, tm, (sw - mc.font.width(tm)) / 2, 48, 0xFFCCCCCC, true);
            }
            if (Settings.get("armorHud")) {
                EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.MAINHAND};
                int ay = sh / 2 - 45;
                for (EquipmentSlot sl : slots) {
                    ItemStack st = mc.player.getItemBySlot(sl);
                    if (st.isEmpty()) continue;
                    g.item(st, sw - 24, ay);
                    if (st.isDamageableItem()) {
                        String d = String.valueOf(st.getMaxDamage() - st.getDamageValue());
                        g.text(mc.font, d, sw - 28 - mc.font.width(d), ay + 5, 0xFFFFFFFF, true);
                    }
                    ay += 18;
                }
            }
            if (Settings.get("susList") && Settings.susChunk) {
                int ly = Settings.radar ? 96 : 8;
                int shown = 0;
                for (SusChunkModule.Result r : SusChunkModule.top(6)) {
                    if (r.score() < Settings.sens) continue;
                    int bx = r.chunkX() * 16 + 8, bz = r.chunkZ() * 16 + 8;
                    int dist = (int)Math.sqrt(Math.pow(bx - mc.player.getX(), 2) + Math.pow(bz - mc.player.getZ(), 2));
                    String ln = SusChunkModule.title(r.score()) + "  " + bx + ", " + bz + "  " + dist + "m" + (r.hasY() ? "  y" + r.minY() + "-" + r.maxY() : "");
                    int col = r.score() >= 28.0 ? 0xFFFF5555 : r.score() >= 20.0 ? 0xFFFF9F1C : r.score() >= 12.0 ? 0xFFFFD23F : 0xFF55CCFF;
                    g.text(mc.font, ln, sw - mc.font.width(ln) - 6, ly, col, true);
                    ly += 11;
                    if (++shown >= 5) break;
                }
            }
            if (Settings.info) {
                String info = "FPS " + mc.getFps() + "  |  " + mc.player.getDirection().getName()
                        + "  |  x8 " + mc.player.blockPosition().getX() * 8 + " " + mc.player.blockPosition().getZ() * 8
                        + "  |  /8 " + mc.player.blockPosition().getX() / 8 + " " + mc.player.blockPosition().getZ() / 8;
                g.text(mc.font, info, 6, mc.getWindow().getGuiScaledHeight() - 12, Settings.accent(), true);
            }
            long toastAge = System.currentTimeMillis() - toastAt;
            if (!toastText.isEmpty() && toastAge < 1800) {
                int a = toastAge > 1300 ? (int)(255 * (1800 - toastAge) / 500f) : 255;
                if (a > 16) {
                    int tw = mc.font.width(toastText);
                    int tx = (sw - tw) / 2, ty = sh / 2 + 36;
                    Radar.round(g, tx - 6, ty - 4, tw + 12, 15, (a * 190 / 255) << 24 | 0x101016);
                    g.text(mc.font, toastText, tx, ty, a << 24 | (Settings.accent() & 0xFFFFFF), true);
                }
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

    // Freecam: the camera is moved to an invisible Marker entity, so no fake player is ever created.
    // The marker's position is updated every frame (not every tick), which is what makes it smooth.
    // Any error while running turns Freecam off instead of crashing the game.
    private static final class Freecam {
        static final double[] SPEEDS = {6.0, 14.0, 30.0, 70.0};
        static final String[] NAMES = {"Slow", "Normal", "Fast", "Turbo"};
        static boolean on = false;
        private static Marker cam;
        private static Vec3 pos = Vec3.ZERO;
        private static Vec3 vel = Vec3.ZERO;
        private static Vec3 saved = Vec3.ZERO;
        private static ClientLevel level;
        private static long lastNs = 0L;

        static void init() {
            ClientTickEvents.END_CLIENT_TICK.register(mc -> {
                if (mc.player == null || mc.level == null) {
                    if (on) Settings.P.setProperty("freecam", "false");
                    on = false;
                    cam = null;
                    return;
                }
                try {
                    boolean want = Settings.get("freecam");
                    if (on && mc.level != level) {
                        stop(mc);
                        Settings.P.setProperty("freecam", "false");
                        Settings.save();
                        want = false;
                    }
                    if (want && !on) start(mc);
                    else if (!want && on) stop(mc);
                    if (on) {
                        // keep your real body where it was
                        mc.player.setPos(saved.x, saved.y, saved.z);
                        mc.player.setDeltaMovement(Vec3.ZERO);
                    }
                } catch (Throwable t) {
                    fail(mc, t);
                }
            });
        }

        private static void start(Minecraft mc) {
            level = mc.level;
            saved = mc.player.position();
            // the camera starts at your feet; the marker borrows the player's entity type, so its eye height matches yours
            pos = mc.player.position();
            vel = Vec3.ZERO;
            lastNs = System.nanoTime();
            cam = new Marker(mc.player.getType(), mc.level);
            // other mods (Essential cosmetics) ask the camera entity for its id, and an entity that was never added to the world has none
            cam.setId(Integer.MAX_VALUE - 16);
            cam.setPos(pos.x, pos.y, pos.z);
            cam.setYRot(mc.player.getYRot());
            cam.setXRot(mc.player.getXRot());
            cam.setOldPosAndRot();
            mc.setCameraEntity(cam);
            on = true;
        }

        private static void stop(Minecraft mc) {
            if (mc.player != null) mc.setCameraEntity(mc.player);
            cam = null;
            on = false;
        }

        private static void fail(Minecraft mc, Throwable t) {
            LOG.error("[Nova] Freecam failed and was turned off", t);
            Settings.P.setProperty("freecam", "false");
            try {
                if (mc.player != null) mc.setCameraEntity(mc.player);
            } catch (Throwable ignored) {
            }
            cam = null;
            on = false;
            Extras.toast("Freecam error - turned off (see latest.log)");
        }

        // called every rendered frame from the level render event
        static void frame(Minecraft mc) {
            if (!on || cam == null || mc.player == null) return;
            try {
                long n = System.nanoTime();
                double dt = Math.min(0.1, (n - lastNs) / 1.0e9);
                lastNs = n;
                int idx = Math.floorMod(Settings.cyc("freecamSpeed", 1), SPEEDS.length);
                double speed = SPEEDS[idx] * (mc.options.keySprint.isDown() ? 2.0 : 1.0);
                Vec3 look = mc.player.getViewVector(1.0f);
                double yaw = Math.toRadians(mc.player.getYRot());
                Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
                double fwd = (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
                double side = (mc.options.keyRight.isDown() ? 1 : 0) - (mc.options.keyLeft.isDown() ? 1 : 0);
                double vert = (mc.options.keyJump.isDown() ? 1 : 0) - (mc.options.keyShift.isDown() ? 1 : 0);
                Vec3 dir = look.scale(fwd).add(right.scale(side)).add(0, vert, 0);
                Vec3 want = dir.lengthSqr() > 1.0e-4 ? dir.normalize().scale(speed) : Vec3.ZERO;
                // ease toward the wanted speed so starting and stopping feel smooth
                vel = vel.add(want.subtract(vel).scale(Math.min(1.0, dt * 10.0)));
                pos = pos.add(vel.scale(dt));
                cam.setPos(pos.x, pos.y, pos.z);
                cam.setYRot(mc.player.getYRot());
                cam.setXRot(mc.player.getXRot());
                // old = current, so the camera shows exactly this frame with no tick interpolation lag
                cam.setOldPosAndRot();
            } catch (Throwable t) {
                fail(mc, t);
            }
        }
    }

    private record Row(String name, String key, Runnable click, List<Row> sub, String desc,
                       String skey, int min, int max, int step, int def, String unit) {}

    private record Cell(int x, int y, int w, int h, Row row, boolean module, String id) {}

    // Category columns with dropdowns: click a module to switch it on or off, right-click (or the arrow) to open its settings.
    private static final class MenuScreen extends Screen {
        private static final String[] CATS = {"RENDER", "FINDER", "MISC", "HUD", "TRACERS", "CLIENT"};
        private static final int GAP = 4;
        private static float scroll = 0f, scrollTarget = 0f;
        private static final Set<String> OPEN = new LinkedHashSet<>();
        // smooth 0..1 values for hover glow, switches and dropdowns, keyed by id
        private static final Map<String, Float> ANIM = new HashMap<>();
        private final List<Cell> cells = new ArrayList<>();
        private final long opened = System.currentTimeMillis();
        private long lastNs = System.nanoTime();
        private float fade = 1f, alphaMul = 1f;
        private String query = "";
        private int pw = 90, startX = 0, maxBottom = 0;

        MenuScreen() {
            super(Component.literal("Nova Client"));
            scroll = 0f;
            scrollTarget = 0f;
        }

        private static Row row(String name, String key, String desc, Row... sub) {
            return new Row(name, key, () -> Settings.flip(key), List.of(sub), desc, null, 0, 0, 0, 0, "");
        }

        private static Row action(String name, String desc, Runnable run) {
            return new Row(name, null, run, List.of(), desc, null, 0, 0, 0, 0, "");
        }

        // a module with no switch of its own that only opens a dropdown
        private static Row group(String name, String desc, Row... sub) {
            return new Row(name, null, () -> {}, List.of(sub), desc, null, 0, 0, 0, 0, "");
        }

        // a bar you click (or scroll over) to set a number
        private static Row slider(String name, String skey, int def, int min, int max, int step, String unit, String desc) {
            return new Row(name, null, () -> {}, List.of(), desc, skey, min, max, step, def, unit);
        }

        // the tracer look settings start opened, since that is the point of the column
        static {
            OPEN.add("c4:Look (all tracers)");
        }

        private static final String[] TRACER_COLORS = {"Per target", "Theme", "White"};
        private static final String[] TRACER_ORIGINS = {"Crosshair", "Bottom center"};
        private static final String[] NAME_SIZE = {"Tiny", "Small", "Normal", "Large"};
        private static final String[] COLOR_NAMES = {"Default", "Red", "Orange", "Yellow", "Green", "Cyan", "Blue", "Purple", "Pink", "White", "Brown"};

        // a row that cycles through a list of choices each click
        private static Row pick(String label, String key, int def, String[] opts, String desc) {
            return action(label + ": " + opts[Math.floorMod(Settings.cyc(key, def), opts.length)], desc,
                    () -> Settings.setCyc(key, Math.floorMod(Settings.cyc(key, def) + 1, opts.length)));
        }

        private List<Row> modules(int cat) {
            if (cat == 0) return List.of(
                    row("Fullbright", "fullbright", "See clearly everywhere"),
                    row("Player ESP", "esp", "Box around other players",
                            slider("Fill", "playerFill", 0, 0, 100, 5, "%", "0% = outline only, so skins stay visible"),
                            slider("Line width", "playerLW", 4, 1, 12, 1, "", "Thickness of the box outline"),
                            slider("Range", "playerRange", 128, 16, 256, 16, "m", "How far away players are shown"),
                            pick("Color", "playerColor", 0, COLOR_NAMES, "Default uses your theme"),
                            row("Glow outline", "glow", "Vanilla glow around players"),
                            row("Name tags", "names", "Floating text above players"),
                            pick("Name size", "nameSize", 1, NAME_SIZE, "How big the tag text is"),
                            row("Show distance", "nameDist", "Distance in the tag"),
                            row("Show health", "nameHp", "Health in the tag")),
                    row("Player Tracers", "tracers", "Lines to other players"),
                    row("Mob ESP", "mobEsp", "Boxes on hostile mobs",
                            slider("Fill", "mobFill", 0, 0, 100, 5, "%", "0% = outline only"),
                            slider("Line width", "mobLW", 4, 1, 12, 1, "", "Thickness of the box outline"),
                            slider("Range", "mobRange", 64, 16, 128, 16, "m", "How far away mobs are shown"),
                            pick("Color", "mobColor", 0, COLOR_NAMES, "Default is red"),
                            row("Mob tracers", "mobTracers", "Lines to hostile mobs")),
                    row("Item ESP", "itemEsp", "Boxes on dropped items",
                            slider("Fill", "itemFill", 0, 0, 100, 5, "%", "0% = outline only"),
                            slider("Line width", "itemLW", 3, 1, 12, 1, "", "Thickness of the box outline"),
                            slider("Range", "itemRange", 48, 16, 128, 16, "m", "How far away items are shown"),
                            pick("Color", "itemColor", 0, COLOR_NAMES, "Default is mint green"),
                            row("Item tracers", "itemTracers", "Lines to dropped items")),
                    row("Block ESP", "storageEsp", "Tracers and boxes on blocks you pick",
                            action("Pick blocks...", "Search blocks and set colors", () -> this.minecraft.gui.setScreen(new PickScreen())),
                            row("Block tracers", "blockTracers", "Lines to the nearest blocks"),
                            row("Block boxes", "blockBoxes", "Outline boxes around blocks"),
                            slider("Max tracers", "tracerMax", 24, 4, 128, 4, "", "How many block lines at once"),
                            action("Range: " + Settings.range + " chunks", "How far to scan (your server limits this)", () -> {
                                int[] opts = {4, 8, 12, 16, 24, 32};
                                int next = opts[0];
                                for (int o : opts) {
                                    if (o > Settings.range) { next = o; break; }
                                }
                                Settings.range = next;
                                Settings.save();
                                Visuals.reset();
                            }),
                            action("Preset: Ores", "Pick every ore at once", () -> Picked.addAll("minecraft:coal_ore", "minecraft:iron_ore", "minecraft:copper_ore", "minecraft:gold_ore",
                                    "minecraft:redstone_ore", "minecraft:lapis_ore", "minecraft:diamond_ore", "minecraft:emerald_ore", "minecraft:deepslate_coal_ore",
                                    "minecraft:deepslate_iron_ore", "minecraft:deepslate_copper_ore", "minecraft:deepslate_gold_ore", "minecraft:deepslate_redstone_ore",
                                    "minecraft:deepslate_lapis_ore", "minecraft:deepslate_diamond_ore", "minecraft:deepslate_emerald_ore", "minecraft:ancient_debris",
                                    "minecraft:nether_gold_ore", "minecraft:nether_quartz_ore")),
                            action("Preset: Storage", "Chests, barrels, spawners...", () -> Picked.addAll("minecraft:chest", "minecraft:trapped_chest", "minecraft:ender_chest",
                                    "minecraft:barrel", "minecraft:shulker_box", "minecraft:hopper", "minecraft:spawner")),
                            action("Clear all picks", "Unpick every block", Picked::clearAll)),
                    row("Trajectory", "trajectory", "Path of the bow, pearl, snowball or egg you hold"),
                    row("Chunk Borders", "chunkBorders", "Outline the chunk you are in"),
                    row("Waypoints", "waypoints", "Boxes and beams at saved spots",
                            action("Add waypoint here", "Saves your current position", () -> Waypoints.add(this.minecraft.player.blockPosition())),
                            action("Waypoint on top chunk", "Saves the best Sus Chunk", () -> {
                                for (SusChunkModule.Result r : SusChunkModule.top(1)) {
                                    Waypoints.add(new BlockPos(r.chunkX() * 16 + 8, this.minecraft.player.blockPosition().getY(), r.chunkZ() * 16 + 8));
                                }
                            }),
                            action("Clear all (" + Waypoints.LIST.size() + ")", "Deletes every waypoint", Waypoints::clear)));
            if (cat == 1) return List.of(
                    row("Sus Chunk", "susChunk", "Finds chunks that look like bases",
                            row("Chunk boxes", "chunkBoxes", "Column from bedrock to sky + a box on the base"),
                            row("Chunk titles", "chunkLabels", "Rating and what was found"),
                            row("Chunk tracer", "chunkTracer", "Line to the best chunk"),
                            row("Chunk beam", "chunkBeam", "Tall beam through the chunk"),
                            row("Sus list", "susList", "Top 5 chunks with coords on screen"),
                            slider("Top chunks", "susTop", 4, 1, 10, 1, "", "How many chunks get a box"),
                            slider("Hotspot fill", "chunkFill", 0, 0, 100, 4, "%", "How solid the base box looks"),
                            action("Min score: " + Settings.sens, "Lower shows more chunks", () -> { Settings.sens = Settings.sens == 2 ? 3 : Settings.sens == 3 ? 6 : Settings.sens == 6 ? 12 : Settings.sens == 12 ? 20 : 2; Settings.save(); }),
                            action("Scan range: " + Settings.susRange + " chunks", "Limited by your render distance", () -> {
                                Settings.susRange = Settings.susRange == 8 ? 12 : Settings.susRange == 12 ? 16 : Settings.susRange == 16 ? 24 : Settings.susRange == 24 ? 32 : 8;
                                Settings.save();
                            })),
                    row("Geode Finder", "geode", "Box, tracer and label on amethyst geodes",
                            row("Geode tracers", "geodeTracers", "Line to each geode"),
                            slider("Fill", "geodeFill", 0, 0, 100, 5, "%", "0% = outline only"),
                            slider("Line width", "geodeLW", 4, 1, 12, 1, "", "Thickness of the box outline")),
                    row("Spawner ESP", "spawnerEsp", "Marks mob spawners through walls"),
                    row("Hole ESP", "hole", "Safe 1x1 holes on the floor",
                            row("Show all holes", "holeAll", "Include non-obsidian holes"),
                            action("Hole range: " + Settings.holeRange, "How far to look", () -> { Settings.holeRange = Settings.holeRange >= 14 ? 6 : Settings.holeRange + 4; Settings.save(); })),
                    row("Light Finder", "lights", "Torches, lanterns, lamps"));
            if (cat == 2) return List.of(
                    row("Freecam", "freecam", "Fly the camera, your body stays put",
                            pick("Speed", "freecamSpeed", 1, Freecam.NAMES, "Hold Sprint to go twice as fast")),
                    row("Auto Walk", "autoWalk", "Holds forward for you"),
                    row("Auto Sprint", "sprint", "Always sprint while walking"),
                    row("Zoom", "zoom", "Hold C to zoom in"),
                    row("FPS Booster", "fps", "Lower render distance, no shadows"),
                    row("Weather Notifier", "weatherAlert", "Message when rain or storms start and stop"),
                    row("Death Waypoint", "deathWp", "Saves a waypoint where you die"),
                    row("Player Alert", "alert", "Warns when someone is near"),
                    action("FOV: " + this.minecraft.options.fov().get(), "Click to cycle 70 / 90 / 100 / 110", () -> {
                        int cur = this.minecraft.options.fov().get();
                        this.minecraft.options.fov().set(cur < 90 ? 90 : cur < 100 ? 100 : cur < 110 ? 110 : 70);
                    }));
            if (cat == 3) return List.of(
                    row("Module list", "hud", "Active modules and coordinates"),
                    row("Radar", "radar", "Mini map of players and chunks"),
                    row("Info bar", "info", "FPS, direction, Nether coords"),
                    row("Keystrokes", "keys", "WASD and jump display"),
                    row("Speedometer", "speed", "Your speed in blocks per second"),
                    row("Armor HUD", "armorHud", "Armor and held item with durability"),
                    row("Light level", "lightHud", "Block and sky light where you stand"),
                    row("Session timer", "timer", "How long you have been playing"),
                    row("Crosshair", "crosshair", "Themed crosshair on screen"));
            if (cat == 4) return List.of(
                    row("All tracers", "tracerScreen", "Master switch: nothing is drawn when this is off"),
                    action("Flip every tracer", "Turns every tracer below on or off together", () -> Menu.toggle("allTracers", "All Tracers")),
                    row("Players", "tracers", "Lines to other players"),
                    row("Mobs", "mobTracers", "Lines to hostile mobs"),
                    row("Items", "itemTracers", "Lines to dropped items"),
                    row("Blocks and spawners", "blockTracers", "Lines to the blocks you picked"),
                    row("Chunks", "chunkTracer", "Line to the best Sus Chunk"),
                    row("Geodes", "geodeTracers", "Line to each geode"),
                    row("Waypoints", "waypointTracers", "Line to each saved waypoint"),
                    group("Look (all tracers)", "These settings change every tracer",
                            slider("Thickness", "tracerPx", 1, 1, 4, 1, "px", "1 = a thin straight line"),
                            slider("Opacity", "tracerAlpha", 80, 10, 100, 5, "%", "How see-through the lines are"),
                            pick("Color", "tracerColor", 0, TRACER_COLORS, "Per target, your theme, or white"),
                            pick("Starts at", "tracerOrigin", 0, TRACER_ORIGINS, "The crosshair or the bottom of the screen"),
                            slider("Max distance", "tracerRange", 0, 0, 512, 16, "m", "Farther targets get no line. 0 = no limit"),
                            slider("Max block lines", "tracerMax", 24, 4, 128, 4, "", "Block tracers shown at once"),
                            row("End markers", "tracerMark", "Small square at the end of each line"),
                            row("Distance labels", "tracerLabels", "Meters at the end of each line"),
                            row("World lines", "tracerWorld", "Also draw lines in the 3D world")));
            return List.of(
                    action("Theme: " + Settings.THEMES[Settings.theme], "Click to cycle the accent color", () -> { Settings.theme = (Settings.theme + 1) % Settings.THEMES.length; Settings.save(); }),
                    row("Screen boxes", "espScreen", "ESP boxes on your screen: through walls, any distance"),
                    row("World boxes", "espWorld", "Also draw 3D wireframe boxes in the world"),
                    group("Box Style", "Thin see-through outlines",
                            slider("Outline thickness", "boxPx", 1, 1, 4, 1, "px", "1 = a thin line"),
                            slider("Outline opacity", "boxAlpha", 75, 20, 100, 5, "%", "How see-through the outline is"),
                            slider("Box fill", "boxFill", 0, 0, 100, 5, "%", "0% = outline only"),
                            slider("Min box size", "boxMin", 8, 4, 30, 1, "px", "Smallest a far box can get on screen"),
                            slider("3D box width", "boxLW", 5, 1, 12, 1, "", "Only used by World boxes")),
                    action("ESP strength: " + Settings.POWER[Settings.power], "Multiplies 3D line widths", () -> { Settings.power = (Settings.power + 1) % Settings.POWER.length; Settings.save(); }),
                    action("Toggle all ESP", "Turns every ESP module on or off", () -> Menu.toggle("all", "All ESP")),
                    action("Refresh all ESP", "Rescan everything from scratch", () -> Menu.refreshAll()),
                    action("Keybinds", "Options > Controls > Key Binds > Nova Client", () -> Extras.toast("Options > Controls > Key Binds > Nova Client")));
        }

        private List<Row> search() {
            List<Row> out = new ArrayList<>();
            String q = query.toLowerCase().trim();
            if (q.isEmpty()) return out;
            for (int cat = 0; cat < CATS.length; cat++) {
                for (Row r : modules(cat)) {
                    boolean hit = r.name().toLowerCase().contains(q);
                    for (Row sub : r.sub()) {
                        if (sub.name().toLowerCase().contains(q)) hit = true;
                    }
                    if (hit && out.size() < 14) out.add(r);
                }
            }
            return out;
        }

        private void layout() {
            int n = CATS.length + 1;
            pw = Math.max(66, Math.min(112, (this.width - 12 - GAP * (n - 1)) / n));
            startX = (this.width - (pw * n + GAP * (n - 1))) / 2;
        }

        protected void init() {
            layout();
            int sx = startX + CATS.length * (pw + GAP);
            EditBox box = new EditBox(this.font, sx + 3, 33, pw - 6, 16, Component.literal("Search"));
            box.setValue(query);
            box.setResponder(text -> query = text);
            this.addRenderableWidget(box);
            this.setInitialFocus(box);
        }

        private static float ease(float p) {
            float q = 1f - Math.max(0f, Math.min(1f, p));
            return 1f - q * q * q;
        }

        // colour with the current fade applied
        private int c(int argb) {
            int a = (int)(((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alphaMul)));
            return a << 24 | (argb & 0xFFFFFF);
        }

        private static int mix(int a, int b, float t) {
            t = Math.max(0f, Math.min(1f, t));
            int r = 0;
            for (int s = 24; s >= 0; s -= 8) {
                int ca = (a >>> s) & 0xFF;
                int cb = (b >>> s) & 0xFF;
                r |= ((int)(ca + (cb - ca) * t) & 0xFF) << s;
            }
            return r;
        }

        private float anim(String id, float target, float dt) {
            float v = ANIM.getOrDefault(id, target);
            v += (target - v) * Math.min(1f, dt * 14f);
            if (Math.abs(target - v) < 0.004f) v = target;
            ANIM.put(id, v);
            return v;
        }

        private void txt(GuiGraphicsExtractor g, String s, int tx, int ty, int color, boolean shadow) {
            int cc = c(color);
            if ((cc >>> 24) < 16) return;
            g.text(this.font, s, tx, ty, cc, shadow);
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            super.extractRenderState(g, mx, my, delta);
            layout();
            long now = System.currentTimeMillis();
            long ns = System.nanoTime();
            float dt = Math.min(0.1f, (ns - lastNs) / 1.0e9f);
            lastNs = ns;
            fade = ease((now - opened) / 220f);
            int accent = Settings.accent();
            cells.clear();
            scroll += (scrollTarget - scroll) * Math.min(1f, dt * 16f);
            if (Math.abs(scrollTarget - scroll) < 0.4f) scroll = scrollTarget;
            maxBottom = 0;
            for (int i = 0; i < CATS.length; i++) {
                int px = startX + i * (pw + GAP);
                float pe = ease((now - opened - i * 45L) / 260f);
                alphaMul = fade * pe;
                int y = 16 - (int)((1f - pe) * 14f) - (int)scroll;
                y = drawPanel(g, CATS[i], modules(i), "c" + i, px, y, mx, my, dt, accent);
                maxBottom = Math.max(maxBottom, y + (int)scroll);
            }
            // search column: fixed in place, the text box sits in the gap under the header
            int sx = startX + CATS.length * (pw + GAP);
            float spe = ease((now - opened - CATS.length * 45L) / 260f);
            alphaMul = fade * spe;
            g.fill(sx, 16, sx + pw, 31, c(0xFF181822));
            g.fill(sx, 31, sx + pw, 33, c(accent));
            txt(g, "SEARCH", sx + (pw - this.font.width("SEARCH")) / 2, 20, 0xFFFFFFFF, true);
            List<Row> res = search();
            int ry = 52;
            if (query.trim().isEmpty()) {
                txt(g, "Type to find a module", sx + 3, 54, 0xFF77778A, false);
            } else if (res.isEmpty()) {
                txt(g, "No match", sx + 3, 54, 0xFF77778A, false);
            } else {
                for (Row r : res) ry = drawModule(g, r, sx, ry, "s", mx, my, dt, accent);
                g.fill(sx, ry, sx + pw, ry + 1, c(accent));
            }
            alphaMul = fade;
            float maxScroll = Math.max(0, maxBottom - (this.height - 26));
            scrollTarget = Math.max(0f, Math.min(scrollTarget, maxScroll));
            scroll = Math.max(0f, Math.min(scroll, maxScroll));
            String hint = "Click a module to switch it  |  right-click for its settings  |  scroll to move  |  Esc closes";
            txt(g, hint, (this.width - this.font.width(hint)) / 2, this.height - 11, 0xFF777788, true);
        }

        private int drawPanel(GuiGraphicsExtractor g, String title, List<Row> rs, String pid, int px, int y, int mx, int my, float dt, int accent) {
            int on = 0;
            for (Row r : rs) {
                if (r.key() != null && Settings.get(r.key())) on++;
            }
            g.fill(px, y, px + pw, y + 15, c(0xFF181822));
            g.fill(px, y + 15, px + pw, y + 17, c(accent));
            txt(g, title, px + (pw - this.font.width(title)) / 2, y + 4, 0xFFFFFFFF, true);
            if (on > 0) {
                String cnt = String.valueOf(on);
                txt(g, cnt, px + pw - this.font.width(cnt) - 4, y + 4, accent, false);
            }
            y += 17;
            for (Row r : rs) y = drawModule(g, r, px, y, pid, mx, my, dt, accent);
            g.fill(px, y, px + pw, y + 1, c(accent));
            return y + 1;
        }

        private int drawModule(GuiGraphicsExtractor g, Row r, int px, int y, String pid, int mx, int my, float dt, int accent) {
            String ok = pid + ":" + r.name();
            boolean hover = mx >= px && mx < px + pw && my >= y && my < y + 14;
            boolean on = r.key() != null && Settings.get(r.key());
            float hv = anim(ok + "h", hover ? 1f : 0f, dt);
            float sw = anim(ok + "s", on ? 1f : 0f, dt);
            int bg = mix(mix(0xFF12121A, 0xFF222230, hv), 0xFF000000 | (accent & 0xFFFFFF), 0.16f * sw);
            g.fill(px, y, px + pw, y + 14, c(bg));
            if (sw > 0.02f) g.fill(px, y + 2, px + 2, y + 12, c(accent));
            txt(g, r.name(), px + 7 + (int)(hv * 2), y + 3, mix(0xFF9A9AAA, 0xFFFFFFFF, Math.max(sw, hv * 0.7f)), false);
            boolean open = OPEN.contains(ok);
            float oa = anim(ok + "o", open ? 1f : 0f, dt);
            if (!r.sub().isEmpty()) txt(g, oa > 0.5f ? "v" : ">", px + pw - 9, y + 3, 0xFF8888A0, false);
            cells.add(new Cell(px, y, pw, 14, r, true, ok));
            y += 14;
            if (oa > 0.02f) {
                float keep = alphaMul;
                alphaMul = keep * oa;
                for (Row sub : r.sub()) y = drawSetting(g, sub, px, y, ok + "/" + sub.name(), mx, my, dt, accent);
                alphaMul = keep;
            }
            return y;
        }

        private int drawSetting(GuiGraphicsExtractor g, Row s, int px, int y, String id, int mx, int my, float dt, int accent) {
            if (s.skey() != null) {
                g.fill(px, y, px + pw, y + 22, c(0xFF0C0C12));
                int v = Settings.cyc(s.skey(), s.def());
                String vs = v + s.unit();
                txt(g, s.name(), px + 7, y + 2, 0xFFCCCCD8, false);
                txt(g, vs, px + pw - 5 - this.font.width(vs), y + 2, 0xFFFFFFFF, false);
                int bx = px + 7, bw = pw - 14;
                float frac = Math.max(0f, Math.min(1f, (v - s.min()) / (float)(s.max() - s.min())));
                int fw = (int)(bw * frac);
                g.fill(bx, y + 14, bx + bw, y + 18, c(0xFF2A2A38));
                g.fill(bx, y + 14, bx + fw, y + 18, c(accent));
                g.fill(bx + fw - 1, y + 12, bx + fw + 1, y + 20, c(0xFFFFFFFF));
                cells.add(new Cell(px, y, pw, 22, s, false, id));
                return y + 22;
            }
            boolean hover = mx >= px && mx < px + pw && my >= y && my < y + 14;
            float hv = anim(id + "h", hover ? 1f : 0f, dt);
            g.fill(px, y, px + pw, y + 14, c(mix(0xFF0C0C12, 0xFF1A1A24, hv)));
            txt(g, s.name(), px + 7, y + 3, mix(0xFFAAAABC, 0xFFFFFFFF, hv), false);
            if (s.key() != null) {
                boolean on = Settings.get(s.key());
                float sw = anim(id + "s", on ? 1f : 0f, dt);
                Radar.round(g, px + pw - 24, y + 3, 18, 9, c(mix(0xFF3A3A46, 0xFF000000 | (accent & 0xFFFFFF), sw)));
                int kx = px + pw - 22 + (int)(9 * sw);
                g.fill(kx, y + 5, kx + 5, y + 10, c(0xFFFFFFFF));
            } else {
                txt(g, ">", px + pw - 10, y + 3, accent, false);
            }
            cells.add(new Cell(px, y, pw, 14, s, false, id));
            return y + 14;
        }

        private static void setSlider(Row r, Cell cell, double mx) {
            int bx = cell.x() + 7, bw = cell.w() - 14;
            double frac = Math.max(0.0, Math.min(1.0, (mx - bx) / (double)bw));
            int steps = Math.max(1, (r.max() - r.min()) / r.step());
            int v = r.min() + (int)Math.round(frac * steps) * r.step();
            Settings.setCyc(r.skey(), Math.max(r.min(), Math.min(r.max(), v)));
        }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            double mx = event.x(), my = event.y();
            for (Cell cell : List.copyOf(cells)) {
                if (mx < cell.x() || mx >= cell.x() + cell.w() || my < cell.y() || my >= cell.y() + cell.h()) continue;
                Row r = cell.row();
                if (cell.module()) {
                    boolean arrow = !r.sub().isEmpty() && mx >= cell.x() + cell.w() - 16;
                    // right click, the arrow, or a module with no switch opens its settings
                    if (!r.sub().isEmpty() && (event.button() == 1 || arrow || r.key() == null)) {
                        if (!OPEN.remove(cell.id())) OPEN.add(cell.id());
                    } else {
                        r.click().run();
                    }
                } else if (r.skey() != null) {
                    setSlider(r, cell, mx);
                } else {
                    r.click().run();
                }
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double sx, double sy) {
            // scrolling over a bar nudges its value, anywhere else scrolls the columns
            for (Cell cell : List.copyOf(cells)) {
                Row r = cell.row();
                if (r.skey() == null) continue;
                if (mx < cell.x() || mx >= cell.x() + cell.w() || my < cell.y() || my >= cell.y() + cell.h()) continue;
                int cur = Settings.cyc(r.skey(), r.def());
                int next = cur + (sy > 0 ? r.step() : -r.step());
                Settings.setCyc(r.skey(), Math.max(r.min(), Math.min(r.max(), next)));
                return true;
            }
            scrollTarget = Math.max(0f, scrollTarget - (float)Math.signum(sy) * 36f);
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
        public int craft;
        public int redstone;
        public int built;
        public int lights;
        public int village;
        public int minY = Integer.MAX_VALUE;
        public int maxY = Integer.MIN_VALUE;

        // remembers the lowest and highest block that counted, so Sus Chunk can show how deep a base is
        public void track(int y) {
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }

        public double score() {
            double s = 3.0 * Math.sqrt(storage) + 2.0 * Math.sqrt(furnaces) + 2.0 * Math.sqrt(beds) + 1.2 * Math.sqrt(hoppers)
                    + 2.5 * Math.sqrt(craft) + 1.5 * Math.sqrt(redstone)
                    + Math.min(8.0, 0.4 * Math.sqrt(built)) + Math.min(3.0, 0.3 * Math.sqrt(lights));
            int kinds = (storage > 0 ? 1 : 0) + (furnaces > 0 ? 1 : 0) + (beds > 0 ? 1 : 0) + (hoppers > 0 ? 1 : 0) + (craft > 0 ? 1 : 0) + (redstone > 0 ? 1 : 0);
            if (kinds >= 3) s += 4.0;
            if (kinds >= 5) s += 4.0;
            // villages have beds, workstations and bells too, so they count for less
            if (village > 0) s *= 0.5;
            return s;
        }

        private static void part(StringBuilder sb, String name, int v) {
            if (v <= 0) return;
            if (sb.length() > 0) sb.append(", ");
            sb.append(name).append(' ').append(v);
        }

        public String detail() {
            StringBuilder sb = new StringBuilder();
            part(sb, "storage", storage);
            part(sb, "furnaces", furnaces);
            part(sb, "hoppers", hoppers);
            part(sb, "beds", beds);
            part(sb, "workstations", craft);
            part(sb, "redstone", redstone);
            part(sb, "built", built);
            part(sb, "lights", lights);
            if (village > 0) sb.append(" (village?)");
            return sb.length() == 0 ? "nothing" : sb.toString();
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
        public static final String[] THEMES = {"Violet", "Ocean", "Crimson", "Mint", "Sunset", "Gold", "Ice", "Pink", "Rainbow"};
        public static final String[] POWER = {"Normal", "Strong", "Max"};
        private static final int[] COLORS = {0xFF8B5CF6, 0xFF2F8CFF, 0xFFE5484D, 0xFF2FBF8F, 0xFFFF7A18, 0xFFFFC53D, 0xFF7DD3FC, 0xFFFF5FA2};
        static final Properties P = new Properties();
        public static boolean susChunk, fullbright, esp, storageEsp, tracers, chunkBoxes, waypoints, radar, lights, names, chunkLabels, hud, geode, sprint, zoom, fps, alert, info, overlay, blockTracers, blockBoxes, hole, holeAll;
        public static int theme = 0, range = 8, sens = 3, power = 2, holeRange = 8, tracerCount = 8, susRange = 12;

        static int cyc(String key, int def) {
            try {
                return Integer.parseInt(P.getProperty(key, String.valueOf(def)));
            } catch (NumberFormatException e) {
                return def;
            }
        }

        static void setCyc(String key, int v) {
            P.setProperty(key, String.valueOf(v));
            save();
        }

        // ESP strength multiplier on every line width
        static float mult() {
            return power == 0 ? 0.8f : power == 1 ? 1.0f : 1.3f;
        }

        // line thickness for one module (prefix like "player"), set by its slider and scaled by ESP strength
        static float widthOf(String prefix) {
            int def = prefix.equals("tracer") || prefix.equals("item") ? 3 : 4;
            return Math.max(1, cyc(prefix + "LW", def)) * mult();
        }

        // fill opacity for one module from its slider (percent). 0 = outline only, so skins and blocks stay visible
        static int fillOf(String prefix, int defPct) {
            int pct = cyc(prefix + "Fill", defPct);
            return pct <= 0 ? 0 : Math.min(255, pct * 255 / 100);
        }

        static double rangeOf(String prefix, int def) {
            return Math.max(8, cyc(prefix + "Range", def));
        }

        static int colorOf(String prefix, int def) {
            int i = Math.floorMod(cyc(prefix + "Color", 0), Picked.PALETTE.length + 1);
            return i == 0 ? def : Picked.PALETTE[i - 1];
        }

        static float nameScale() {
            float[] sizes = {0.4f, 0.55f, 0.8f, 1.1f};
            return sizes[Math.floorMod(cyc("nameSize", 1), sizes.length)];
        }

        // outline thickness for block, hole and chunk boxes
        static float lineW() {
            return Math.max(1, cyc("boxLW", 5)) * mult();
        }

        static int fillA() {
            int pct = cyc("boxFill", 0);
            return pct <= 0 ? 0 : Math.min(255, pct * 255 / 100);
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

        static void setMany(String[] keys, boolean value) {
            for (String k : keys) P.setProperty(k, String.valueOf(value));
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
            for (String k : new String[]{"susChunk", "chunkBoxes", "chunkLabels", "waypoints", "radar", "names", "hud", "blockTracers", "geodeTracers", "waypointTracers", "espScreen", "blockBoxes", "tracerScreen", "tracerMark", "tracerLabels", "glow", "nameDist", "nameHp"}) {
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
                susRange = Integer.parseInt(P.getProperty("susRange", "12"));
                power = Math.floorMod(Integer.parseInt(P.getProperty("power", "2")), POWER.length);
            } catch (IOException | NumberFormatException e) {
                LOG.warn("[Nova] could not load settings", e);
            }
            // freecam never starts switched on
            P.setProperty("freecam", "false");
            apply();
        }

        static void save() {
            P.setProperty("theme", String.valueOf(theme));
            P.setProperty("range", String.valueOf(range));
            P.setProperty("sens2", String.valueOf(sens));
            P.setProperty("holeRange", String.valueOf(holeRange));
            P.setProperty("tracerCount", String.valueOf(tracerCount));
            P.setProperty("susRange", String.valueOf(susRange));
            P.setProperty("power", String.valueOf(power));
            try (var out = Files.newOutputStream(file())) {
                P.store(out, "Nova");
            } catch (IOException e) {
                LOG.warn("[Nova] could not save settings", e);
            }
        }
    }
}
