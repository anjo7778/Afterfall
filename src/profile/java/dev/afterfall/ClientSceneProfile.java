package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Development-only client command. The sample stays in local chat and latest.log. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ClientSceneProfile {
    private static volatile int integratedTick;
    private static ClientSceneProfile current;
    private static boolean finished;

    private final FrameWindow frames = new FrameWindow();
    private final ClientLevel world;
    private final long duration;
    private long start;
    private long previous;
    private long nextHeap;
    private long peakHeap;
    private int initialTick;

    private ClientSceneProfile(ClientLevel world, int seconds) {
        this.world = world;
        this.duration = seconds * 1_000_000_000L;
    }

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("afterfallprofile")
                .executes(context -> begin(60) ? 1 : 0)
                .then(Commands.literal("cancel").executes(context -> {
                    if (current == null) return 0;
                    cancel();
                    return 1;
                })));
    }

    static boolean begin(int seconds) {
        var client = Minecraft.getInstance();
        if (client.level == null || client.player == null) return false;
        if (current != null) {
            report("A sample is already running. Use /afterfallprofile cancel to stop it.");
            return false;
        }
        current = new ClientSceneProfile(client.level, seconds);
        finished = false;
        report("Recording for " + seconds + " seconds. Pausing or changing worlds cancels the sample.");
        return true;
    }

    static boolean finished() {
        return finished;
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        if (!event.getServer().isDedicatedServer()) integratedTick = event.getServer().getTickCount();
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (current != null) current.record(Minecraft.getInstance(), System.nanoTime());
    }

    private void record(Minecraft client, long now) {
        if (client.level != world || client.player == null || client.isPaused()) {
            cancel();
            return;
        }
        if (start == 0) {
            start = previous = nextHeap = now;
            initialTick = integratedTick;
        } else {
            if (now <= previous) return;
            frames.add(now - previous);
            previous = now;
        }
        if (now >= nextHeap) {
            var runtime = Runtime.getRuntime();
            peakHeap = Math.max(peakHeap, runtime.totalMemory() - runtime.freeMemory());
            nextHeap = now + 250_000_000L;
        }
        if (now - start < duration) return;
        int ticks = integratedTick - initialTick;
        current = null;
        var s = frames.summarize();
        String rate = client.hasSingleplayerServer() && ticks > 0
                ? String.format(Locale.ROOT, "%.2f", ticks / s.seconds()) : "unavailable";
        report(String.format(Locale.ROOT,
                "seconds=%.2f frames=%d avgFPS=%.1f p95ms=%.2f p99ms=%.2f worstMs=%.2f " +
                "over25ms=%d below30FPS=%d over50ms=%d integratedTPS=%s peakSampledHeapMiB=%d " +
                "window=%dx%d distance=%d vsync=%s localOutbreak=%s localInfection=%s",
                s.seconds(), s.frames(), s.fps(), s.p95Ms(), s.p99Ms(), s.worstMs(), s.over25Ms(),
                s.below30Fps(), s.over50Ms(), rate, peakHeap / 1048576,
                client.getWindow().getWidth(), client.getWindow().getHeight(),
                client.options.renderDistance().get(), client.options.enableVsync().get(),
                AfterfallConfig.ALPHA1_OUTBREAK.get(), Infection.enabled()));
        finished = true;
    }

    private static void cancel() {
        current = null;
        report("Canceled. No partial sample recorded.");
    }

    private static void report(String message) {
        LogUtils.getLogger().info("AF_PROFILE {}", message);
        var player = Minecraft.getInstance().player;
        if (player != null) player.sendSystemMessage(Component.literal("[Afterfall] " + message));
    }
}
