package dev.afterfall;

import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Loaded companions use the original friendship identity. No hire, settlement, squad or spawn action. */
final class FriendEscort {
    private static final String NEXT_HIT = "afterfall:friend_next_hit";
    private static final int RANGE = 8;
    private static final int COOLDOWN = 20;
    private static final float DAMAGE = 3.0F;

    private FriendEscort() {}

    private static final class EscortWalk extends WalkTarget {
        EscortWalk(LivingEntity target, int stop) { super(target, 0.85F, stop); }
    }

    enum Action { FREE, FOLLOW, INTERCEPT, GUARD, HIT }

    static Action decide(double ownerDistanceSq, boolean threat, boolean inReach, long now, long nextHit) {
        if (ownerDistanceSq > RANGE * RANGE) return Action.FOLLOW;
        if (!threat) return ownerDistanceSq > 9 ? Action.FOLLOW : Action.FREE;
        if (!inReach) return Action.INTERCEPT;
        return now >= nextHit ? Action.HIT : Action.GUARD;
    }

    static boolean onDuty(SettlementData data, UUID friend, UUID player) {
        var site = data.memberHome(friend);
        if (site == null) return false;
        if (site.kind() != SettlementRoster.Owner.PLAYER || !site.owner().equals(player)) return true;
        var office = data.governors.office(site);
        return (office != null && office.citizen().equals(friend))
                || (data.assigned(site) && data.depot(site).worker().orElseThrow().equals(friend));
    }

    static void tick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Villager friend) || friend.getType() != EntityType.VILLAGER
                || friend.tickCount % 5 != 0 || !friend.hasCustomName()
                || !(friend.level() instanceof ServerLevel level) || !StartingFriends.enabled(level.getServer())) return;
        var tag = friend.getPersistentData();
        if (!tag.hasUUID(StartingFriends.OWNER)) return;
        var owner = tag.getUUID(StartingFriends.OWNER);
        if (!(level.getPlayerByUUID(owner) instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()
                || !level.getServer().isSingleplayerOwner(player.getGameProfile()) || !friend.isAlive()
                || friend.isBaby() || friend.isNoAi() || friend.isTrading() || friend.isPassenger()
                || friend.isVehicle() || friend.isLeashed() || friend.isInWall() || Infection.offDuty(friend)) {
            release(friend);
            return;
        }
        var data = SettlementData.get(level.getServer()).orElse(null);
        if (data == null || onDuty(data, friend.getUUID(), owner)) {
            release(friend);
            return;
        }
        double distance = friend.distanceToSqr(player);
        // Use the responder whitelist and line of sight. Never inherit an arbitrary target from the player.
        Zombie zombie = distance <= RANGE * RANGE ? LocalResponders.threat(level, friend, RANGE, player.blockPosition()) : null;
        if (zombie != null && (zombie.isAlliedTo(player) || zombie.isAlliedTo(friend)
                || zombie.distanceToSqr(player) > RANGE * RANGE)) zombie = null;
        long now = level.getGameTime();
        var action = decide(distance, zombie != null, zombie != null && friend.isWithinMeleeAttackRange(zombie),
                now, tag.getLong(NEXT_HIT));
        if (action == Action.FREE) {
            release(friend);
            return;
        }
        if (friend.isSleeping()) friend.stopSleeping();
        LivingEntity target = action == Action.FOLLOW ? player : zombie;
        friend.getLookControl().setLookAt(target, 30, 30);
        if (action == Action.FOLLOW || action == Action.INTERCEPT) {
            int stop = action == Action.FOLLOW ? 2 : 0;
            friend.getBrain().setMemoryWithExpiry(MemoryModuleType.WALK_TARGET,
                    new EscortWalk(target, stop), 10L);
            return;
        }
        // A civilian lacks the normal attack-damage attribute. Use a fixed melee hit through normal damage hooks.
        friend.getNavigation().stop();
        friend.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        if (action == Action.HIT) {
            tag.putLong(NEXT_HIT, now + COOLDOWN);
            friend.swing(InteractionHand.MAIN_HAND, true);
            zombie.hurt(friend.damageSources().mobAttack(friend), DAMAGE);
        }
    }

    private static void release(Villager friend) {
        var brain = friend.getBrain();
        var walk = brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        if (walk instanceof EscortWalk) {
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            friend.getNavigation().stop();
        }
    }
}
