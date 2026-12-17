package dev.nova.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Nova Client: single-file build for Minecraft 26.3 (unobfuscated, Mojang names).
 * Contains the entrypoint, the sus chunk scorer and the sus chunk module.
 */
public class NovaClient implements ClientModInitializer {
    public static final String NAME = "Nova Client";
    public static final String VERSION = "0.1.0";
    public static final Logger LOGGER = LoggerFactory.getLogger("Nova");

    @Override
    public void onInitializeClient() {
        SusChunkModule.init();
    }

    // =====================================================================
    //  Scoring core (no Minecraft types)
    // =====================================================================

    /**
     * Natural terrain produces a predictable amount of "artificial" blocks. Player
     * activity pushes certain signals far above that baseline. Each signal has
     * diminishing returns (sqrt) so one giant farm can't drown out everything else.
     */
    public static final class SusScore {

        /** Raw counts gathered from one chunk. */
        public static final class Signals {
            public int storage;          // chests, barrels, shulkers, ender chests, hoppers
            public int workstations;     // furnaces, dispensers, droppers
            public int beds;
            public int undergroundLight; // torches, lanterns, lamps below the light cutoff
            public int unnatural;        // planks, wool, bricks, glass, etc.
            public int rails;
            public int redstone;         // repeaters, comparators, observers, pistons
        }

        public enum Level {
            CLEAN, MILD, SUSPICIOUS, LIKELY_BASE;

            public static Level of(double score) {
                if (score >= 60) return LIKELY_BASE;
                if (score >= 30) return SUSPICIOUS;
                if (score >= 12) return MILD;
                return CLEAN;
            }
        }

        // Tunable weights. Higher = stronger indicator of a player.
        public static double W_STORAGE = 6.0;
        public static double W_WORKSTATION = 3.0;
        public static double W_BED = 4.0;
        public static double W_LIGHT = 2.5;
        public static double W_UNNATURAL = 0.6;
        public static double W_RAIL = 0.5;
        public static double W_REDSTONE = 2.0;

        /** Bonus when several independent signal types show up together. */
        public static double VARIETY_BONUS = 6.0;

        private SusScore() {}

        public static double score(Signals s) {
            double total = 0;
            int kinds = 0;

            total += term(s.storage, W_STORAGE);
            total += term(s.workstations, W_WORKSTATION);
            total += term(s.beds, W_BED);
            total += term(s.undergroundLight, W_LIGHT);
            total += term(s.unnatural, W_UNNATURAL);
            total += term(s.rails, W_RAIL);
            total += term(s.redstone, W_REDSTONE);

            if (s.storage > 0) kinds++;
            if (s.workstations > 0) kinds++;
            if (s.beds > 0) kinds++;
            if (s.undergroundLight > 2) kinds++;
            if (s.unnatural > 8) kinds++;
            if (s.redstone > 0) kinds++;

            // Storage + beds + furnaces together is much more telling than any one alone.
            if (kinds >= 3) total += (kinds - 2) * VARIETY_BONUS;

            return total;
        }

        private static double term(int count, double weight) {
            return count <= 0 ? 0 : Math.sqrt(count) * weight;
        }
    }

    // =====================================================================
    //  Sus chunk module
    // =====================================================================

    /**
     * Reads only chunk data the server has already sent to the client. Chunks are
     * queued on load and scanned on the client thread with a small per-tick budget,
     * so there is no frame hitch and no cross-thread access to world data.
     */
    public static final class SusChunkModule {

        public record Result(int chunkX, int chunkZ, double score, SusScore.Level level,
                             SusScore.Signals signals, BlockPos center) {}

        // ---- settings (hook these up to your ClickGUI later) ----
        public static boolean enabled = true;
        public static int chunksPerTick = 2;
        public static int undergroundLightCutoffY = 50; // lights below this Y count as suspicious
        public static double notifyThreshold = 30.0;
        public static boolean chatNotify = true;

