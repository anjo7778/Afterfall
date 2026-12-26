package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Test-only ticket for either of two surveyed sites. Never synchronously request terrain. */
@EventBusSubscriber(modid = "afterfall", value = Dist.DEDICATED_SERVER)
public final class CalvaleSample {
    private static final boolean CITY = Boolean.getBoolean("afterfall.calvaleTrial");
    private static final boolean BASE = Boolean.getBoolean("afterfall.militaryTrial");
    private static final ChunkPos CENTER = BASE ? new ChunkPos(114, 430) : new ChunkPos(201, -122);
    private static final String SITE = BASE ? "MILITARY" : "CALVALE";
    private static final TicketType<ChunkPos> SAMPLE =
            TicketType.create("afterfall_calvale_trial", Comparator.comparingLong(ChunkPos::toLong));
    private static long start;
    private static int ticks;
    private static boolean finished;

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (finished || (!CITY && !BASE)) return;
        var server = event.getServer();
        var level = server.overworld();
        if (CITY == BASE || level.getSeed() != (BASE ? 7211L : 3770L) || !"127.0.0.1".equals(server.getLocalIp())
                || !ModList.get().isLoaded("zct_cities")) {
            finished = true;
            LogUtils.getLogger().error("{} refused unexpected trial environment", SITE);
            return;
        }
        var chunks = level.getChunkSource();
        if (++ticks == 1) {
            start = System.nanoTime();
            chunks.addRegionTicket(SAMPLE, CENTER, 2, CENTER);
            LogUtils.getLogger().info("{} requested 5x5", SITE);
            return;
        }
        if (ticks % 10 != 0) return;
        int ready = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (chunks.getChunkNow(CENTER.x + dx, CENTER.z + dz) != null) ready++;
            }
        }
        long elapsed = (System.nanoTime() - start) / 1_000_000L;
        if (ready == 25 || elapsed >= 180_000) {
            finished = true;
            chunks.removeRegionTicket(SAMPLE, CENTER, 2, CENTER);
            LogUtils.getLogger().info("{} {} chunks={} ticks={} ms={}", SITE,
                    ready == 25 ? "READY" : "TIMEOUT", ready, ticks, elapsed);
        }
    }
}
