package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** Read the two exact earlier high sites. No added entity, teleports, structure edits or extra spawn cycle. */
final class CityReach {
    private static final BlockPos PRIMARY = new BlockPos(3187, 68, -1901);
    private static final BlockPos LO = PRIMARY.offset(-60, -18, -60);
    private static final BlockPos HI = PRIMARY.offset(60, 24, 60);
    private static final Set<BlockPos> TARGETS = Set.of(PRIMARY, new BlockPos(3167, 68, -1941),
            new BlockPos(3186, 68, -1860), new BlockPos(3172, 68, -1856));

    static void observe(ServerLevel world) {
        DayCity.check(world.hasChunksAt(LO, HI) && !DaylightCycle.enabled(world), "measurement needs loaded terrain");
        for (var at : TARGETS) {
            DayCity.check(world.canSeeSky(at) && world.getFluidState(at).isEmpty()
                    && world.getBlockState(at.below()).isCollisionShapeFullBlock(world, at.below())
                    && world.getBlockState(at).getCollisionShape(world, at).isEmpty()
                    && world.getBlockState(at.above()).getCollisionShape(world, at.above()).isEmpty(), "target " + at);
            LogUtils.getLogger().info("AF_REACH GOAL at={} ground={}", at, world.getBlockState(at.below()));
        }
        probe(world, "plus11", new BlockPos(3191, 79, -1942), Blocks.LIGHT_GRAY_CONCRETE);
        probe(world, "plus9", new BlockPos(3215, 77, -1898), Blocks.BLACK_CONCRETE);
        LogUtils.getLogger().info("AF_REACH CITY sites=2 goals=4 admissions=0");
    }

    private static void probe(ServerLevel world, String name, BlockPos at, Block expected) {
        DayCity.check(world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at).equals(at)
                && world.getBlockState(at.below()).is(expected) && world.canSeeSky(at), "site changed " + at);
        var witness = EntityType.ZOMBIE.create(world);
        DayCity.check(witness != null && !witness.isBaby(), "adult required");
        witness.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        witness.setOnGround(true);
        DayCity.check(world.noCollision(witness) && witness.checkSpawnObstruction(world), "site obstructed");
        if (Boolean.getBoolean("afterfall.choiceCheck")) {
            // Unlike the original one-point search, look for a positive witness to ANY known ground target.
            var region = new PathNavigationRegion(world, LO, HI);
            var path = new PathFinder(new WalkNodeEvaluator(), 8192).findPath(region, witness, TARGETS, 160, 0, 1);
            int n = path == null ? 0 : path.getNodeCount();
            var end = n == 0 ? null : path.getNodePos(n - 1);
            boolean exact = n > 1 && path.canReach() && at.equals(path.getNodePos(0)) && TARGETS.contains(end);
            boolean dry = exact;
            for (int i = 0; dry && i < n; i++) {
                var node = path.getNodePos(i);
                dry = region.getFluidState(node).isEmpty() && region.getFluidState(node.above()).isEmpty();
            }
            LogUtils.getLogger().info("AF_PREFER PATH {} exact={} dry={} nodes={} end={}", name, exact, dry, n, end);

            // Compare the elevated site with a real same-band arrival from the prior sample. No insertion.
            var alternative = at.getY() == 79 ? new BlockPos(3167, 68, -1941) : new BlockPos(3186, 68, -1860);
            var ground = EntityType.ZOMBIE.create(world);
            DayCity.check(ground != null && world.getBlockState(alternative.below()).is(Blocks.GRASS_BLOCK),
                    "changed reference floor");
            ground.moveTo(alternative.getX() + 0.5, alternative.getY(), alternative.getZ() + 0.5, 0, 0);
            DayCity.check(world.noCollision(ground) && ground.checkSpawnObstruction(world), "ground obstructed");
            var rank = DaylightChoice.forObserver(PRIMARY);
            witness.setOnGround(false);
            DayCity.check(rank != null && !rank.consider(world, witness) && rank.consider(world, ground),
                    "expected preference for the reachable ground alternative " + at);
            DayCity.check(!ground.isAddedToLevel() && world.getEntity(ground.getUUID()) == null,
                    "alternative must remain detached");
            LogUtils.getLogger().info("AF_PREFER CITY {} alternative={} admissions=0", name, alternative);
        } else {
            ReachSearch.measure(name, world, witness, LO, HI, PRIMARY, TARGETS);
        }
        DayCity.check(!witness.isAddedToLevel() && world.getEntity(witness.getUUID()) == null, "probe joined");
    }
}
