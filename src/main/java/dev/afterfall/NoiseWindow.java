package dev.afterfall;

import java.util.ArrayDeque;
import net.minecraft.world.phys.Vec3;

/** Server-thread limit on entity searches, shared by the local listener in one level. */
final class NoiseWindow {
    private static final int MAX_SEARCHES = 8;
    private static final int WINDOW_TICKS = 5;
    private static final double NEARBY_SQUARED = 4 * 4;

    private record Search(Vec3 point, int range, long tick) {}
    private final ArrayDeque<Search> recent = new ArrayDeque<>(MAX_SEARCHES);

    boolean admit(Vec3 point, int range, long now) {
        while (!recent.isEmpty() && now - recent.getFirst().tick() >= WINDOW_TICKS) recent.removeFirst();
        if (recent.size() >= MAX_SEARCHES) return false;
        for (var search : recent) {
            // A footstep must not mask a louder explosion at the same location.
            if (range <= search.range() && point.distanceToSqr(search.point()) <= NEARBY_SQUARED) return false;
        }
        recent.addLast(new Search(point, range, now));
        return true;
    }
}
