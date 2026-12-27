package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.AbstractVillager;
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

    record Patrol(Mob guard, Zombie target) {
        boolean intercept() {
            if (guard instanceof Responder officer) return officer.acceptPatrol(target);
            guard.setTarget(target);
            return guard.getTarget() == target;
        }
    }

    private LocalResponders() {}

    static boolean provides(AbstractVillager person, boolean medical) {
        if (Responder.enabled()) {
            return person instanceof Responder staff && staff.role ==
                    (medical ? Responder.Role.MEDIC : Responder.Role.SOLDIER);
        }
        return person instanceof Villager villager &&
                (villager.getVillagerData().getProfession() == VillagerProfession.CLERIC) == medical;
    }

    static boolean available(AbstractVillager person) {
        if (!person.isAlive() || person.isBaby() || person.isSleeping() || person.isTrading()
                || Infection.offDuty(person)) return false;
        if (person instanceof Responder staff) return staff.onDuty() && staff.getTarget() == null && !staff.alerted();
        return person instanceof Villager villager && !CivilianAlerts.inDanger(villager);
    }

    static boolean safe(ServerLevel level, AbstractVillager person) {
        if (!available(person)) return false;
        var nearby = new ArrayList<Zombie>(THREATS);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), person.getBoundingBox().inflate(DANGER_RANGE),
                z -> z.isAlive() && !z.isNoAi() && z.distanceToSqr(person) <= DANGER_RANGE * DANGER_RANGE,
                nearby, THREATS);
        for (Zombie zombie : nearby) {
            if (person.hasLineOfSight(zombie)) return false;
        }
        return nearby.size() < THREATS;
    }

    static AbstractVillager staff(ServerLevel level, BlockPos bell, boolean medical) {
        var center = Vec3.atCenterOf(bell);
        var candidates = new ArrayList<AbstractVillager>(CANDIDATES);
        level.getEntities(EntityTypeTest.forClass(AbstractVillager.class), new AABB(bell).inflate(16),
                person -> person.distanceToSqr(center) <= 256 && provides(person, medical)
                        && (!(person instanceof Responder staff) || staff.assignedTo(bell)) && available(person),
                candidates, CANDIDATES);
        for (var person : candidates) if (safe(level, person)) return person;
        return null;
    }

    static Patrol patrol(ServerLevel level, BlockPos bell) {
        var area = new AABB(bell).inflate(16);
        var center = Vec3.atCenterOf(bell);
        var guards = new ArrayList<Mob>(CANDIDATES);
        if (Responder.enabled()) {
            var officers = new ArrayList<Responder>(CANDIDATES);
            level.getEntities(Responder.Role.POLICE.type.get(), area, officer -> officer.assignedTo(bell)
                    && officer.distanceToSqr(center) <= 256 && officer.onDuty() && officer.patrolIdle(),
                    officers, CANDIDATES);
            guards.addAll(officers);
        } else {
            var golems = new ArrayList<IronGolem>(CANDIDATES);
            level.getEntities(EntityType.IRON_GOLEM, area, guard -> guard.isAlive() && !guard.isNoAi()
                    && !guard.isPlayerCreated() && guard.getTarget() == null && guard.distanceToSqr(center) <= 256,
                    golems, CANDIDATES);
            guards.addAll(golems);
        }
        if (guards.isEmpty()) return null;
        var infected = nearby(level, area, center, 16);
        for (var guard : guards) {
            var target = closest(guard, infected, 16);
            if (target != null) return new Patrol(guard, target);
        }
        return null;
    }

    static Zombie threat(ServerLevel level, Mob guard, int range) {
        return closest(guard, nearby(level, guard.getBoundingBox().inflate(range), guard.position(), range), range);
    }

    static Zombie threat(ServerLevel level, Mob guard, int range, BlockPos anchor) {
        var center = Vec3.atCenterOf(anchor);
        return closest(guard, nearby(level, new AABB(anchor).inflate(range), center, range), range);
    }

    static boolean patrolThreat(Zombie mob) {
        return mob.isAlive() && (mob.getType() == EntityType.ZOMBIE || mob.getType() == EntityType.HUSK
                || mob.getType() == EntityType.DROWNED || mob.getType() == EntityType.ZOMBIE_VILLAGER);
    }

    private static List<Zombie> nearby(ServerLevel level, AABB area, Vec3 center, int range) {
        var infected = new ArrayList<Zombie>(THREATS);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), area,
                mob -> patrolThreat(mob) && mob.distanceToSqr(center) <= range * range,
                infected, THREATS);
        return infected;
    }

    private static Zombie closest(Mob guard, List<Zombie> infected, int range) {
        Zombie nearest = null;
        double best = range * range;
        for (Zombie mob : infected) {
            double distance = guard.distanceToSqr(mob);
            if (distance <= best && guard.canAttack(mob) && guard.hasLineOfSight(mob)) {
                nearest = mob;
                best = distance;
            }
        }
        return nearest;
    }
}
