package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

/** Extra ground, access and sunlight checks for a fresh CityNoon arrival. No navigation goals. */
public final class CityStreet {
    static final boolean ACTIVE = Boolean.getBoolean("afterfall.cityStreet");
    // Public ZCT seed 3770. Position the initial observer outside the shop, before any login.
    static final BlockPos STREET = new BlockPos(3188, 68, -1901);
    private static final BlockPos SHOP_VIEW = new BlockPos(3184, 69, -1935);
    private static Zombie subject;
    private static BlockPos site;
    private static int before, openBefore, bright, lastAge, protectedCalls, exposedCalls;
    private static long lastTick, unprotectedAt;

    static void describe(ServerLevel world, ServerPlayer player) {
        var at = player.blockPosition();
        LogUtils.getLogger().info("AF_CITY VIEW actual={} floor={} sky={} landing={} dry={}", at,
                world.getBlockState(at.below()), world.canSeeSky(at), STREET, world.getFluidState(at).isEmpty());
    }

    static boolean candidate(ServerLevel world, ServerPlayer observer, Zombie mob) {
        // Final cap recheck after initialization, immediately before the world admits the entity.
        require(new DaylightAdmission(world, observer.getBoundingBox()).available(), "late cap");
        var local = world.getEntitiesOfClass(Zombie.class, observer.getBoundingBox().inflate(64, 32, 64), Zombie::isAlive);
        before = local.size();
        openBefore = (int) local.stream().filter(z -> world.canSeeSky(z.blockPosition())).count();
        require(!local.contains(mob) && before < 24 && openBefore < 6, "unexpected population");
        if (mob.isBaby() || mob.isPassenger() || !mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                || mob.isInvulnerable() || mob.fireImmune() || mob.isNoAi()) {
            LogUtils.getLogger().info("AF_CITY EXCLUDED unsuitable adult control at={}", mob.blockPosition());
            return false;
        }
        if (CityPursuit.ACTIVE) LogUtils.getLogger().info("AF_CITY PRECAP uuid={} nearby={} open={}",
                mob.getUUID(), before, openBefore);
        site = mob.blockPosition().immutable();
        subject = mob;
        bright = protectedCalls = exposedCalls = 0;
        unprotectedAt = 0;
        return true;
    }

