package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Only compiled for the disposable GameTestServer. Some random placements
 * leave edge fixtures waiting to start while the rest of the batch finishes.
 * Hold a one-chunk margin around the test runner's own tickets for each batch.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class TestBatchChunks {
    private static final Set<ChunkPos> added = new HashSet<>();
    private static int started = -1;

    private TestBatchChunks() {}

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (!(event.getServer() instanceof GameTestServer server)) return;
        int tick = server.getTickCount();
        if (started == -1) started = tick;
        // Bound the whole batch, including the initial wait for tickets.
        if (tick - started > 4000) {
            throw new IllegalStateException("AF_TEST_CHUNKS still incomplete after 4000 ticks, margin=" + added.size());
        }
        var level = server.overworld();
        // GameTestRunner clears all forced chunks at the end of every 50-test batch.
        // Never expand our own padding while the current batch still owns its tickets.
        var forced = level.getForcedChunks();
        if (!added.isEmpty() && added.stream().allMatch(chunk -> forced.contains(chunk.toLong()))) return;
        added.clear();
        var centers = forced.toLongArray();
        if (centers.length == 0) return;
        if (centers.length > 100) throw new IllegalStateException("Unexpected test region size");
        Set<ChunkPos> margin = new HashSet<>();
        for (long packed : centers) {
            ChunkPos center = new ChunkPos(packed);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    margin.add(new ChunkPos(center.x + dx, center.z + dz));
                }
            }
        }
        for (ChunkPos chunk : margin) {
            if (level.setChunkForced(chunk.x, chunk.z, true)) added.add(chunk);
        }
        LogUtils.getLogger().info("AF_TEST_CHUNKS centerCount={} marginAdded={} tick={}",
                centers.length, added.size(), tick);
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) {
        if (!(event.getServer() instanceof GameTestServer server)) return;
        for (var chunk : added) server.overworld().setChunkForced(chunk.x, chunk.z, false);
        added.clear();
        started = -1;
    }
}
