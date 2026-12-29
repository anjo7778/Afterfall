package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.Vec3;

/** Compare the old post-tick shove, a horizontal-only shove, and normal entity travel on the same flat lane. */
final class FootProof {
    private enum Mode { OLD, HORIZONTAL, TRAVEL }
    private static final NativeHearing.Cue[] GAITS = {
        NativeHearing.Cue.SNEAK, NativeHearing.Cue.WALK, NativeHearing.Cue.SPRINT
    };
    private static final class Trace {
        int samples, grounded, eligible, continuous, recognized, reports;
        double traveled, accrued;
    }
    private static final Trace[] lanes = new Trace[3];
    private static Responder walker;
    private static Mode mode;
    private static int step;
    private static Vec3 before;
    private static Vec3 heard;
    private static double drift;

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_NATIVE ERROR foot " + mode + " " + reason);
    }

    // The sampler calls this once before the grounded check and once after accumulation on valid samples.
    static void sample(LivingEntity actor, boolean accumulated, boolean consecutive, double distance) {
        if (actor != walker || step == 0) return;
        int gait = (step - 1) / 12;
        var trace = lanes[gait];
        if (accumulated) {
            if (consecutive) trace.continuous++;
            trace.accrued = Math.max(trace.accrued, distance);
        } else {
            trace.samples++;
            if (actor.onGround()) trace.grounded++;
            if (NativeHearing.source(actor) && !actor.isInWater() && !actor.isPassenger()) trace.eligible++;
            if (NativeHearing.gait(actor) == GAITS[gait]) trace.recognized++;
            trace.traveled += actor.position().subtract(before).horizontalDistance();
        }
    }

    static void reported(NativeHearing.Cue cue, Vec3 at) {
        if (step == 0) return;
        if (cue == GAITS[(step - 1) / 12] && walker.position().distanceToSqr(at) < 0.000001) {
            lanes[(step - 1) / 12].reports++;
        }
    }

    // Keep vanilla vertical motion and let the entity tick perform collision resolution.
    static void travel(Responder guard, double dx) {
        guard.setDeltaMovement(dx, guard.getDeltaMovement().y, 0);
    }

    static boolean tick(int age, Responder guard, Zombie listener, int routes, int expired) {
        if (age < 65) return false;
        int index = (age - 65) / 120;
        int frame = (age - 65) % 120;
        if (frame == 0) {
            walker = guard;
            mode = Mode.values()[index];
            for (int i = 0; i < lanes.length; i++) lanes[i] = new Trace();
            heard = null;
            drift = 0;
            require(guard.onGround(), "lane must start grounded");
        }
        if (mode == Mode.TRAVEL) {
            var search = NativeHearing.search(listener);
            if (search != null) {
                if (heard == null) heard = search.point();
                require(heard.equals(search.point()), "route followed walker");
                drift = Math.max(drift, guard.position().subtract(heard).horizontalDistance());
            }
        }
        if (frame < 36) {
            step = frame + 1;
            guard.setShiftKeyDown(step <= 12);
            guard.setSprinting(step > 24);
            before = guard.position();
            double dx = (step > 12 && step <= 24 ? -0.18 : 0.18) * (index == 1 ? -1 : 1);
            if (mode == Mode.TRAVEL) travel(guard, dx);
            else guard.move(MoverType.SELF, new Vec3(dx, mode == Mode.OLD ? -0.08 : 0, 0));
        } else if (frame == 36) {
            step = 0;
            guard.setSprinting(false);
            travel(guard, 0);
            for (int i = 0; i < lanes.length; i++) {
                var t = lanes[i];
                LogUtils.getLogger().info("AF_STEP {} {} milliblocks={} samples={} grounded={} eligible={} continuous={} " +
                                "recognized={} peak={} reports={}", mode, GAITS[i], Math.round(1000 * t.traveled),
                        t.samples, t.grounded, t.eligible, t.continuous, t.recognized, Math.round(1000 * t.accrued), t.reports);
            }
        } else if (frame == 65) {
            LogUtils.getLogger().info("AF_ROUTE {} started={} expired={} drift={} target={}",
                    mode, routes, expired, Math.round(drift * 1000), listener.getTarget() != null);
            if (mode == Mode.TRAVEL) {
                for (var t : lanes) {
                    require(t.samples == 12 && t.eligible == 12 && t.grounded == 12 && t.continuous == 12
                            && t.recognized == 12 && t.traveled > 1.6 && t.accrued >= 1.6 && t.reports > 0,
                            "missing grounded travel or report");
                }
                require(heard != null && drift > 0.5 && NativeHearing.search(listener) == null
                        && listener.getNavigation().isDone() && routes == expired, "fixed-point search or expiry");
                walker = null;
                return true;
            }
        }
        return false;
    }
}
