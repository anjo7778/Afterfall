package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** One-shot benchmark for the seed 7211 spectator fixture only. */
@EventBusSubscriber(modid = "afterfall", value = Dist.CLIENT)
public final class ArrivalFrames {
    private static final BlockPos DEPOT = new BlockPos(1836, 70, 6923);
    private static final boolean ENABLED = Boolean.getBoolean("afterfall.arrivalFrames");
    private static FrameWindow frames = new FrameWindow();
    private static long first, start, previous;
    private static int window;
    private static boolean ready;

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (!ENABLED || window == 3) return;
        var client = Minecraft.getInstance();
        var server = client.getCurrentServer();
        if (client.level == null || client.player == null || server == null
                || !server.ip.matches("127[.]0[.]0[.]1:[0-9]+")) return;
        long now = System.nanoTime();
        if (first == 0) {
            first = start = previous = now;
            LogUtils.getLogger().info("ARRIVAL start");
            return;
        }
        if (now <= previous) return;
        frames.add(now - previous);
        previous = now;
        if (!ready && client.level.hasChunkAt(DEPOT)) {
            var state = client.level.getBlockState(DEPOT);
            if (!state.is(Blocks.VOID_AIR)) {
                ready = true;
                LogUtils.getLogger().info("ARRIVAL block={} ms={}", state, (now - first) / 1_000_000);
            }
        }
        if (now - start < 15_000_000_000L) return;
        LogUtils.getLogger().info("ARRIVAL window={} spectator={} pos={} ready={} {}",
                ++window, client.player.isSpectator(), client.player.position(), ready, frames.summarize());
        if (window == 3) client.stop();
        frames = new FrameWindow();
        start = now;
    }
}
