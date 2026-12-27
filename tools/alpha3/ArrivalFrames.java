package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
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
    // Keep the original 60 intervals plus every later hitch. At most 900 intervals
    // longer than 50 ms fit in 45 seconds, plus the three boundary frames.
    private static final int INITIAL = 60;
    private static final long[][] trace = new long[1024][20];
    private static final boolean SKY = Boolean.getBoolean("afterfall.skyControl");
    private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static long cutout, entities, blockEntities, translucent, particles;
    private static long tickStart, tickTime, lastCpu;
    private static int index, angles;
    private static float pitch, yaw, sourcePitch, sourceYaw;

    private static long cpuTime() {
        return CPU.isCurrentThreadCpuTimeSupported() && CPU.isThreadCpuTimeEnabled()
                ? CPU.getCurrentThreadCpuTime() : -1;
    }

    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles event) {
        if (!ENABLED || first == 0 || window == 3) return;
        // The saved rotation may arrive one tick after the player object.
        sourcePitch = event.getPitch();
        sourceYaw = event.getYaw();
        event.setPitch(SKY ? -90.0F : 29.0F);
        event.setYaw(0.0F);
        angles++;
    }

    @SubscribeEvent
    public static void tickStart(ClientTickEvent.Pre event) {
        if (!holding()) return;
        blockInput();
        tickStart = System.nanoTime();
    }

    // Desktop input can reach this window during a visit. Block it before each tick
    // reads the keys. Never reposition the player, so any other movement stays visible.
    private static final Vec3 HOLD = new Vec3(1835.5, 77.0, 6912.5);
    private static boolean settled;
    private static int inputs, movedTicks;
    private static long firstMoveMs = -1;
    private static double drift, turn;

    private static boolean holding() {
        return ENABLED && first != 0 && window < 3;
    }

    private static void blockInput() {
        var client = Minecraft.getInstance();
        if (client.mouseHandler.isMouseGrabbed()) client.mouseHandler.releaseMouse();
        for (var key : client.options.keyMappings) {
            if (key.isDown()) {
                inputs++;
                break;
            }
        }
        KeyMapping.releaseAll();
    }

    @SubscribeEvent
    public static void mouse(InputEvent.MouseButton.Pre event) {
        if (!holding()) return;
        inputs++;
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void scroll(InputEvent.MouseScrollingEvent event) {
        if (!holding()) return;
        inputs++;
        event.setCanceled(true);
    }

    private static void observePlayer() {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        double distance = player.position().distanceTo(HOLD);
        double angle = Math.max(Math.abs(Mth.wrapDegrees(player.getYRot())), Math.abs(player.getXRot() - 29.0F));
        boolean moved = distance > 1e-6 || angle > 0.01;
        if (!settled) {
            settled = !moved;
            return;
        }
        drift = Math.max(drift, distance);
        turn = Math.max(turn, angle);
        if (moved && movedTicks++ == 0) firstMoveMs = (System.nanoTime() - first) / 1_000_000;
    }

    @SubscribeEvent
    public static void tickEnd(ClientTickEvent.Post event) {
        if (tickStart != 0) {
            tickTime += System.nanoTime() - tickStart;
            tickStart = 0;
            observePlayer();
        }
    }

    private static long renderStart, sky, solid, levelEnd;
    private static int captured, loaded, lastLoaded;

    @SubscribeEvent
    public static void before(RenderFrameEvent.Pre event) {
        if (!ENABLED || window == 3) return;
        renderStart = System.nanoTime();
        sky = solid = levelEnd = 0;
        cutout = entities = blockEntities = translucent = particles = 0;
        pitch = yaw = sourcePitch = sourceYaw = Float.NaN;
    }

    @SubscribeEvent
    public static void stage(RenderLevelStageEvent event) {
        if (!ENABLED || window == 3) return;
        // Read the camera used for rendering instead of trusting the requested override.
        pitch = event.getCamera().getXRot();
        yaw = event.getCamera().getYRot();
        var stage = event.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) sky = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS) solid = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) cutout = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES) entities = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) blockEntities = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) translucent = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) particles = System.nanoTime();
        if (stage == RenderLevelStageEvent.Stage.AFTER_LEVEL) levelEnd = System.nanoTime();
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (ENABLED && window < 3 && event.getLevel().isClientSide()
                && Minecraft.getInstance().isSameThread()) loaded++;
    }

    private static long degrees(float angle) {
        return Float.isNaN(angle) ? -999 : Math.round(Mth.wrapDegrees(angle));
    }

    private static long micros(long stamp) {
        return stamp < previous ? -1 : (stamp - previous) / 1000;
    }

    private static void capture(long now) {
        int loads = loaded - lastLoaded;
        lastLoaded = loaded;
        long cpu = cpuTime();
        long cpuUs = lastCpu < 0 || cpu < lastCpu ? -1 : (cpu - lastCpu) / 1000;
        lastCpu = cpu;
        long tickUs = tickTime / 1000;
        tickTime = 0;
        if (++index > INITIAL && now - previous <= 50_000_000L) return;
        long[] row = trace[captured++];
        row[0] = (previous - first) / 1000;
        row[1] = micros(now);
        row[2] = micros(renderStart);
        row[3] = micros(sky);
        row[4] = micros(solid);
        row[5] = micros(levelEnd);
        row[6] = loads;
        row[7] = index;
        row[8] = micros(cutout);
        row[9] = micros(entities);
        row[10] = micros(blockEntities);
        row[11] = micros(translucent);
        row[12] = micros(particles);
        row[13] = tickUs;
        row[14] = cpuUs;
        row[15] = degrees(pitch);
        row[16] = angles;
        row[17] = degrees(yaw);
        row[18] = degrees(sourcePitch);
        row[19] = degrees(sourceYaw);
    }

    private static void dump() {
        LogUtils.getLogger().info("ARRIVAL hold settled={} inputs={} movedTicks={} firstMoveMs={} driftMm={} turnDeg={}",
                settled ? 1 : 0, inputs, movedTicks, firstMoveMs, Math.round(drift * 1000), Math.round(turn));
        for (int i = 0; i < captured; ++i) {
            long[] r = trace[i];
            LogUtils.getLogger().info("DETAIL frame={} startUs={} gapUs={} loads={} cpuUs={} tickUs={} pitch={} angles={} yaw={} sourcePitch={} sourceYaw={} "
                            + "pre={} sky={} solid={} cutout={} entities={} blockEntities={} translucent={} particles={} end={}",
                    r[7], r[0], r[1], r[6], r[14], r[13], r[15], r[16], r[17], r[18], r[19],
                    r[2], r[3], r[4], r[8], r[9], r[10], r[11], r[12], r[5]);
            if (i >= INITIAL) continue;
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
            lastCpu = cpuTime();
            LogUtils.getLogger().info("ARRIVAL start skyControl={}", SKY);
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
