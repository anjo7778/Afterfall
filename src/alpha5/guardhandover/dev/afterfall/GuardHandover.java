package dev.afterfall;

import com.tacz.guns.api.entity.IGunOperator;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/**
 * A proposal, compiled for GuardHandoverCheck only. The owner of a single-player world, without cheats, gives the gun in the
 * hand to a recruited soldier who has agreed, and assigns that soldier to a depot. Both happen or neither.
 *
 * <p>There is no command, menu or click for it, and nothing in the game calls it. How a player starts this, and how a soldier
 * is recruited and agrees, is not decided. The offer stands in for that and is written by the check.
 */
final class GuardHandover {
    enum Answer { DONE, NOT_OWNER, NOT_READY, ALREADY_ASSIGNED, NOT_AGREED, NOT_YOURS, TOO_FAR, BUSY, NO_DEPOT, NO_GUN }

    /** Test data of this proposal: which player the soldier agreed to serve. Used up by the handover. */
    private static final String OFFER = "AfterfallGuardOfferTest";
    /** As in GuardTrial, whose own assignment is for operators only. */
    private static final int RANGE = 12;
    private static final double REACH = 4;
    /** Test hook after every single write, {@link #WRITES} in total. */
    static Runnable afterWrite = () -> {};
    static final int WRITES = 5;

    private GuardHandover() {}

    static void offer(Responder guard, UUID recruiter) {
        var tag = new CompoundTag();
        tag.putUUID("recruiter", recruiter);
        guard.getPersistentData().put(OFFER, tag);
    }

    static void withdraw(Responder guard) {
        guard.getPersistentData().remove(OFFER);
    }

    static boolean offered(Responder guard) {
        return guard.getPersistentData().contains(OFFER, Tag.TAG_COMPOUND);
    }

    /** On the server thread, in one call. Any answer other than DONE has changed nothing. */
    static Answer handOver(ServerPlayer player, Responder guard, BlockPos depot) {
        // The same owner as for settling a depot: in the running game itself, and only while the world is closed to others.
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || !GuardRecovery.local(player)) return Answer.NOT_OWNER;
        if (!player.isAlive() || player.isSpectator() || player.isCreative() || guard.role != Responder.Role.SOLDIER
                || guard.isRemoved() || !guard.onDuty()) return Answer.NOT_READY;
        var data = guard.getPersistentData();
        // Before anything about the offer, so that no new offer can replace a gun that was already given.
        if (data.contains(GuardGoal.GUARD, Tag.TAG_COMPOUND)) return Answer.ALREADY_ASSIGNED;
        if (!offered(guard)) return Answer.NOT_AGREED;
        var offer = data.getCompound(OFFER).copy();
        if (!offer.hasUUID("recruiter") || !offer.getUUID("recruiter").equals(player.getUUID())) return Answer.NOT_YOURS;
        if (player.level() != guard.level() || player.distanceTo(guard) > REACH || !player.hasLineOfSight(guard)) return Answer.TOO_FAR;
        if (guard.getTarget() != null || player.isUsingItem() || player.containerMenu != player.inventoryMenu
                || IGunOperator.fromLivingEntity(player).getSynReloadState().getStateType().isReloading()) return Answer.BUSY;
        var level = player.serverLevel();
        if (!level.hasChunkAt(depot) || !(level.getBlockEntity(depot) instanceof BarrelBlockEntity barrel)
                || !guard.getRestrictCenter().closerThan(depot, RANGE)
                // Blocked by GuardHold. Only settling may end that.
                || GuardGoal.ledger(barrel).save().stream().anyMatch(entry -> entry.until() == Long.MAX_VALUE)) return Answer.NO_DEPOT;
        var gun = player.getMainHandItem().copy();
        if (gun.getCount() != 1) return Answer.NO_GUN;

        // The soldier's own weapon goes to the player in exchange. It needs no free slot, and nothing is destroyed.
        var own = guard.getMainHandItem().copy();
        boolean done = false;
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            afterWrite.run();
            guard.setItemSlot(EquipmentSlot.MAINHAND, gun.copy());
            // The adapter can only judge a gun in the soldier's hand.
            if (GuardWeapon.of(guard).isEmpty()) return Answer.NO_GUN;
            afterWrite.run();
            data.remove(OFFER);
            afterWrite.run();
            GuardGoal.assign(guard, barrel);
            afterWrite.run();
            player.setItemInHand(InteractionHand.MAIN_HAND, own.copy());
            afterWrite.run();
            // Last, because it cannot be read back. Minecraft would otherwise destroy the gun on death, as it does with the sword.
            guard.setDropChance(EquipmentSlot.MAINHAND, 2);
            done = true;
            return Answer.DONE;
        } finally {
            if (!done) {
                guard.goalSelector.removeAllGoals(goal -> goal instanceof GuardGoal);
                data.remove(GuardGoal.GUARD);
                data.put(OFFER, offer);
                guard.setItemSlot(EquipmentSlot.MAINHAND, own);
                player.setItemInHand(InteractionHand.MAIN_HAND, gun);
            }
        }
    }
}
