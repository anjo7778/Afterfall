package dev.afterfall;

import java.lang.ref.WeakReference;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/**
 * A proposal, compiled for GuardLossCheck only. A guard that turns into a zombie drops what is in its main hand, if it would
 * certainly drop it on death. GuardHandover marks a gun from a player that way. The sword Afterfall issues is not marked.
 *
 * <p>Runs next to GuardReplaced, which drops the other hand only and stays unchanged. Both recognize turning in the same way,
 * and neither depends on which one runs first.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardGunDrop {
    private static WeakReference<Responder> turning = new WeakReference<>(null);
    private static long since;

    private GuardGunDrop() {}

    /** Also when another mod refuses the zombie. The guard only drops anything if it is removed all the same. */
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
                || guard.getHealth() <= 0 || !lastSecond(guard)
                || !guard.getPersistentData().contains(GuardGoal.GUARD, Tag.TAG_COMPOUND) || !marked(guard)) return;
        guard.spawnAtLocation(guard.getItemBySlot(EquipmentSlot.MAINHAND).copyAndClear());
    }

    /** Minecraft keeps the drop chance to itself, but saves it. Above 1 it always drops, and undamaged. */
    private static boolean marked(Responder guard) {
        var tag = new CompoundTag();
        guard.addAdditionalSaveData(tag);
        return tag.getList("HandDropChances", Tag.TAG_FLOAT).getFloat(EquipmentSlot.MAINHAND.getIndex()) > 1;
    }

    private static boolean lastSecond(Responder guard) {
        return Infection.remaining(guard) == 1 && Infection.reserve(guard) <= 0;
    }
}
