package dev.afterfall;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server-owned, per-life timers in loaded seconds. A dose freezes the disease clock. */
final class Infection {
    static final int ONSET = 3600;
    static final int DOSE = 1800;
    private static final String ACTIVE = "afterfall:infection_seconds_v1";
    private static final String SUPPRESSED = "afterfall:suppression_seconds_v1";
    private static final String MESSAGE = "message.afterfall.infection.";
    private record Grab(int attacker, long until) {}
    private static final Map<LivingEntity, Grab> grabs = new WeakHashMap<>();

    private static final Set<Responder> turning = new HashSet<>();

    private Infection() {}

    static boolean enabled() {
        return AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.INFECTION.get()
                && !ModList.get().isLoaded("contagion");
    }

    static boolean civilian(LivingEntity person) {
        return person instanceof Villager || (person instanceof Responder && Responder.enabled());
    }

    static boolean offDuty(LivingEntity villager) {
        return enabled() && remaining(villager) > 0 && reserve(villager) <= 0;
    }

    static int remaining(LivingEntity patient) {
        return patient.getPersistentData().getInt(ACTIVE);
    }

    static int reserve(LivingEntity patient) {
        return patient.getPersistentData().getInt(SUPPRESSED);
    }

    static Component report(LivingEntity patient) {
        int seconds = remaining(patient);
        if (seconds <= 0) return Component.translatable(MESSAGE + "clear");
        int pause = reserve(patient);
        if (pause > 0) return Component.translatable(MESSAGE + "paused", pause, seconds);
        return Component.translatable(MESSAGE + "active", seconds);
    }

    static boolean suppress(LivingEntity patient) {
        if (!enabled() || !patient.isAlive() || remaining(patient) <= 0 || reserve(patient) > 0) return false;
        patient.getPersistentData().putInt(SUPPRESSED, DOSE);
        return true;
    }

    static void onDamage(LivingDamageEvent.Post event) {
        var victim = event.getEntity();
        if (!(victim instanceof Player || civilian(victim))
                || !(victim.level() instanceof ServerLevel level) || event.getNewDamage() <= 0
                || !(event.getSource().getDirectEntity() instanceof Zombie attacker)
                || !Wounds.isContactHit(event.getSource()) || !eligible(victim) || !enabled()) return;
        long now = level.getGameTime();
        Exposure kind;
        if (consumeGrab(victim, attacker)) {
            kind = Exposure.BITE;
        } else if (!grabs.containsKey(victim) && victim.getRandom().nextInt(4) == 0) {
            grab(victim, attacker, now);
            return;
        } else {
            kind = event.getNewDamage() >= 3 ? Exposure.DEEP_SCRATCH : Exposure.SCRATCH;
        }
        var slot = switch (victim.getRandom().nextInt(6)) {
            case 0 -> EquipmentSlot.HEAD;
            case 1 -> EquipmentSlot.FEET;
            case 2, 3 -> EquipmentSlot.LEGS;
            default -> EquipmentSlot.CHEST;
        };
        expose(victim, kind, slot, victim.getRandom().nextInt(100));
    }

