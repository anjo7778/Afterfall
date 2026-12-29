package dev.afterfall;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

/** Bounded trial ranking. Only the final pick reaches the existing admission gate. */
final class DaylightChoice {
    private final BlockPos observer;
    private Zombie selected;
    private int remaining = 3;
    private boolean decided;

    static DaylightChoice forObserver(BlockPos observer) {
        return Boolean.getBoolean("afterfall.preferReachableDaylight") ? new DaylightChoice(observer) : null;
    }

    private DaylightChoice(BlockPos observer) {
        this.observer = observer.immutable();
    }

    // Keep the original first choice if no short walking route is proven in the same sampling budget.
    boolean consider(ServerLevel world, Zombie candidate) {
        if (decided) throw new IllegalStateException("Daylight choice is complete");
        if (selected == null) selected = candidate;
        remaining--;
        if (reaches(world, candidate)) {
            selected = candidate;
            decided = true;
        } else if (remaining == 0) {
            decided = true;
        }
        return decided;
    }

    boolean finish(DaylightAdmission cycle) {
        decided = true;
        var result = selected;
        selected = null;
        return result != null && cycle.admit(result);
    }

    private boolean reaches(ServerLevel world, Zombie mob) {
        var from = mob.blockPosition();
        var lo = new BlockPos(Math.min(from.getX(), observer.getX()) - 6, Math.min(from.getY(), observer.getY()) - 6,
                Math.min(from.getZ(), observer.getZ()) - 6);
        var hi = new BlockPos(Math.max(from.getX(), observer.getX()) + 6, Math.max(from.getY(), observer.getY()) + 6,
                Math.max(from.getZ(), observer.getZ()) + 6);
        if (!world.hasChunksAt(lo, hi)) return false;
        var region = new PathNavigationRegion(world, lo, hi);
        var path = new PathFinder(new WalkNodeEvaluator(), 160).findPath(
                region, mob, Set.of(observer), 72, 1, 1);
        if (path == null || !path.canReach() || path.getNodeCount() < 2 || !path.getNodePos(0).equals(from)
                || path.getNodePos(path.getNodeCount() - 1).distManhattan(observer) > 1) return false;
        for (int i = 0; i < path.getNodeCount(); i++) {
            var node = path.getNodePos(i);
            if (node.getX() < lo.getX() || node.getX() > hi.getX()
                    || node.getY() < lo.getY() || node.getY() >= hi.getY()
                    || node.getZ() < lo.getZ() || node.getZ() > hi.getZ() || !region.getFluidState(node).isEmpty()
                    || !region.getFluidState(node.above()).isEmpty()) return false;
        }
        return true;
    }
}
