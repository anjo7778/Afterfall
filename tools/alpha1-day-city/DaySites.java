package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

/** Measure the opt-in daylight provider only. No changes to city blocks, entities, navigation or admission. */
final class DaySites {
    private static int arrivals, street, high, low, reachable, streetRoutes, peakTotal, peakExposed;

    static void baseline(ServerLevel world, BlockPos target) {
        DayCity.check(target.getY() == 68 && world.canSeeSky(target)
                && world.getFluidState(target).isEmpty(), "expected open-air target at street height");
        LogUtils.getLogger().info("AF_SITE TARGET at={} support={}", target, world.getBlockState(target.below()));
        // Exact two elevated admissions from public job 162178700223. No candidate is placed here.
        describe(world, new BlockPos(3220, 80, -1905), "HISTORY");
        describe(world, new BlockPos(3221, 80, -1901), "HISTORY");
    }

    // Compare only a 3x3 patch. An elevated top alone cannot distinguish a roof from a hill.
    private static void describe(ServerLevel world, BlockPos at, String kind) {
        DayCity.check(world.hasChunksAt(at.offset(-1, 0, -1), at.offset(1, 0, 1)), "unloaded footprint");
        var top = world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at);
        int level = 0, voidBelow = 0, lowerFloor = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var tile = at.offset(dx, 0, dz);
            if (!world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, tile).equals(tile)) continue;
            level++;
            boolean air = false;
            for (int drop = 3; drop <= 12; drop++) {
                var foot = tile.below(drop);
                if (!world.isEmptyBlock(foot) || !world.isEmptyBlock(foot.above()) || world.canSeeSky(foot)) continue;
                air = true;
                if (world.getBlockState(foot.below()).isCollisionShapeFullBlock(world, foot.below())) {
                    lowerFloor++;
                    break;
                }
            }
            if (air) voidBelow++;
        }
        LogUtils.getLogger().info("AF_SITE {} at={} topY={} support={} level={} coveredAir={} lowerFloors={}",
                kind, at, top.getY(), world.getBlockState(at.below()), level, voidBelow, lowerFloor);
    }

    static void arrival(ServerLevel world, BlockPos target, Zombie mob, int total, long exposed) {
        var from = mob.blockPosition().immutable();
        int dy = from.getY() - target.getY();
        DayCity.check(++arrivals <= 6 && world.canSeeSky(from)
                && world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, from).equals(from),
                "unexpected origin or observation budget");
        peakTotal = Math.max(peakTotal, total);
        peakExposed = Math.max(peakExposed, (int) exposed);
        if (dy > 1) high++;
        else if (dy < -1) low++;
        else street++;
        describe(world, from, "LIVE");
        // A separate bounded walking query, never a movement order. Unknown and partial routes are not successes.
        var lo = new BlockPos(Math.min(from.getX(), target.getX()) - 20, Math.min(from.getY(), target.getY()) - 8,
                Math.min(from.getZ(), target.getZ()) - 20);
        var hi = new BlockPos(Math.max(from.getX(), target.getX()) + 20, Math.max(from.getY(), target.getY()) + 8,
                Math.max(from.getZ(), target.getZ()) + 20);
        DayCity.check(world.hasChunksAt(lo, hi), "missing walking region");
        var original = mob.getNavigation().getPath();
        var path = new PathFinder(new WalkNodeEvaluator(), 4096).findPath(
                new PathNavigationRegion(world, lo, hi), mob, Set.of(target), 112.0F, 1, 1.0F);
        int nodes = path == null ? 0 : path.getNodeCount();
        int gap = nodes == 0 ? -1 : path.getNodePos(nodes - 1).distManhattan(target);
        boolean reached = nodes > 1 && path.canReach() && gap <= 1 && path.getNodePos(0).equals(from);
        for (int i = 0; reached && i < nodes; i++) {
            var pos = path.getNodePos(i);
            reached = world.hasChunkAt(pos) && world.getFluidState(pos).isEmpty()
                    && world.getFluidState(pos.above()).isEmpty();
        }
        DayCity.check(mob.getNavigation().getPath() == original && mob.blockPosition().equals(from), "route altered");
        if (reached) {
            reachable++;
            if (Math.abs(dy) <= 1) streetRoutes++;
        }
        LogUtils.getLogger().info("AF_SITE ROUTE uuid={} dy={} adult={} nodes={} gap={} dryReach={} total={} exposed={}",
                mob.getUUID(), dy, !mob.isBaby(), nodes, gap, reached, total, exposed);
    }

    static void finish(int fresh) {
        DayCity.check(fresh == arrivals && arrivals > 0 && street + high + low == arrivals, "missing arrivals");
        LogUtils.getLogger().info("AF_SITE SAMPLE arrivals={} streetBand={} above={} below={} reachable={}"
                        + " streetReachable={} peakAtJoin={} skyAtJoin={}",
                arrivals, street, high, low, reachable, streetRoutes, peakTotal, peakExposed);
    }
}
