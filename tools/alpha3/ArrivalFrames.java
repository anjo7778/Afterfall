package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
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
    // Capture the first intervals without doing any file I/O on those frames.
    private static final long[][] trace = new long[60][7];
    private static long renderStart, sky, solid, levelEnd;
    private static int captured, loaded, lastLoaded;

    @SubscribeEvent
    public static void before(RenderFrameEvent.Pre event) {
        if (!ENABLED || captured == trace.length) return;
        renderStart = System.nanoTime();
        sky = solid = levelEnd = 0;
    }

    @SubscribeEvent
    public static void stage(RenderLevelStageEvent event) {
        if (!ENABLED || captured == trace.length) return;
        var stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) sky = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) solid = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_LEVEL) levelEnd = System.nanoTime();
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (ENABLED && captured < trace.length && event.getLevel().isClientSide()
                && Minecraft.getInstance().isSameThread()) loaded++;
    }

    private static long micros(long stamp) {
        return stamp < previous ? -1 : (stamp - previous) / 1000;
    }

    private static void capture(long now) {
        if (captured == trace.length) return;
        long[] row = trace[captured++];
        row[0] = (previous - first) / 1000;
        row[1] = micros(now);
        row[2] = micros(renderStart);
        row[3] = micros(sky);
        row[4] = micros(solid);
        row[5] = micros(levelEnd);
        row[6] = loaded - lastLoaded;
        lastLoaded = loaded;
    }

    private static void dump() {
        for (int i = 0; i < captured; ++i) {
            long[] r = trace[i];
            LogUtils.getLogger().info("ARRIVAL trace={} startUs={} gapUs={} preUs={} skyUs={} solidUs={} endUs={} loads={}",
                    i + 1, r[0], r[1], r[2], r[3], r[4], r[5], r[6]);
        }
    }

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
            lastLoaded = loaded;
            LogUtils.getLogger().info("ARRIVAL start");
            return;
        }
        if (now <= previous) return;
        capture(now);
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
        if (window == 3) {
            dump();
            client.stop();
        }
        frames = new FrameWindow();
        start = now;
    }
}
