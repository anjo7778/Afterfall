package dev.afterfall;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** A short-lived view of loaded responders. Menu queries never issue orders or spend stock. */
final class LocalResponders {
    private static final int CANDIDATES = 4;
    private static final int THREATS = 8;
    private static final int DANGER_RANGE = 8;

    record Patrol(IronGolem guard, Zombie target) {
        boolean intercept() {
            guard.setTarget(target);
            return guard.getTarget() == target;
        }
    }

    private LocalResponders() {}

    static boolean available(Villager person) {
        return person.isAlive() && !person.isBaby() && !person.isSleeping() && !person.isTrading()
                && !CivilianAlerts.inDanger(person) && !Infection.offDuty(person);
    }

    // A new threat can be present before the next vanilla brain sensor update.
    // Only run on interaction, never on every villager tick.
    static boolean safe(ServerLevel level, Villager person) {
        if (!available(person)) return false;
        var nearby = new ArrayList<Zombie>(THREATS);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), person.getBoundingBox().inflate(DANGER_RANGE),
                z -> z.isAlive() && !z.isNoAi() && z.distanceToSqr(person) <= DANGER_RANGE * DANGER_RANGE,
                nearby, THREATS);
        for (Zombie zombie : nearby) {
            if (person.hasLineOfSight(zombie)) return false;
        }
        // A crowded doorway can hide a ninth attacker. Wait until the area clears.
        return nearby.size() < THREATS;
    }

    static Villager staff(ServerLevel level, BlockPos bell, boolean medical) {
        var center = Vec3.atCenterOf(bell);
        var candidates = new ArrayList<Villager>(CANDIDATES);
        level.getEntities(EntityType.VILLAGER, new AABB(bell).inflate(16),
                person -> person.distanceToSqr(center) <= 256 && available(person)
                        && (person.getVillagerData().getProfession() == VillagerProfession.CLERIC) == medical,
                candidates, CANDIDATES);
        for (Villager person : candidates) {
            if (safe(level, person)) return person;
        }
        return null;
    }

    static Patrol patrol(ServerLevel level, BlockPos bell) {
        var area = new AABB(bell).inflate(16);
        var center = Vec3.atCenterOf(bell);
        var guards = new ArrayList<IronGolem>(CANDIDATES);
        level.getEntities(EntityType.IRON_GOLEM, area, guard -> guard.isAlive() && !guard.isNoAi()
                && !guard.isPlayerCreated() && guard.getTarget() == null && guard.distanceToSqr(center) <= 256,
                guards, CANDIDATES);
        if (guards.isEmpty()) return null;
        var infected = new ArrayList<Zombie>(THREATS);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), area,
                mob -> mob.isAlive() && mob.distanceToSqr(center) <= 256
                        && (mob.getType() == EntityType.ZOMBIE || mob.getType() == EntityType.HUSK
                        || mob.getType() == EntityType.DROWNED || mob.getType() == EntityType.ZOMBIE_VILLAGER),
                infected, THREATS);
        for (IronGolem guard : guards) {
            Zombie nearest = null;
            double best = 256;
            for (Zombie mob : infected) {
                double distance = guard.distanceToSqr(mob);
                if (distance <= best && guard.canAttack(mob) && guard.hasLineOfSight(mob)) {
                    nearest = mob;
                    best = distance;
                }
            }
            if (nearest != null) return new Patrol(guard, nearest);
        }
        return null;
    }
}
