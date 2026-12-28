package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Observe one independently acquired stationary NPC. No zombie goal, path or movement changes. */
final class CityPursuit {
    static final boolean ACTIVE = Boolean.getBoolean("afterfall.cityPursuit");
    private static Villager civilian;
    private static Vec3 anchor, view, previous;
    private static long start, lastTick, acquired;
    private static int lastAge, callsAtStart, following, closing, peakNearby, peakOpen;
    private static boolean tracking;
    private static double initial, atLock, lastGap, trackedGain, speed;

    // Find a dry, flat corridor at the actual birth site. The chosen NPC point need not be paved.
    private static BlockPos endpoint(ServerLevel world, Zombie mob, BlockPos site, ServerPlayer viewer) {
        if (CityBend.ACTIVE) return CityBend.endpoint(world, mob, site, viewer);
        for (int radius : new int[]{14, 12, 10}) {
            for (int ray = 0; ray < 16; ++ray) {
                double angle = ray * Math.PI / 8;
                int dx = (int) Math.round(radius * Math.cos(angle));
                int dz = (int) Math.round(radius * Math.sin(angle));
                if (dx * dx + dz * dz < 100 || !site.offset(dx, 0, dz).closerToCenterThan(viewer.position(), 61))
                    continue;
                boolean clear = true;
                for (int i = 0; i <= 48; i++) {
                    double x = site.getX() + 0.5 + i * dx / 48.0;
                    double z = site.getZ() + 0.5 + i * dz / 48.0;
                    int y = site.getY();
                    var at = BlockPos.containing(x, y, z);
                    var below = at.below();
                    if (!world.hasChunkAt(at) || !world.getWorldBorder().isWithinBounds(at)
                            || !world.canSeeSky(at) || world.getMaxLocalRawBrightness(at) != 15
                            || !world.getFluidState(at).isEmpty() || !world.getFluidState(at.above()).isEmpty()
                            || !world.getBlockState(below).isCollisionShapeFullBlock(world, below)
                            || world.getBlockState(below).is(Blocks.MAGMA_BLOCK) || world.getBlockState(at).is(Blocks.FIRE)
                            || !world.noCollision(mob, new AABB(x - 0.31, y, z - 0.31, x + 0.31, y + 2, z + 0.31))) {
                        clear = false;
                        break;
                    }
                }
                if (clear) return site.offset(dx, 0, dz);
            }
        }
        return null;
    }

    private static void population(ServerLevel world, ServerPlayer observer, Zombie mob) {
        var local = world.getEntitiesOfClass(Zombie.class, observer.getBoundingBox().inflate(64, 32, 64), Zombie::isAlive);
        int open = (int) local.stream().filter(z -> world.canSeeSky(z.blockPosition())).count();
        require(local.contains(mob) && local.size() <= 24 && open <= 6, "population");
        peakNearby = Math.max(peakNearby, local.size());
        peakOpen = Math.max(peakOpen, open);
    }

