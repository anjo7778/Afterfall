package dev.afcity;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;

/** Disposable, read-only surface observations in already loaded chunks. No template or asset access. */
final class StreetSurvey {
    private static final String CODES = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int SIDE = 112;

    static void record(ServerLevel level, ChunkPos anchor, int floorY) {
        int x0 = anchor.getMinBlockX() - 48, z0 = anchor.getMinBlockZ() - 48;
        String[][] surface = new String[SIDE][SIDE];
        Map<String, Integer> counts = new HashMap<>();
        Map<Integer, Integer> heights = new java.util.TreeMap<>();
        int sampled = 0;
        for (int z = 0; z < SIDE; z++) for (int x = 0; x < SIDE; x++) {
            int bx = x0 + x, bz = z0 + z;
            if (!level.getChunkSource().hasChunk(bx >> 4, bz >> 4)) throw new IllegalStateException("Missing survey cell");
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz) - 1;
            if (Math.abs(y - floorY) > 2) continue;
            var at = new BlockPos(bx, y, bz);
            var state = level.getBlockState(at);
            if (!state.isCollisionShapeFullBlock(level, at) || !level.getBlockState(at.above()).isAir()
                    || !level.getBlockState(at.above(2)).isAir() || !level.canSeeSky(at.above())) continue;
            String key = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            counts.merge(key, 1, Integer::sum);
            heights.merge(y, 1, Integer::sum);
            sampled++;
            if (y == floorY) surface[z][x] = key;
        }
        var ranked = counts.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).limit(CODES.length()).toList();
        var codes = new HashMap<String, Character>();
        for (int i = 0; i < ranked.size(); i++) {
            var e = ranked.get(i);
            codes.put(e.getKey(), CODES.charAt(i));
            LogUtils.getLogger().info("AF_ROAD KEY {} {} {}", CODES.charAt(i), e.getKey(), e.getValue());
        }
        // Report only cross sections at two-block intervals, leaving buildings and interiors out.
        for (int z = 0; z < SIDE; z += 2) {
            var line = new StringBuilder();
            for (int x = 0; x < SIDE; x++) line.append(codes.getOrDefault(surface[z][x], '.').charValue());
            LogUtils.getLogger().info("AF_ROAD SECTION z={} {}", z0 + z, line);
        }
        LogUtils.getLogger().info("AF_ROAD SURVEY x0={} z0={} y={} sampled={} levels={}", x0, z0, floorY, sampled, heights);
    }
}