    static void grab(LivingEntity victim, Zombie attacker, long now) {
        // The first live grip owns this short window. Other attackers can still scratch the victim.
        if (grabs.putIfAbsent(victim, new Grab(attacker.getId(), now + 60)) != null) return;
        victim.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 0));
        if (victim instanceof Player player) player.displayClientMessage(Component.translatable(MESSAGE + "grab"), true);
    }

    static boolean consumeGrab(LivingEntity victim, Zombie attacker) {
        var grab = grabs.get(victim);
        if (grab == null) return false;
        if (!inReach(victim, grab)) {
            grabs.remove(victim);
            return false;
        }
        if (grab.attacker() != attacker.getId()) return false;
        grabs.remove(victim);
        return true;
    }

    static void releaseBrokenGrabs(ServerTickEvent.Post event) {
        checkContact();
    }

    static void checkContact() {
        if (grabs.isEmpty()) return;
        if (!enabled()) {
            grabs.clear();
            return;
        }
        grabs.entrySet().removeIf(entry -> !inReach(entry.getKey(), entry.getValue()));
    }

    private static boolean inReach(LivingEntity victim, Grab grab) {
        if (victim == null || victim.isRemoved() || !eligible(victim)
                || !(victim.level() instanceof ServerLevel level) || level.getGameTime() > grab.until()) return false;
        return level.getEntity(grab.attacker()) instanceof Zombie attacker && attacker.isAlive()
                && attacker.distanceToSqr(victim) <= 9 && attacker.hasLineOfSight(victim);
    }

    // A close melee kill can splash a bleeding character. Ranged kills and bystanders are safe.
    static void onKill(LivingDeathEvent event) {
        if (!event.isCanceled() && event.getEntity() instanceof Zombie target
                && target.level() instanceof ServerLevel && event.getSource().getDirectEntity() instanceof Player player
                && Wounds.isContactHit(event.getSource()) && target.distanceToSqr(player) <= 4
                && enabled() && Wounds.remaining(player) > 0) {
            expose(player, Exposure.BLOOD, EquipmentSlot.HEAD, player.getRandom().nextInt(100));
        }
    }

    private static boolean eligible(LivingEntity victim) {
        return victim.isAlive() && !victim.isSpectator()
                && !(victim instanceof Player player && player.getAbilities().invulnerable);
    }

    static boolean expose(LivingEntity victim, Exposure kind, EquipmentSlot slot, int roll) {
        if (!enabled() || !eligible(victim) || remaining(victim) > 0) return false;
        var armor = victim.getItemBySlot(slot);
        // Unbreakable prevents further wear without removing coverage or repairing prior damage.
        int maximum = !armor.isEmpty() && armor.has(DataComponents.MAX_DAMAGE) && armor.has(DataComponents.DAMAGE)
                ? armor.getMaxDamage() : 0;
        int risk = kind.risk(maximum - armor.getDamageValue(), maximum);
        if (roll >= risk) return false;
        victim.getPersistentData().putInt(ACTIVE, ONSET);
        if (victim instanceof Player player) {
            String cause = kind.name().toLowerCase(java.util.Locale.ROOT);
            player.sendSystemMessage(Component.translatable(MESSAGE + "exposed", Component.translatable(MESSAGE + cause)));
        }
        return true;
    }

    static void tickVillager(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof LivingEntity person && person.tickCount % 20 == 0
                && civilian(person) && person.level() instanceof ServerLevel && enabled()) second(person);
    }

    static void second(LivingEntity patient) {
        if (!enabled() || !eligible(patient)) return;
        int left = remaining(patient);
        if (left <= 0) return;
        var data = patient.getPersistentData();
        int pause = reserve(patient);
        if (pause > 0) {
            if (pause == 1) data.remove(SUPPRESSED);
            else data.putInt(SUPPRESSED, pause - 1);
            if (patient instanceof Player player) {
                if (pause == 61) player.sendSystemMessage(report(player));
                if (pause == 1) player.sendSystemMessage(Component.translatable(MESSAGE + "resumed", left));
            }
            return;
        }
        if (left > 1) {
            data.putInt(ACTIVE, left - 1);
            if (patient instanceof Player player && (left == 601 || left == 61 || left == 11)) {
                player.sendSystemMessage(report(player));
            }
            return;
        }
        if (patient instanceof Villager villager) {
            turn(villager);
        } else if (patient instanceof Responder staff && staff.level() instanceof ServerLevel level) {
            turn(staff, level);
        } else if (patient instanceof Player player) {
            player.hurt(player.damageSources().magic(), player.getMaxHealth() + player.getAbsorptionAmount());
        }
    }

    private static void turn(Responder staff, ServerLevel level) {
        // Mob.convertTo discards the responder even if a join listener rejects the zombie.
        // Keep the original off duty at one second and allow a later retry after a veto.
        if (!staff.isAddedToLevel() || !turning.add(staff)) return;
        try {
            var district = staff.district();
            var turned = EntityType.ZOMBIE.create(level);
            if (turned == null) return;
            turned.copyPosition(staff);
            turned.setBaby(staff.isBaby());
            turned.setNoAi(staff.isNoAi());
            turned.setCustomName(staff.getCustomName());
            turned.setCustomNameVisible(staff.isCustomNameVisible());
            turned.setInvulnerable(staff.isInvulnerable());
            if (staff.isPersistenceRequired()) turned.setPersistenceRequired();
            // Responder equipment stays out of the new zombie's inventory.
            if (!level.addFreshEntity(turned)) return;
            if (!turned.isAddedToLevel() || !turned.isAlive() || !staff.isAlive()
                    || !staff.isAddedToLevel() || staff.level() != level || !offDuty(staff)) {
                turned.discard();
                return;
            }
            var vehicle = staff.getVehicle();
            if (vehicle != null) {
                staff.stopRiding();
                turned.startRiding(vehicle, true);
            }
            staff.discard();
            if (level.dimension() == Level.OVERWORLD) RegionalOutbreak.get(level).recordLoss(district);
            // Join can be vetoed or rolled back. Publish the exact pair only after successful replacement.
            EventHooks.onLivingConvert(staff, turned);
        } finally {
            turning.remove(staff);
        }
    }

    private static void turn(Villager villager) {
        if (!(villager.level() instanceof ServerLevel level)) return;
        var profession = villager.getVillagerData();
        var trades = villager.getOffers().copy();
        var gossip = villager.getGossips().store(NbtOps.INSTANCE);
        int experience = villager.getVillagerXp();
        var district = District.at(villager.getBlockX(), villager.getBlockZ());
        var turned = villager.convertTo(EntityType.ZOMBIE_VILLAGER, true);
        if (turned == null) return;
        turned.setVillagerData(profession);
        turned.setTradeOffers(trades);
        turned.setGossips(gossip);
        turned.setVillagerXp(experience);
        if (level.dimension() == Level.OVERWORLD) RegionalOutbreak.get(level).recordLoss(district);
    }
}