        private static final Map<Long, Result> RESULTS = new ConcurrentHashMap<>();
        private static final LinkedHashMap<Long, LevelChunk> PENDING = new LinkedHashMap<>();

        private SusChunkModule() {}

        public static void init() {
            ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
                if (!enabled) return;
                PENDING.put(key(chunk), chunk);
            });

            ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> PENDING.remove(key(chunk)));

            ClientTickEvents.END_CLIENT_TICK.register(mc -> {
                if (!enabled || mc.level == null) return;
                Iterator<Map.Entry<Long, LevelChunk>> it = PENDING.entrySet().iterator();
                for (int i = 0; i < chunksPerTick && it.hasNext(); i++) {
                    LevelChunk chunk = it.next().getValue();
                    it.remove();
                    scan(mc, chunk);
                }
            });
        }

        // ------------------------------------------------------------ keys

        private static long key(int cx, int cz) {
            return ((long) cx & 0xFFFFFFFFL) | (((long) cz & 0xFFFFFFFFL) << 32);
        }

        private static long key(LevelChunk chunk) {
            ChunkPos p = chunk.getPos();
            return key(p.getMinBlockX() >> 4, p.getMinBlockZ() >> 4);
        }

        // ------------------------------------------------------------ scanning

        private static void scan(Minecraft mc, LevelChunk chunk) {
            SusScore.Signals s = new SusScore.Signals();

            // 1) Block entities: cheap and very reliable for storage/workstations/beds.
            for (BlockEntity be : chunk.getBlockEntities().values()) {
                if (be instanceof ChestBlockEntity || be instanceof BarrelBlockEntity
                        || be instanceof ShulkerBoxBlockEntity || be instanceof EnderChestBlockEntity
                        || be instanceof HopperBlockEntity) {
                    s.storage++;
                } else if (be instanceof AbstractFurnaceBlockEntity || be instanceof DispenserBlockEntity) {
                    s.workstations++;
                }
            }

            // 2) Block states: only walk sections that contain something we care about.
            LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                LevelChunkSection section = sections[i];
                if (section == null || section.hasOnlyAir()) continue;
                if (!section.maybeHas(SusChunkModule::interesting)) continue;

                int baseY = chunk.getMinY() + i * 16;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState st = section.getBlockState(x, y, z);
                            if (st.isAir()) continue;
                            classify(st, baseY + y, s);
                        }
                    }
                }
            }

            s.beds = (s.beds + 1) / 2; // each bed is two blocks

            double score = SusScore.score(s);
            ChunkPos cp = chunk.getPos();
            int cx = cp.getMinBlockX() >> 4;
            int cz = cp.getMinBlockZ() >> 4;
            SusScore.Level level = SusScore.Level.of(score);
            BlockPos center = new BlockPos(cp.getMinBlockX() + 8, 64, cp.getMinBlockZ() + 8);

            Result prev = RESULTS.put(key(cx, cz), new Result(cx, cz, score, level, s, center));

            boolean crossed = score >= notifyThreshold && (prev == null || prev.score() < notifyThreshold);
            if (chatNotify && crossed) {
                LOGGER.info(String.format(
                        "[Nova] %s chunk (%d, %d) score %.0f  storage:%d beds:%d lights:%d",
                        level, cx, cz, score, s.storage, s.beds, s.undergroundLight));
            }
        }

        /** Fast prefilter used by maybeHas so empty/natural sections are skipped. */
        private static boolean interesting(BlockState st) {
            Block b = st.getBlock();
            return st.is(BlockTags.PLANKS) || st.is(BlockTags.WOOL) || st.is(BlockTags.RAILS)
                    || st.is(BlockTags.IMPERMEABLE) || st.is(BlockTags.BEDS)
                    || b == Blocks.BRICKS || b == Blocks.STONE_BRICKS
                    || b == Blocks.TORCH || b == Blocks.WALL_TORCH || b == Blocks.LANTERN
                    || b == Blocks.GLOWSTONE || b == Blocks.SEA_LANTERN || b == Blocks.REDSTONE_LAMP
                    || b == Blocks.REPEATER || b == Blocks.COMPARATOR || b == Blocks.OBSERVER
                    || b == Blocks.PISTON || b == Blocks.STICKY_PISTON;
        }

        private static void classify(BlockState st, int y, SusScore.Signals s) {
            Block b = st.getBlock();

            if (st.is(BlockTags.BEDS)) { s.beds++; return; } // counts both halves

            if (b == Blocks.TORCH || b == Blocks.WALL_TORCH || b == Blocks.LANTERN
                    || b == Blocks.GLOWSTONE || b == Blocks.SEA_LANTERN || b == Blocks.REDSTONE_LAMP) {
                if (y < undergroundLightCutoffY) s.undergroundLight++;
                return;
            }
            if (st.is(BlockTags.RAILS)) { s.rails++; return; }
            if (b == Blocks.REPEATER || b == Blocks.COMPARATOR || b == Blocks.OBSERVER
                    || b == Blocks.PISTON || b == Blocks.STICKY_PISTON) { s.redstone++; return; }
            if (st.is(BlockTags.PLANKS) || st.is(BlockTags.WOOL) || st.is(BlockTags.IMPERMEABLE)
                    || b == Blocks.BRICKS || b == Blocks.STONE_BRICKS) {
                s.unnatural++;
            }
        }

        // ------------------------------------------------------------ queries

        /** Top N chunks by score, for your GUI list / minimap overlay. */
        public static List<Result> top(int n, SusScore.Level minLevel) {
            return RESULTS.values().stream()
                    .filter(r -> r.level().ordinal() >= minLevel.ordinal())
                    .sorted(Comparator.comparingDouble(Result::score).reversed())
                    .limit(n)
                    .toList();
        }

        public static Collection<Result> all() { return RESULTS.values(); }

        public static void clear() { RESULTS.clear(); PENDING.clear(); }

        // ------------------------------------------------------------ persistence

        private static Path file(String worldKey) {
            return FabricLoader.getInstance().getConfigDir().resolve("nova_suschunk_" + worldKey + ".csv");
        }

        /** worldKey: use the server address or world folder name, sanitized. */
        public static void save(String worldKey) {
            List<String> lines = new ArrayList<>();
            for (Result r : RESULTS.values()) {
                SusScore.Signals s = r.signals();
                lines.add(String.join(",", String.valueOf(r.chunkX()), String.valueOf(r.chunkZ()),
                        String.valueOf(s.storage), String.valueOf(s.workstations), String.valueOf(s.beds),
                        String.valueOf(s.undergroundLight), String.valueOf(s.unnatural),
                        String.valueOf(s.rails), String.valueOf(s.redstone)));
            }
            try { Files.write(file(worldKey), lines); } catch (IOException ignored) {}
        }

        public static void load(String worldKey) {
            Path p = file(worldKey);
            if (!Files.exists(p)) return;
            try {
                for (String line : Files.readAllLines(p)) {
                    String[] f = line.split(",");
                    if (f.length < 9) continue;
                    SusScore.Signals s = new SusScore.Signals();
                    int cx = Integer.parseInt(f[0]), cz = Integer.parseInt(f[1]);
                    s.storage = Integer.parseInt(f[2]);
                    s.workstations = Integer.parseInt(f[3]);
                    s.beds = Integer.parseInt(f[4]);
                    s.undergroundLight = Integer.parseInt(f[5]);
                    s.unnatural = Integer.parseInt(f[6]);
                    s.rails = Integer.parseInt(f[7]);
                    s.redstone = Integer.parseInt(f[8]);
                    double score = SusScore.score(s);
                    RESULTS.put(key(cx, cz), new Result(cx, cz, score,
                            SusScore.Level.of(score), s, new BlockPos(cx * 16 + 8, 64, cz * 16 + 8)));
                }
            } catch (IOException | NumberFormatException ignored) {}
        }
    }
}
