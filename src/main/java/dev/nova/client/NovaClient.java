package dev.nova.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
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

/**
 * Nova Client entrypoint plus the Sus Chunk scanner.
 * The scanner reads only chunk data the server already sends to the client.
 */
public class NovaClient implements ClientModInitializer {

    public static final Logger LOG = LoggerFactory.getLogger("Nova");

    @Override
    public void onInitializeClient() {
        NovaMenu.init();
        SusChunkModule.init();
        LOG.info("[Nova] loaded");
    }

    // ------------------------------------------------------------------
    // Scoring (no Minecraft types, easy to tune)
    // ------------------------------------------------------------------
    public static final class SusScore {
        public int storage;   // chests, barrels, shulker boxes
        public int furnaces;
        public int hoppers;
        public int beds;

        /** Square-root diminishing returns so one huge farm does not swamp everything. */
        public double score() {
            double s = 3.0 * Math.sqrt(storage)
                    + 2.0 * Math.sqrt(furnaces)
                    + 2.0 * Math.sqrt(beds)
                    + 1.0 * Math.sqrt(hoppers);
            int kinds = (storage > 0 ? 1 : 0) + (furnaces > 0 ? 1 : 0)
                    + (beds > 0 ? 1 : 0) + (hoppers > 0 ? 1 : 0);
            if (kinds >= 3) s += 4.0; // variety bonus: storage + beds + furnaces together is telling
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
                if (NovaMenu.Settings.susChunk) {
                    QUEUE.add(chunk);
                }
            });

            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (client.player == null) {
                    QUEUE.clear();
                    return;
                }
                if (!NovaMenu.Settings.susChunk) {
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

        private static long key(int x, int z) {
            return ((long) x << 32) | (z & 0xffffffffL);
        }

        private static void scan(LevelChunk chunk) {
            SusScore sc = new SusScore();

            // Block entities are cheap and reliable for storage, furnaces and hoppers.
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

            // Beds are plain blocks now, so look for them by tag.
            // Only walk sections that might contain one; this skips most terrain.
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
            sc.beds = bedBlocks / 2; // a bed is two blocks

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

        /** Highest scoring chunks first, for the menu list later. */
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
}
