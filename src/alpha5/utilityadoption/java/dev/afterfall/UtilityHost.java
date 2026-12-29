package dev.afterfall;

import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * What a build has to answer when small cartons lie directly in the utility slots of what the player wears. Everything else of
 * {@link PackHost} is answered here: no gun mounts, and nothing but equipped small cartons as a source.
 *
 * <p>Utility slots are counted from 0 up to {@link #utilitySlots}. Which place that is in the equipment stays with the build, so no slot
 * number of its own appears here. The hotbar is Minecraft's own.
 *
 * <p>Still open for the build, from PackHost: {@code sync}, {@code round}, {@code magazine}, {@code load} and {@code grams}. All of it is
 * called on the server thread. One instance is installed once with {@link PackHost#install}, in common setup.
 */
abstract class UtilityHost implements PackHost {
    /** Only between this class and PackActions, never saved. Far from the hotbar and from "no slot". */
    private static final int UTILITY = 1_000, NO_PACK = -1;

    /** How many utility slots can be used right now, 0 without a vest. A carton beyond that is no source and is not touched. */
    abstract int utilitySlots(ServerPlayer player);

    /** The stack itself or a copy, empty for an empty slot. It is never changed. */
    abstract ItemStack utility(ServerPlayer player, int index);

    /**
     * Takes over the stack, without telling the client or a stamina rule yet. {@link #sync} follows once after both slots are written.
     * If the slot does not hold exactly this stack afterwards, both slots are written back.
     */
    abstract void utility(ServerPlayer player, int index, ItemStack stack);

    /** The weapon mod is reloading or bolting. For TaCZ the two questions of TaczPackHost.busy. */
    abstract boolean weaponBusy(ServerPlayer player);

    /**
     * Loose rounds are being loaded by hand, or a magazine is being swapped. Has to be true from the first look at a magazine until its
     * last write, and to become true in the same call as that first look. Otherwise rounds can be lost or doubled.
     */
    abstract boolean manualLoading(ServerPlayer player);

    /** A refill does not start, and a running one ends before its next round. It keeps nothing between two rounds. */
    @Override
    public final boolean locked(ServerPlayer player) {
        return weaponBusy(player) || manualLoading(player);
    }

    /** The held magazine is found by its hotbar slot. No magazine is listed, so "refill all" has nothing to do. */
    @Override
    public final IntStream storage(ServerPlayer player) {
        return IntStream.range(0, utilitySlots(player)).filter(index -> utility(player, index).is(ReserveBox.empty(0).getItem()))
                .map(index -> UTILITY + index);
    }

    @Override
    public final ItemStack read(ServerPlayer player, int slot) {
        if (slot >= UTILITY) return utility(player, slot - UTILITY);
        return Inventory.isHotbarSlot(slot) ? player.getInventory().getItem(slot) : ItemStack.EMPTY;
    }

    @Override
    public final void write(ServerPlayer player, int slot, ItemStack stack) {
        if (slot >= UTILITY) utility(player, slot - UTILITY, stack);
        else if (Inventory.isHotbarSlot(slot)) player.getInventory().setItem(slot, stack);
    }

    // No gun mounts. Their keys answer that no pack is worn.

    @Override public final ItemStack worn(LivingEntity wearer) { return ItemStack.EMPTY; }

    @Override public final boolean drawsPack() { return true; }

    @Override public final int packSlot() { return NO_PACK; }

    @Override public final Optional<PackMounts.Pack> kind(ItemStack pack) { return Optional.empty(); }

    @Override public final Optional<PackMounts.Size> size(ItemStack gun) { return Optional.empty(); }

    /** Only for the time of stowing and drawing a gun. */
    @Override public final int rigSwapTicks() { return 0; }
}
