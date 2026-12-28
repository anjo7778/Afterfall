package dev.afterfall;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

final class CivilianAlerts {
    static final int RANGE = 16;
    static final int MAX_LISTENERS = 12;
    private static final int WARNING_INTERVAL = 200;
    private static final int SHELTER_TICKS = 300;
    // Server thread only. A burst of damage cannot queue repeated warnings for one listener.
    private static final Map<LivingEntity, Long> lastWarning = new WeakHashMap<>();

    private CivilianAlerts() {}

    static void onDamage(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Survivor victim) || event.getNewDamage() <= 0
                || !(event.getSource().getDirectEntity() instanceof Zombie)
                || !(victim.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        warn(level, victim);
    }

    static void warn(ServerLevel level, Survivor victim) {
        long now = level.getGameTime();
        if (!victim.isAlive() || victim.isSilent() || !ready(victim, now)) return;

        var neighbors = new ArrayList<Survivor>(MAX_LISTENERS);
        level.getEntities(Population.HUMAN.get(), victim.getBoundingBox().inflate(RANGE),
                other -> other != victim && other.isAlive() && other.distanceToSqr(victim) <= RANGE * RANGE
                        && !inDanger(other), neighbors, MAX_LISTENERS);
        for (Survivor neighbor : neighbors) {
            // The survivor's shelter goal chooses a nearby bed.
            neighbor.getBrain().setMemoryWithExpiry(MemoryModuleType.HEARD_BELL_TIME, now, SHELTER_TICKS);
        }
        for (Player player : level.players()) {
            if (player.isAlive() && !player.isSpectator() && player.distanceToSqr(victim) > RANGE * RANGE
                    && player.distanceToSqr(victim) <= 4096 && victim.squad.belongs(player)
                    && (player.getMainHandItem().is(Afterfall.TERMINAL.get())
                    || player.getOffhandItem().is(Afterfall.TERMINAL.get())) && ready(player, now)) {
                player.sendSystemMessage(warning(victim).copy().append(" / " + victim.getBlockX() + ", " + victim.getBlockZ()));
            }
            if (player.isAlive() && !player.isSpectator() && player.distanceToSqr(victim) <= RANGE * RANGE
                    && ready(player, now)) {
                player.displayClientMessage(warning(victim), true);
            }
        }
    }

    static boolean ready(LivingEntity entity, long now) {
        Long last = lastWarning.get(entity);
        if (last != null && now >= last && now - last < WARNING_INTERVAL) return false;
        lastWarning.put(entity, now);
        return true;
    }

    static boolean inDanger(Survivor villager) {
        var brain = villager.getBrain();
        return villager.hiding || brain.hasMemoryValue(MemoryModuleType.HEARD_BELL_TIME);
    }

    private static Component warning(Survivor victim) {
        String key = victim.isBaby() ? "child"
                : victim.role() == Survivor.MEDIC ? "cleric" : "adult";
        return Component.translatable("message.afterfall.warning." + key, victim.getDisplayName());
    }
}
