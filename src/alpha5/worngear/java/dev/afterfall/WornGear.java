package dev.afterfall;

import java.util.List;
import java.util.function.ToLongFunction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * Equipment whose contents are data of its own stack, and which is only handed out as a copy. {@link WornGearHost} reads boxes and
 * magazines in it. Server side only.
 *
 * <p>The implementation alone decides which pieces are listed. Something lying loose in the inventory must never be one of them, and
 * neither must a pack whose slots {@link PackHost#storage} already lists one by one: its rounds would exist twice.
 */
interface WornGear {
    /** How many places there are, worn or not. The same number every time. */
    int pieces();

    /** A copy of what is worn there now, or an empty stack. */
    ItemStack read(ServerPlayer player, int piece);

    /** Takes over the whole piece or leaves everything as it is. A refusal is noticed. {@link PackHost#sync} follows. */
    void write(ServerPlayer player, int piece, ItemStack stack);

    /** Copies of the contents in a fixed order, with empty stacks for the gaps. */
    default List<ItemStack> contents(ItemStack piece) {
        return piece.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList();
    }

    /** The same piece with other contents. Everything else on it stays, and the given stack is not changed. */
    default ItemStack with(ItemStack piece, List<ItemStack> contents) {
        var changed = piece.copy();
        changed.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(contents));
        return changed;
    }

    /**
     * In place of {@link PackWeight#hidden} for one piece of equipment: its contents and the rounds in their boxes, without the piece
     * itself. Only for a rule that does not count the contents in any other way. It works for a loose pouch too, which weighs
     * something although it serves no refill.
     */
    default long hidden(ItemStack piece, ToLongFunction<ItemStack> grams) {
        long sum = PackWeight.hidden(piece, grams);
        for (var inside : contents(piece))
            if (!inside.isEmpty()) sum += grams.applyAsLong(inside) + PackWeight.hidden(inside, grams);
        return sum;
    }
}
