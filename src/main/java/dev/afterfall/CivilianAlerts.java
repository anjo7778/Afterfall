package dev.afterfall;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

final class CivilianAlerts {
    static final int RANGE = 16;
    static final int MAX_LISTENERS = 12;
    static final int WARNING_INTERVAL = 200;
    static final int SHELTER_TICKS = 300;
    // Server thread only. A burst of damage cannot queue repeated warnings for one listener.
    private static final Map<LivingEntity, Long> lastWarning = new WeakHashMap<>();

    private CivilianAlerts() {}

    static void onDamage(LivingDamageEvent.Post event) {
        var victim = event.getEntity();
        if (!Infection.civilian(victim) || event.getNewDamage() <= 0
                || !(event.getSource().getDirectEntity() instanceof Zombie)
                // Thorns credits the wearer directly but is not a zombie attacking the caller.
                || event.getSource().is(DamageTypes.THORNS)
                || !(victim.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        warn(level, victim);
    }

    static void warn(ServerLevel level, LivingEntity victim) {
        long now = level.getGameTime();
        if (!victim.isAlive() || victim.isSilent() || !ready(victim, now)) return;

        var neighbors = new ArrayList<Villager>(MAX_LISTENERS);
        level.getEntities(EntityType.VILLAGER, victim.getBoundingBox().inflate(RANGE),
                other -> other != victim && other.isAlive() && other.distanceToSqr(victim) <= RANGE * RANGE
                        && !other.isTrading() && !inDanger(other), neighbors, MAX_LISTENERS);
        for (Villager neighbor : neighbors) {
            // Use vanilla shelter selection. Never assign a route or override an active panic.
            neighbor.getBrain().setMemoryWithExpiry(MemoryModuleType.HEARD_BELL_TIME, now, SHELTER_TICKS);
        }
        if (Responder.enabled()) {
            var staff = new ArrayList<Responder>(4);
            level.getEntities(EntityTypeTest.forClass(Responder.class), victim.getBoundingBox().inflate(RANGE),
                    r -> r.isAlive() && r.distanceToSqr(victim) <= RANGE * RANGE, staff, MAX_LISTENERS);
            for (var responder : staff) responder.alert(now + SHELTER_TICKS);
        }
        for (Player player : level.players()) {
            if (player.isAlive() && !player.isSpectator() && player.distanceToSqr(victim) <= RANGE * RANGE
                    && ready(player, now)) {
                // The status report covers the left half of the action bar on narrow HUDs.
                // Keep the warning in the local message list and leave bandage progress visible.
                player.sendSystemMessage(warning(victim).copy().withStyle(ChatFormatting.GOLD));
            }
        }
    }

    static boolean ready(LivingEntity entity, long now) {
        Long last = lastWarning.get(entity);
        if (last != null && now >= last && now - last < WARNING_INTERVAL) return false;
        lastWarning.put(entity, now);
        return true;
    }

    static boolean inDanger(Villager villager) {
        var brain = villager.getBrain();
        return brain.isActive(Activity.PANIC) || brain.isActive(Activity.HIDE)
                || brain.isActive(Activity.PRE_RAID) || brain.isActive(Activity.RAID)
                || brain.hasMemoryValue(MemoryModuleType.HEARD_BELL_TIME)
                || brain.hasMemoryValue(MemoryModuleType.NEAREST_HOSTILE)
                || brain.hasMemoryValue(MemoryModuleType.HURT_BY_ENTITY);
    }

    static Component warning(LivingEntity entity) {
        if (!(entity instanceof Villager victim)) {
            return Component.translatable("message.afterfall.warning.responder", entity.getDisplayName());
        }
        if (victim.isBaby()) return Component.translatable("message.afterfall.warning.child", victim.getDisplayName());
        if (LocalResponders.provides(victim, true) && victim.level() instanceof ServerLevel level
                && level.dimension() == Level.OVERWORLD) {
            return clinicWarning(victim, RegionalOutbreak.get(level), level.getSeed());
        }
        return Component.translatable("message.afterfall.warning.adult", victim.getDisplayName());
    }

    static Component clinicWarning(Villager victim, RegionalOutbreak data, long seed) {
        // A closed district still needs a distress call. Empty stock alone does not close the post.
        var district = District.at(victim.getBlockX(), victim.getBlockZ());
        String key = data.readable() && data.report(seed, district).stage() != District.Stage.OFFLINE
                ? "cleric" : "adult";
        return Component.translatable("message.afterfall.warning." + key, victim.getDisplayName());
    }
}
