package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Make decisions from nearby client sightlines. No world survey, server targeting data or path injection. */
final class RoamControls {
    private static final int[] TURNS = {0, 30, -30, 60, -60, 90, -90, 120, -120, 150, -150, 180};
    private BlockPos goal;
    private int chosen;
    private int evade;
    private Vec3 bank;
    private int swimming;
    private int stuck;
    private float heading;
    private boolean collecting;

    void release(Minecraft mc) {
        mc.options.keyAttack.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyUp.setDown(false);
    }

    void forage(Minecraft mc, LocalPlayer player) {
        if (returnToLand(mc, player)) return;
        int tick = player.tickCount;
        if (tick % 100 == 0) {
            LogUtils.getLogger().info("AF_ROAM forage tick={} pos={} goal={} collecting={}",
                    tick, player.position(), goal, collecting);
        }
        if (goal != null && player.level().isEmptyBlock(goal)) collecting = true;
        if (collecting) {
            if (player.position().subtract(goal.getCenter()).horizontalDistance() > 0.35) {
                face(player, goal.getCenter());
                forward(mc, player);
            }
            return;
        }
        if (goal != null && tick - chosen > 180) goal = null;
        if (goal == null && tick % 10 == 0) {
            goal = visible(player, tick < 500);
            chosen = tick;
        }
        if (goal == null) {
            explore(mc, player);
        } else if (player.getEyePosition().distanceTo(goal.getCenter()) > 3.7) {
            face(player, goal.getCenter());
            explore(mc, player);
        } else {
            player.lookAt(EntityAnchorArgument.Anchor.EYES, goal.getCenter());
            if (mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(goal)) {
                mc.options.keyAttack.setDown(true);
            }
        }
    }

    private static BlockPos visible(LocalPlayer player, boolean wood) {
        var pos = player.blockPosition();
        int range = wood ? 12 : 3;
        var eye = player.getEyePosition();
        BlockPos found = null;
        double best = range * range;
        for (var test : BlockPos.betweenClosed(pos.offset(-range, -2, -range), pos.offset(range, 2, range))) {
            var state = player.level().getBlockState(test);
            if (wood ? !state.is(BlockTags.LOGS) : !RoamWatch.harvestable(state)) continue;
            double distance = eye.distanceToSqr(test.getCenter());
            if (distance >= best) continue;
            var ray = new ClipContext(eye, test.getCenter(), ClipContext.Block.OUTLINE,
                    ClipContext.Fluid.NONE, player);
            if (!player.level().clip(ray).getBlockPos().equals(test)) continue;
            best = distance;
            found = test.immutable();
        }
        return found;
    }

    private boolean returnToLand(Minecraft mc, LocalPlayer player) {
        if (player.onGround() && !player.isInWater()) {
            bank = player.blockPosition().getBottomCenter();
            swimming = 0;
        }
        if (!player.isInWater() || bank == null) return false;
        // Ignore distant distractions while swimming. Aim for our own last dry step,
        // trying oblique approaches if a straight line keeps hitting the bank.
        if (++swimming == 1) LogUtils.getLogger().info("AF_ROAM returning to bank={}", bank);
        face(player, bank);
        if (player.horizontalCollision && swimming > 30) {
            heading += (swimming / 30 % 2 == 0 ? 55 : -55);
            player.setYRot(heading);
        }
        forward(mc, player);
        evade = 60;
        return true;
    }

    void move(Minecraft mc, LocalPlayer player) {
        if (returnToLand(mc, player)) return;
        // An unarmoured player cannot ignore another immediate threat while approaching a zombie.
        var danger = player.level().getEntitiesOfClass(Creeper.class, player.getBoundingBox().inflate(12),
                mob -> mob.isAlive() && player.distanceToSqr(mob) <= 144 && player.hasLineOfSight(mob))
                .stream().min(Comparator.comparingDouble(mob -> mob.distanceToSqr(player))).orElse(null);
        if (danger != null) {
            if (evade == 0) LogUtils.getLogger().info("AF_ROAM avoiding creeper range={}", player.distanceTo(danger));
            face(player, player.position().scale(2).subtract(danger.position()));
            evade = 40;
            explore(mc, player);
            return;
        }
        var nearby = player.level().getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(40),
                mob -> mob.isAlive() && (!mob.isInWater() || mob.distanceTo(player) < 8) && player.hasLineOfSight(mob));
        var closest = nearby.stream().min(Comparator.comparingDouble(mob -> mob.distanceToSqr(player))).orElse(null);
        if (closest != null && (evade == 0 || closest.distanceTo(player) < 8)) {
            Vec3 point = closest.position();
            if (closest.distanceTo(player) <= 13) {
                point = player.position().scale(2).subtract(point);
                evade = 70;
            }
            face(player, point);
        }
        if (evade > 0) evade--;
        explore(mc, player);
    }

    private void explore(Minecraft mc, LocalPlayer player) {
        stuck = player.horizontalCollision ? stuck + 1 : 0;
        if (stuck >= 12) {
            heading += 95;
            stuck = 0;
            evade = 24;
        }
        // Check the next two steps before walking off a ledge or into water.
        if (player.onGround() && !player.isInWater()) {
            for (int turn : TURNS) {
                Vec3 direction = Vec3.directionFromRotation(0, heading + turn);
                if (footing(player, direction) && footing(player, direction.scale(1.8))) {
                    heading += turn;
                    break;
                }
            }
        }
        player.setYRot(heading);
        player.setXRot(0);
        forward(mc, player);
    }

    private static boolean footing(LocalPlayer player, Vec3 delta) {
        var level = player.level();
        var column = BlockPos.containing(player.position().add(delta));
        for (int y = 1; y >= -1; y--) {
            var feet = column.above(y);
            var ground = feet.below();
            if (!level.getFluidState(ground).isEmpty() || level.getBlockState(ground)
                    .getCollisionShape(level, ground).isEmpty()) continue;
            return level.getFluidState(feet).isEmpty() && level.getFluidState(feet.above()).isEmpty()
                    && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
                    && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty();
        }
        return false;
    }

    private void face(LocalPlayer player, Vec3 point) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(point.x, player.getEyeY(), point.z));
        heading = player.getYRot();
    }

    private static void forward(Minecraft mc, LocalPlayer player) {
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.horizontalCollision || player.isInWater());
    }
}
