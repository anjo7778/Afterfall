package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;

/** The post, guard identity and world clock define the round. Never replay missed legs after an unload. */
final class GuardPatrol {
    static final int LEG_TICKS = 160;

    private GuardPatrol() {}

    static BlockPos waypoint(BlockPos post, UUID guard, int range, long now) {
        if (range < 3) throw new IllegalArgumentException("No patrol range");
        int radius = range / 2;
        int corner = Math.floorMod(Math.floorDiv(now, LEG_TICKS) + guard.hashCode(), 4);
        int dx = corner == 0 || corner == 3 ? -radius : radius;
        int dz = corner < 2 ? -radius : radius;
        return post.offset(dx, 0, dz);
    }

    static void step(ServerLevel level, Responder guard, BlockPos post) {
        step(level, guard, post, guard.role.defenseRange);
    }

    static void step(ServerLevel level, Mob guard, BlockPos post, int range) {
        var destination = waypoint(post, guard.getUUID(), range, level.getGameTime());
        if (post.closerToCenterThan(guard.position(), range) && approach(level, guard, post, destination, range)) return;
        if (!approach(level, guard, post, post, range)) guard.getNavigation().stop();
    }

    private static boolean approach(ServerLevel level, Mob guard, BlockPos post, BlockPos destination, int range) {
        var navigation = guard.getNavigation();
        if (!clear(level, destination)) return false;
        if (destination.closerToCenterThan(guard.position(), 1.1)) {
            navigation.stop();
            return true;
        }
        // Navigation builds a region around the mob using follow range plus eight blocks.
        int padding = (int) Math.ceil(guard.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE)) + 8;
        var origin = guard.blockPosition();
        if (!level.hasChunksAt(origin.offset(-padding, 0, -padding), origin.offset(padding, 0, padding))) return false;
        var path = navigation.createPath(destination, 0);
        if (path == null || !path.canReach()) return false;
        // A return from combat may begin outside the circuit. Reject detours farther out.
        double limit = Math.max(range * range, post.distSqr(guard.blockPosition()));
        for (int i = path.getNextNodeIndex(); i < path.getNodeCount(); i++) {
            var node = path.getNodePos(i);
            if (post.distSqr(node) > limit || !clear(level, node)) return false;
        }
        return navigation.moveTo(path, 0.9);
    }

    private static boolean clear(ServerLevel level, BlockPos feet) {
        if (!level.isPositionEntityTicking(feet) || !level.getWorldBorder().isWithinBounds(feet)
                || !level.isEmptyBlock(feet) || !level.isEmptyBlock(feet.above())) return false;
        var floor = feet.below();
        var surface = level.getBlockState(floor);
        return surface.isFaceSturdy(level, floor, Direction.UP) && surface.getFluidState().isEmpty()
                && !surface.is(Blocks.MAGMA_BLOCK) && !surface.is(Blocks.CAMPFIRE)
                && !surface.is(Blocks.SOUL_CAMPFIRE) && !surface.is(Blocks.CACTUS);
    }
}
