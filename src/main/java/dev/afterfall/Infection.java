package dev.afterfall;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.AbstractVillager;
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

    private static final Set<AbstractVillager> turning = new HashSet<>();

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
        if (patient instanceof AbstractVillager source && (source instanceof Responder || source instanceof Villager)
                && source.level() instanceof ServerLevel level) {
            turn(source, level);
        } else if (patient instanceof Player player) {
            player.hurt(player.damageSources().magic(), player.getMaxHealth() + player.getAbsorptionAmount());
        }
    }

    private static boolean canTurn(AbstractVillager source, ServerLevel level) {
        return source.isAlive() && source.isAddedToLevel() && source.level() == level
                && level.getEntity(source.getUUID()) == source && civilian(source)
                && remaining(source) == 1 && offDuty(source);
    }

    private static void turn(AbstractVillager source, ServerLevel level) {
        // Mob.convertTo can discard the source even when a join listener rejects the replacement.
        if (!canTurn(source, level) || !turning.add(source)) return;
        try {
            EntityType<? extends Zombie> outcome = source instanceof Villager
                    ? EntityType.ZOMBIE_VILLAGER : EntityType.ZOMBIE;
            int[] delay = {0};
            boolean allowed = EventHooks.canLivingConvert(source, outcome, ticks -> delay[0] = ticks);
            // A listener may have treated or removed the patient before a replacement exists.
            if (!canTurn(source, level)) return;
            if (!allowed) {
                // The event uses ticks. Retain the last second on a plain veto, never cure or overflow.
                if (delay[0] > 0) source.getPersistentData().putInt(ACTIVE,
                        Math.min(ONSET, Math.ceilDiv(delay[0], 20)));
                return;
            }
            var district = source instanceof Responder staff ? staff.district()
                    : District.at(source.getBlockX(), source.getBlockZ());
            Zombie turned = outcome.create(level);
            if (turned == null) return;
            turned.copyPosition(source);
            turned.setBaby(source.isBaby());
            turned.setNoAi(source.isNoAi());
            turned.setCustomName(source.getCustomName());
            turned.setCustomNameVisible(source.isCustomNameVisible());
            turned.setInvulnerable(source.isInvulnerable());
            if (source.isPersistenceRequired()) turned.setPersistenceRequired();
            if (!level.addFreshEntity(turned)) return;
            if (!turned.isAddedToLevel() || !turned.isAlive() || !canTurn(source, level)) {
                turned.discard();
                return;
            }
            // Only a committed civilian replacement takes equipment. Responders retain it for Post.
            if (source instanceof Villager villager && turned instanceof ZombieVillager patient) {
                transfer(villager, patient);
            }
            var vehicle = source.getVehicle();
            if (vehicle != null) {
                source.stopRiding();
                turned.startRiding(vehicle, true);
            }
            source.discard();
            if (level.dimension() == Level.OVERWORLD) RegionalOutbreak.get(level).recordLoss(district);
            EventHooks.onLivingConvert(source, turned);
        } finally {
            turning.remove(source);
        }
    }

    private static void transfer(Villager source, ZombieVillager turned) {
        turned.setVillagerData(source.getVillagerData());
        turned.setTradeOffers(source.getOffers().copy());
        turned.setGossips(source.getGossips().store(NbtOps.INSTANCE));
        turned.setVillagerXp(source.getVillagerXp());
        turned.setCanPickUpLoot(source.canPickUpLoot());
        // Mob's drop-chance getter is protected. Read only its saved probabilities before moving stacks.
        CompoundTag data = null;
        for (var slot : EquipmentSlot.values()) {
            var stack = source.getItemBySlot(slot);
            if (stack.isEmpty()) continue;
            if (data == null) data = source.saveWithoutId(new CompoundTag());
            turned.setItemSlot(slot, stack.copyAndClear());
            if (slot == EquipmentSlot.BODY) {
                if (data.contains("body_armor_drop_chance", Tag.TAG_FLOAT)) {
                    turned.setDropChance(slot, data.getFloat("body_armor_drop_chance"));
                }
            } else {
                var key = slot.getType() == EquipmentSlot.Type.HAND ? "HandDropChances" : "ArmorDropChances";
                var chances = data.getList(key, Tag.TAG_FLOAT);
                if (slot.getIndex() < chances.size()) turned.setDropChance(slot, chances.getFloat(slot.getIndex()));
            }
        }
    }
}