    public static boolean protect(Zombie zombie) {
        if (!ACTIVE || zombie != subject || !(zombie.level() instanceof ServerLevel)
                || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return false;
        if (unprotectedAt != 0) {
            exposedCalls++;
            return false;
        }
        protectedCalls++;
        return true;
    }

    // A read-only walking query with an expanded search budget. Never move the observer or order pursuit.
    private static int walk(ServerLevel world, BlockPos target) {
        var low = new BlockPos(Math.min(site.getX(), target.getX()) - 20, site.getY() - 8,
                Math.min(site.getZ(), target.getZ()) - 20);
        var high = new BlockPos(Math.max(site.getX(), target.getX()) + 20, site.getY() + 8,
                Math.max(site.getZ(), target.getZ()) + 20);
        if (!world.hasChunksAt(low, high)) return -1;
        var path = new PathFinder(new WalkNodeEvaluator(), 4096).findPath(
                new PathNavigationRegion(world, low, high), subject, Set.of(target), 112.0F, 1, 1.0F);
        if (path == null || path.getNodeCount() == 0) return -2;
        var start = path.getNodePos(0);
        var end = path.getNodePos(path.getNodeCount() - 1);
        LogUtils.getLogger().info("AF_CITY PATH site={} start={} last={} target={} nodes={} reach={} gap={}",
                site, start, end, target, path.getNodeCount(), path.canReach(), end.distManhattan(target));
        if (!path.canReach()) return -5;
        if (path.getNodeCount() < 2 || !start.equals(site)) return -6;
        if (end.distManhattan(target) > 1) return -7;
        for (int i = 0; i < path.getNodeCount(); i++) {
            var at = path.getNodePos(i);
            if (Math.abs(at.getY() - site.getY()) > 2 || !world.hasChunkAt(at)
                    || !world.getFluidState(at).isEmpty() || !world.getFluidState(at.above()).isEmpty()) return -3;
        }
        return path.getNodeCount();
    }

    // A negative result releases an inaccessible candidate without deleting it or changing its AI.
    static int observe(ServerLevel world, ServerPlayer observer, long age) {
        if (CityPursuit.ACTIVE) {
            int result = CityPursuit.observe(world, observer, subject, site, age, protectedCalls);
            if (result < 0) subject = null;
            return result;
        }
        require(subject.blockPosition().equals(site) && !subject.isNoAi() && !subject.isPassenger()
                && subject.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && !subject.fireImmune()
                && !subject.isInvulnerable() && !subject.isInWaterRainOrBubble() && !subject.isInLava()
                && world.canSeeSky(site) && world.getMaxLocalRawBrightness(site) == 15
                && world.getBrightness(LightLayer.BLOCK, site) == 0 && !world.getBlockState(site).is(Blocks.FIRE)
                && world.getFluidState(site).isEmpty(), "exposure changed");
        if (bright == 0) {
            if (age < 2 || (!subject.onGround() && age < 5)) return 0;
            var target = observer.blockPosition();
            require(target.closerThan(STREET, 12) && world.canSeeSky(target) && observer.onGround()
                    && world.getFluidState(target).isEmpty() && Math.abs(target.getY() - STREET.getY()) <= 1,
                    "observer outside open street");
            int nodes = subject.onGround() ? walk(world, target) : -4;
            if (subject.onGround()) {
                int shopNodes = walk(world, SHOP_VIEW);
                LogUtils.getLogger().info("AF_CITY ACCESS street={} previousShopPoint={}", nodes, shopNodes);
            }
            if (nodes < 2) {
                LogUtils.getLogger().info("AF_CITY UNREACHABLE at={} result={}", site, nodes);
                subject = null;
                return -1;
            }
            var local = world.getEntitiesOfClass(Zombie.class, observer.getBoundingBox().inflate(64, 32, 64), Zombie::isAlive);
            long outside = local.stream().filter(z -> world.canSeeSky(z.blockPosition())).count();
            require(local.contains(subject) && local.size() <= 24 && outside <= 6, "cap exceeded");
            LogUtils.getLogger().info("AF_CITY STREET uuid={} site={} floor={} observer={} nodes={} nearby={}->{} open={}->{}",
                    subject.getUUID(), site, world.getBlockState(site.below()), observer.blockPosition(), nodes,
                    before, local.size(), openBefore, outside);
            // Only after the actual addition and path query, keep this individual in direct sun.
            subject.setPersistenceRequired();
            subject.setCanPickUpLoot(false);
            subject.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
            protectedCalls = 0;
        } else {
            require(world.getGameTime() == lastTick + 1 && subject.tickCount == lastAge + 1,
                    "interrupted observation");
        }
        lastTick = world.getGameTime();
        lastAge = subject.tickCount;
        if (unprotectedAt == 0) {
            require(!subject.isOnFire() && subject.getRemainingFireTicks() <= 0
                    && subject.getHealth() == subject.getMaxHealth(), "solar damage during protection");
            if (++bright == 210) {
                require(protectedCalls > 0, "sunlight hook inactive");
                LogUtils.getLogger().info("AF_CITY SAFE ticks=210 uuid={} dayTime={} calls={} health={}",
                        subject.getUUID(), world.getDayTime(), protectedCalls, subject.getHealth());
                unprotectedAt = lastTick;
            }
            return 0;
        }
        long delay = lastTick - unprotectedAt;
        require(delay <= 500, "missing daylight control");
        if (!subject.isOnFire()) return 0;
        require(exposedCalls > 0 && subject.getRemainingFireTicks() >= 159, "unexpected ignition");
        LogUtils.getLogger().info("AF_CITY CONTROL uuid={} delay={} calls={} fire={}",
                subject.getUUID(), delay, exposedCalls, subject.getRemainingFireTicks());
        return 1;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_CITY STREET_ERROR " + reason);
    }
}
