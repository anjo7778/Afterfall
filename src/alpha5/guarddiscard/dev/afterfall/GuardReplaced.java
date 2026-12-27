package dev.afterfall;

import java.lang.ref.WeakReference;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/**
 * Takes the place of GuardTurned, never together with it. That one takes every removal in the last second of an infection
 * for a guard turning. A mod that picks a guard up and keeps its data would then double the rounds.
 *
 * <p>Minecraft adds the zombie at the guard's exact position and removes the guard in the same call. Only a guard whose
 * zombie has just appeared drops its rounds and is forgotten by its depot.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardReplaced {
    private static WeakReference<Responder> turning = new WeakReference<>(null);
    private static long since;

    private GuardReplaced() {}

    /** Also when another mod refuses the zombie, because the guard is removed all the same. */
    @SubscribeEvent(receiveCanceled = true)
    public static void joined(EntityJoinLevelEvent event) {
        var zombie = event.getEntity();
        if (event.loadedFromDisk() || zombie.getType() != EntityType.ZOMBIE
                || !(event.getLevel() instanceof ServerLevel level)) return;
        for (var guard : level.getEntitiesOfClass(Responder.class, zombie.getBoundingBox(),
                person -> lastSecond(person) && person.position().equals(zombie.position()))) {
            turning = new WeakReference<>(guard);
            since = level.getGameTime();
        }
    }

    @SubscribeEvent
    public static void left(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Responder guard)
                || guard != turning.get()) return;
        turning.clear();
        if (since != level.getGameTime() || guard.getRemovalReason() != Entity.RemovalReason.DISCARDED
                || guard.getHealth() <= 0 || !lastSecond(guard)) return;
        var goal = GuardGoal.attach(guard);
        if (goal == null) return;
        goal.died();
        guard.spawnAtLocation(guard.getItemBySlot(EquipmentSlot.OFFHAND).copyAndClear());
    }

    /** Infection leaves the last second on the timer when it replaces someone. */
    private static boolean lastSecond(Responder guard) {
        return Infection.remaining(guard) == 1 && Infection.reserve(guard) <= 0;
    }
}
