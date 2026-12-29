package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

/** Test only. A failed A* query alone cannot establish isolation. Explore vanilla walking neighbors separately. */
final class ReachSearch {
    enum Outcome { TARGET, STREET_HEIGHT, CLOSED, LIMITED }
    record Result(Outcome outcome, boolean direct, int visits, int minY) {}

    static Result measure(String name, ServerLevel world, Zombie actor, BlockPos lo, BlockPos hi,
                          BlockPos primary, Set<BlockPos> targets) {
        if (!world.hasChunksAt(lo, hi)) throw new IllegalStateException("Unloaded region");
        var start = actor.blockPosition();
        var active = actor.getNavigation().getPath();
        var region = new PathNavigationRegion(world, lo, hi);
        var path = new PathFinder(new WalkNodeEvaluator(), 4096).findPath(region, actor, Set.of(primary), 112, 1, 1);
        boolean direct = path != null && path.canReach() && path.getNodeCount() > 1
                && start.equals(path.getNodePos(0))
                && path.getNodePos(path.getNodeCount() - 1).distManhattan(primary) <= 1;

        var walk = new WalkNodeEvaluator();
        walk.prepare(region, actor);
        var queue = new ArrayDeque<Node>();
        var seen = new HashSet<BlockPos>();
        var neighbors = new Node[32];
        boolean clipped = false, found = false, street = false;
        int minY = start.getY(), visited = 0;
        try {
            var root = walk.getStart();
            if (root == null || !pos(root).equals(start)) throw new IllegalStateException("Wrong path origin");
            queue.add(root);
            seen.add(start);
            while (!queue.isEmpty() && visited < 4096) {
                var node = queue.removeFirst();
                visited++;
                var at = pos(node);
                if (at.getX() <= lo.getX() || at.getX() >= hi.getX()
                        || at.getZ() <= lo.getZ() || at.getZ() >= hi.getZ()
                        || at.getY() <= lo.getY() || at.getY() >= hi.getY()) {
                    clipped = true;
                    continue;
                }
                minY = Math.min(minY, at.getY());
                if (targets.contains(at)) {
                    found = true;
                    break;
                }
                if (Math.abs(at.getY() - primary.getY()) <= 1 && world.canSeeSky(at)
                        && world.getFluidState(at).isEmpty() && world.getFluidState(at.above()).isEmpty()) street = true;
                int count = walk.getNeighbors(neighbors, node);
                for (int i = 0; i < count; i++) {
                    var next = neighbors[i];
                    if (seen.add(pos(next))) queue.addLast(next);
                }
            }
        } finally {
            walk.done();
        }
        if (active != actor.getNavigation().getPath() || !start.equals(actor.blockPosition()))
            throw new IllegalStateException("Navigation changed");
        var outcome = found ? Outcome.TARGET : street ? Outcome.STREET_HEIGHT
                : clipped || !queue.isEmpty() ? Outcome.LIMITED : Outcome.CLOSED;
        if (direct && outcome == Outcome.CLOSED) throw new IllegalStateException("Conflicting walking witnesses");
        LogUtils.getLogger().info("AF_REACH {} start={} direct={} outcome={} visits={} minY={} clipped={} left={}",
                name, start, direct, outcome, visited, minY, clipped, queue.size());
        return new Result(outcome, direct, visited, minY);
    }

    private static BlockPos pos(Node n) {
        return new BlockPos(n.x, n.y, n.z);
    }
}
