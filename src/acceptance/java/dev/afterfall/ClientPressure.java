package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;

/** Hold a prepared defensive position with the equipment left after both individual fights. */
final class ClientPressure {
    private final List<Husk> group = new ArrayList<>();
    private final Set<Husk> attackers = new HashSet<>();
    private final Direction front;
    private final int start;
    private final float health;
    private int beforeHits;
    private int beforeWear;
    private final int swordWear;
    private int events;
    private int contact;
    private int firstHit = -1;
    private int lastHit;
    private int maxGap;

    ClientPressure(ServerPlayer player) {
        start = player.tickCount;
        health = player.getHealth();
        beforeHits = hits(player);
        beforeWear = player.getOffhandItem().getDamageValue();
        swordWear = player.getMainHandItem().getDamageValue();
        front = prepare(player);
    }

    void input(Minecraft client) {
        if (client.player == null) return;
        client.options.keyUse.setDown(true);
        client.player.setYRot(front.toYRot());
        client.player.setXRot(0);
    }

    void block(LivingShieldBlockEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !event.getOriginalBlock()
                || !event.getBlocked() || event.getBlockedDamage() <= 0) return;
        if (event.getDamageSource().getDirectEntity() instanceof Husk mob && group.contains(mob)) {
            require(mob.getTarget() == player, "block without a live attacker");
            attackers.add(mob);
            if (firstHit < 0) firstHit = player.tickCount;
            else maxGap = Math.max(maxGap, player.tickCount - lastHit);
            lastHit = player.tickCount;
            events++;
        }
    }

    boolean check(ServerPlayer player) {
        int elapsed = player.tickCount - start;
        require(player.isAlive() && elapsed < 460 && player.getHealth() == health
                && Wounds.remaining(player) == 0 && Infection.remaining(player) == 0, "timeout or injury");
        var shield = player.getOffhandItem();
        require(shield.is(Items.SHIELD) && player.getMainHandItem().is(Items.IRON_SWORD)
                && player.getMainHandItem().getDamageValue() == swordWear, "equipment changed or sword used");
        if (group.isEmpty()) {
            if (elapsed < 10 || !player.isBlocking() || player.getDirection() != front) return false;
            var level = player.serverLevel();
            for (int i = -1; i <= 1; i++) {
                var pos = player.blockPosition().relative(front, 7).relative(front.getClockWise(), i);
                var mob = EntityType.HUSK.create(level);
                mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                require(level.noCollision(mob) && level.addFreshEntity(mob), "invalid approach");
                group.add(mob);
            }
            return false;
        }
        int close = 0;
        for (var mob : group) {
            require(mob.isAlive(), "attacker died");
            if (mob.getTarget() == player && mob.distanceToSqr(player) <= 16) close++;
        }
        // Events fire before the end-of-tick proximity check. Discard the entire streak on a break,
        // including impacts from this tick. Sample the shield again before counting the next streak.
        if (close != group.size() || !player.isBlocking()) {
            contact = events = maxGap = 0;
            firstHit = -1;
            attackers.clear();
            beforeHits = hits(player);
            beforeWear = shield.getDamageValue();
            return false;
        }
        contact++;
        int impacts = hits(player) - beforeHits;
        int wear = shield.getDamageValue() - beforeWear;
        if (elapsed % 60 == 0) LogUtils.getLogger().info(
                "AF_PRESSURE ticks={} close={} contact={} attackers={} events={} hits={} wear={}",
                elapsed, close, contact, attackers.size(), events, impacts, wear);
        if (contact < 160 || attackers.size() < 2 || events < 12 || lastHit - firstHit < 140) return false;
        require(maxGap <= 40, "more than two seconds between attacks: " + maxGap);
        require(impacts == events && wear > 0, "shield events disagree with use or durability");
        LogUtils.getLogger().info(
                "AF_PRESSURE PASS husks=3 contact={} attackers={} hits={} span={} maxGap={} shieldWear={} health={} ticks={}",
                contact, attackers.size(), impacts, lastHit - firstHit, maxGap, wear, player.getHealth(), elapsed);
        group.forEach(Husk::discard);
        return true;
    }

    private static Direction prepare(ServerPlayer player) {
        var level = player.serverLevel();
        BlockPos base = player.blockPosition();
        // Pick an empty lane away from the retained supply chest. Leave the front three blocks wide.
        lane: for (var face : Direction.Plane.HORIZONTAL) {
            var side = face.getClockWise();
            for (int d = 1; d <= 8; d++) {
                for (int offset = -1; offset <= 1; offset++) {
                    var pos = base.relative(face, d).relative(side, offset);
                    if (!level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())) continue lane;
                }
            }
            for (int d = -1; d <= 8; d++) {
                for (int offset = -2; offset <= 2; offset++) {
                    if (d == -1 || Math.abs(offset) == 2 || d == 0 && Math.abs(offset) == 1) {
                        var pos = base.relative(face, d).relative(side, offset);
                        if (level.isEmptyBlock(pos)) level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                        if (level.isEmptyBlock(pos.above())) level.setBlockAndUpdate(pos.above(), Blocks.STONE.defaultBlockState());
                    }
                }
            }
            return face;
        }
        throw new IllegalStateException("AF_PRESSURE no empty lane");
    }

    private static int hits(ServerPlayer player) {
        return player.getStats().getValue(Stats.ITEM_USED.get(Items.SHIELD));
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_PRESSURE " + reason);
    }
}
