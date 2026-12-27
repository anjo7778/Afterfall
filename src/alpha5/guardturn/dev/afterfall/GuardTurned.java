package dev.afterfall;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/**
 * A guard that turns into a zombie is replaced without dying, so {@link GuardTrial#died} never hears of it and the rounds
 * in its hand would vanish. They drop here instead, and the depot forgets the guard as after a death.
 *
 * <p>Separate from GuardTrial only because a waiting test still compiles that file. Move it there afterwards.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardTurned {
    private GuardTurned() {}

    @SubscribeEvent
    public static void left(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel) || !(event.getEntity() instanceof Responder guard)
                || guard.getRemovalReason() != Entity.RemovalReason.DISCARDED || guard.getHealth() <= 0
                // Infection leaves the last second on the timer when it replaces someone.
                || Infection.remaining(guard) != 1 || Infection.reserve(guard) > 0) return;
        var goal = GuardGoal.attach(guard);
        if (goal == null) return;
        goal.died();
        guard.spawnAtLocation(guard.getItemBySlot(EquipmentSlot.OFFHAND).copyAndClear());
    }
}
