package dev.afreach;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Runs the patched RoadReady and the unchanged OnceReady against counting stand-ins. No Minecraft. */
final class RoadReadyCheck {
    private static final BlockPos HERE = new BlockPos(1, 70, 2);
    private static int checks;

    private RoadReadyCheck() {}

    public static void main(String[] args) {
        var level = new ServerLevel();
        var roads = new RoadReady();
        level.server.sameThread = false;
        poll("another thread", roads, level, false, 0, 0);
        level.server.sameThread = true;
        poll("not resident", roads, level, false, 1, 0);
        RoadBirths.resident = true;
        poll("same tick", roads, level, false, 1, 0);
        level.time = 1;
        // The unpatched class makes a third sweep here.
        poll("resident", roads, level, true, 2, 1);
        level.time = 2;
        poll("after the snapshot", roads, level, false, 2, 1);
        same("never through the guarded entry", RoadBirths.guarded, 0);
        same("state", roads.state(), "TAKEN");
        same("boundaries", roads.checks(), 2);
        same("time", roads.takenAt().orElseThrow(), 1L);

        // Ready at once: one sweep, one snapshot.
        poll("a new watch", new RoadReady(), level, true, 3, 2);
        System.out.println("ROAD READY CHECK: PASSED, " + checks + " checks");
    }

    private static void poll(String name, RoadReady roads, ServerLevel level, boolean found, int sweeps, int direct) {
        same(name + ", found", roads.poll(level, HERE).isPresent(), found);
        same(name + ", sweeps", RoadBirths.sweeps, sweeps);
        same(name + ", snapshots", RoadBirths.direct, direct);
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
