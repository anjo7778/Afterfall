package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Arrays;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.ChunkWatchEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Test-only observation of actual chunk sends on the one-player loopback fixture. */
@EventBusSubscriber(modid = "afterfall", value = Dist.DEDICATED_SERVER)
public final class ArrivalTraffic {
    private static final int[] sent = new int[100];
    private static int ticks = -1;
    private static long previous, peak;

    @SubscribeEvent
    public static void start(PlayerEvent.PlayerLoggedInEvent event) {
        if (ticks != -1 || !Boolean.getBoolean("afterfall.arrivalFrames")) return;
        var server = event.getEntity().getServer();
        if (server == null || server.overworld().getSeed() != 7211
                || !"127.0.0.1".equals(server.getLocalIp()) || server.getMaxPlayers() != 1) return;
        ticks = 0;
        previous = System.nanoTime();
    }

    @SubscribeEvent
    public static void sent(ChunkWatchEvent.Sent event) {
        if (ticks >= 0 && ticks < sent.length) sent[ticks]++;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (ticks < 0 || ticks == sent.length) return;
        long now = System.nanoTime();
        peak = Math.max(peak, now - previous);
        previous = now;
        if (++ticks == sent.length) {
            LogUtils.getLogger().info("ARRIVAL traffic peakGapUs={} sent={}", peak / 1000, Arrays.toString(sent));
        }
    }
}
