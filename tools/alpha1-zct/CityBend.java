package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Read-only terrain selection and measurement. Never feed a route to the mob. */
final class CityBend {
    static final boolean ACTIVE = Boolean.getBoolean("afterfall.cityBend");
    private record Barrier(BlockPos at, BlockState state, AABB box, double along, double rayOffset) {}
    private static Barrier obstacle;
    private static Vec3 origin, axis, side;
    private static double nearest = Double.MAX_VALUE, crossing, walked, lockedAt;
    private static int crossingTicks;
    private static boolean beyond;

    private static boolean open(ServerLevel world, Zombie mob, Vec3 point) {
        var at = BlockPos.containing(point);
        var floor = at.below();
        return world.hasChunkAt(at) && world.getWorldBorder().isWithinBounds(at) && world.canSeeSky(at)
                && world.getMaxLocalRawBrightness(at) == 15 && world.getFluidState(at).isEmpty()
                && world.getFluidState(at.above()).isEmpty() && !world.getBlockState(at).is(Blocks.FIRE)
                && !world.getBlockState(floor).is(Blocks.MAGMA_BLOCK)
                && world.getBlockState(floor).isCollisionShapeFullBlock(world, floor)
                && world.noCollision(mob, mob.getBoundingBox().move(point.subtract(origin)));
    }

    private static boolean clear(ServerLevel world, Zombie mob, Vec3 a, Vec3 b) {
        int steps = (int) Math.ceil(a.distanceTo(b) * 3);
        for (int i = 1; i <= steps; ++i) {
            if (!open(world, mob, a.lerp(b, (double) i / steps))) return false;
        }
        return true;
    }

    // A single sunny line via a corner does not guarantee that independent navigation will follow it.
    // Exclude shaded walking space around the direct approach before introducing a villager.
    private static boolean uncovered(ServerLevel world, Vec3 target) {
        for (double distance = 0; distance <= origin.distanceTo(target) - 2; distance += 0.4) {
            var center = origin.add(axis.scale(distance));
            for (int k = -3; k <= 3; ++k) {
                var at = BlockPos.containing(center.add(side.scale(k * 0.4)));
                if (world.canSeeSky(at) && world.getMaxLocalRawBrightness(at) == 15) continue;
                if (world.getBlockState(at).getCollisionShape(world, at).isEmpty()
                        && world.getBlockState(at.above()).getCollisionShape(world, at.above()).isEmpty()) return false;
            }
        }
        return true;
    }

    // The NPC must be visible, but an actual collision shape must intersect the direct body sweep.
    private static Barrier barrier(ServerLevel world, Zombie mob, Vec3 end, double offset) {
        var lift = side.scale(offset).add(0, 0.8, 0);
        var hit = world.clip(new ClipContext(origin.add(lift), end.add(lift), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, mob));
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        var at = hit.getBlockPos().immutable();
        var state = world.getBlockState(at);
        var upper = world.getBlockState(at.above()).getCollisionShape(world, at.above());
        for (var local : state.getCollisionShape(world, at).toAabbs()) {
            if (local.maxY <= 1 && upper.isEmpty()) continue;
            var box = local.move(at);
            if (!box.inflate(0.001).contains(hit.getLocation())) continue;
            double along = box.getCenter().subtract(origin).dot(axis);
            if (along < 4 || along > origin.distanceTo(end) - 4.5) continue;
            var swept = mob.getBoundingBox().move(axis.scale(along)).deflate(0.04);
            if (swept.intersects(box)) return new Barrier(at, state, box, along, offset);
        }
        return null;
    }

    static BlockPos endpoint(ServerLevel world, Zombie mob, BlockPos site, ServerPlayer viewer) {
        origin = mob.position();
        if (!open(world, mob, origin)) return null;
        int visible = 0, blocked = 0, shaded = 0;
        for (double offset : new double[]{0, 0.16, -0.16}) {
            for (int dx = -20; dx <= 20; dx++) for (int dz = -20; dz <= 20; dz++) {
                int d2 = dx * dx + dz * dz;
                if (d2 < 100 || d2 > 400) continue;
                var point = site.offset(dx, 0, dz);
                var target = Vec3.atBottomCenterOf(point);
                if (!point.closerToCenterThan(viewer.position(), 61) || !open(world, mob, target)) continue;
                axis = target.subtract(origin).normalize();
                side = new Vec3(-axis.z, 0, axis.x);
                var wall = barrier(world, mob, target, offset);
                if (wall == null) continue;
                blocked++;
                if (world.clip(new ClipContext(mob.getEyePosition(), target.add(0, 1.62, 0), ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, mob)).getType() != HitResult.Type.MISS) continue;
                visible++;
                if (!uncovered(world, target)) {
                    shaded++;
                    continue;
                }
                var mid = origin.add(axis.scale(wall.along()));
                for (double delta : new double[]{1.6, -1.6, 2.8, -2.8, 4.0, -4.0, 5.5, -5.5}) {
                    var corner = mid.add(side.scale(delta));
                    if (!clear(world, mob, origin, corner) || !clear(world, mob, corner, target)) continue;
                    obstacle = wall;
                    LogUtils.getLogger().info("AF_CITY BARRIER at={} block={} above={} rayOffset={} along={} directCollision=true",
                            wall.at(), wall.state(), world.getBlockState(wall.at().above()), wall.rayOffset(), wall.along());
                    return point;
                }
            }
        }
        LogUtils.getLogger().info("AF_CITY TERRAIN at={} blockedRays={} visibleRays={} shaded={}", site, blocked, visible, shaded);
        return null;
    }

    static void measure(ServerLevel world, Zombie mob, Vec3 previous, boolean navigating, boolean first) {
        var p = mob.position().subtract(origin);
        double along = p.dot(axis);
        require(world.getBlockState(obstacle.at()).equals(obstacle.state())
                && world.getBlockState(obstacle.at()).getCollisionShape(world, obstacle.at()).toAabbs().stream()
                        .anyMatch(b -> b.move(obstacle.at()).equals(obstacle.box())), "barrier changed");
        require(Math.abs(p.y) < 0.08 && !obstacle.box().intersects(mob.getBoundingBox()), "climbed or collided");
        if (first) {
            lockedAt = along;
            require(along < obstacle.along() - 2, "already past barrier");
        } else walked += mob.position().distanceTo(previous);
        double gap = Math.abs(along - obstacle.along());
        if (gap <= 0.55 && navigating) {
            crossingTicks++;
            if (gap < nearest) {
                nearest = gap;
                crossing = p.dot(side);
            }
        }
        if (along > obstacle.along() + 0.65 && navigating) beyond = true;
    }

    static void verify(Zombie mob) {
        double progress = mob.position().subtract(origin).dot(axis) - lockedAt;
        LogUtils.getLogger().info("AF_CITY BYPASS offset={} crossingGap={} navigationTicks={} past={} walked={} progress={}",
                crossing, nearest, crossingTicks, beyond, walked, progress);
        require(nearest <= 0.2 && Math.abs(crossing) >= 0.45 && crossingTicks >= 3 && beyond
                && walked > progress + 0.02, "no measured detour");
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_CITY BEND_ERROR " + reason);
    }
}
