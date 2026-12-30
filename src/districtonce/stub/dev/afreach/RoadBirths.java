package dev.afreach;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Counts what RoadReady asks for. Stand-in for RoadReadyCheck only. Never part of a Gradle build. */
public final class RoadBirths {
    static boolean resident;
    static int sweeps;
    static int guarded;
    static int direct;

    private RoadBirths() {}

    public static boolean ready(ServerLevel level, BlockPos ownerFeet) {
        sweeps++;
        return resident;
    }

    public static Optional<RoadBirths> take(ServerLevel level, BlockPos ownerFeet) {
        guarded++;
        return ready(level, ownerFeet) ? takeReady(level, ownerFeet) : Optional.empty();
    }

    static Optional<RoadBirths> takeReady(ServerLevel level, BlockPos ownerFeet) {
        direct++;
        return Optional.of(new RoadBirths());
    }
}