    static int observe(ServerLevel world, ServerPlayer observer, Zombie mob, BlockPos site, long age, int calls) {
        var at = mob.blockPosition();
        require(!mob.isNoAi() && !mob.isPassenger() && !mob.isInvulnerable() && !mob.fireImmune(),
                "AI or vulnerability changed");
        require(!mob.isOnFire() && mob.getRemainingFireTicks() <= 0 && mob.getHealth() == mob.getMaxHealth(),
                "health=" + mob.getHealth() + " fire=" + mob.getRemainingFireTicks() + " at=" + at);
        require(mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && !mob.isInWaterRainOrBubble() && !mob.isInLava(),
                "equipment or fluid at=" + at);
        require(at.getY() == site.getY(), "height at=" + at + " floor=" + world.getBlockState(at.below()));
        require(world.canSeeSky(at) && world.getMaxLocalRawBrightness(at) == 15,
                "sun at=" + at + " sky=" + world.canSeeSky(at) + " light=" + world.getMaxLocalRawBrightness(at));
        long now = world.getGameTime();
        if (civilian == null) {
            if (age < 2 || (!mob.onGround() && age < 5)) return 0;
            var point = mob.onGround() && at.equals(site) && mob.getTarget() == null ? endpoint(world, mob, site, observer) : null;
            if (point == null) {
                LogUtils.getLogger().info("AF_CITY NO_LANE site={} grounded={} target={}", site, mob.onGround(),
                        mob.getTarget() != null);
                return -1;
            }
            population(world, observer, mob);
            civilian = EntityType.VILLAGER.create(world);
            require(civilian != null && !civilian.isInvulnerable() && !civilian.isBaby(), "invalid witness");
            civilian.setNoAi(true);
            civilian.setSilent(true);
            civilian.moveTo(point.getX() + 0.5, point.getY(), point.getZ() + 0.5, 0, 0);
            require(world.addFreshEntity(civilian) && mob.hasLineOfSight(civilian) && mob.getTarget() == null,
                    "invalid introduction");
            anchor = civilian.position();
            view = observer.position();
            initial = mob.distanceTo(civilian);
            speed = mob.getAttributeValue(Attributes.MOVEMENT_SPEED);
            require(initial >= 9.9 && speed > 0, "invalid pursuit distance or speed");
            start = now;
            callsAtStart = calls;
            LogUtils.getLogger().info("AF_CITY LANE zombie={} civilian={} site={} floor={} target={} gap={} speed={}",
                    mob.getUUID(), civilian.getUUID(), site, world.getBlockState(site.below()), point, initial, speed);
        } else {
            require(now == lastTick + 1 && mob.tickCount == lastAge + 1 && previous.distanceTo(mob.position()) < 0.8
                    && mob.getAttributeValue(Attributes.MOVEMENT_SPEED) == speed, "movement discontinuity");
            require(civilian.isAlive() && world.getEntity(civilian.getUUID()) == civilian
                    && civilian.position().distanceToSqr(anchor) < 1.0E-6 && observer.position().distanceToSqr(view) < 1.0E-6,
                    "observer or civilian moved");
            population(world, observer, mob);
            double gap = mob.distanceTo(civilian);
            if (mob.getTarget() == civilian && acquired == 0) {
                acquired = now;
                atLock = gap;
                LogUtils.getLogger().info("AF_CITY LOCK zombie={} civilian={} delay={} distance={}",
                        mob.getUUID(), civilian.getUUID(), now - start, gap);
            }
            if (acquired == 0) {
                require(mob.getTarget() == null && now - start <= 160, "no spontaneous lock");
            } else {
                require(mob.getTarget() == civilian && now - acquired <= 300, "lost target or stalled");
                var path = mob.getNavigation().getPath();
                boolean moving = mob.isAggressive() && path != null && !path.isDone()
                        && path.getTarget().distManhattan(civilian.blockPosition()) <= 1;
                if (CityBend.ACTIVE) CityBend.measure(world, mob, previous, moving, now == acquired);
                if (moving) following++;
                if (moving && tracking && lastGap - gap > 0.02) {
                    closing++;
                    trackedGain += lastGap - gap;
                }
                tracking = moving;
                if (gap <= 3.0) {
                    if (CityBend.ACTIVE) CityBend.verify(mob);
                    require(atLock - gap >= 6 && initial - gap >= 6 && closing >= 20 && trackedGain >= 5
                            && calls > callsAtStart && civilian.getHealth() == civilian.getMaxHealth(), "weak approach");
                    LogUtils.getLogger().info("AF_CITY APPROACH zombie={} civilian={} from={} to={} ticks={} nav={} closing={} gain={}",
                            mob.getUUID(), civilian.getUUID(), atLock, gap, now - acquired, following, closing, trackedGain);
                    LogUtils.getLogger().info("AF_CITY PURSUIT_SAFE ticks={} calls={} health={} nearbyMax={} openMax={} end={}",
                            now - start, calls - callsAtStart, mob.getHealth(), peakNearby, peakOpen, at);
                    return 1;
                }
            }
        }
        previous = mob.position();
        lastTick = now;
        lastAge = mob.tickCount;
        lastGap = mob.distanceTo(civilian);
        return 0;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_CITY PURSUIT_ERROR " + reason);
    }
}
