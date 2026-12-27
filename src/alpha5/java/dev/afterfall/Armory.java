package dev.afterfall;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

/**
 * A server-side view over three separate slots. The container owns all persistence. The ammunition test decides which
 * rounds fit, because a weapon mod can use one item for every caliber and keep the caliber in the stack's data.
 */
record Armory(Container store, Item magazine, Predicate<ItemStack> ammunition, int capacity) {
    static final int EQUIPMENT = 0, MAGAZINE = 1, SUPPLY = 2;

    Armory {
        if (store.getContainerSize() <= SUPPLY || capacity < 1 || ammunition.test(new ItemStack(magazine)))
            throw new IllegalArgumentException("Invalid armory");
    }

    Armory(Container store, Item magazine, Item ammunition, int capacity) {
        this(store, magazine, stack -> stack.is(ammunition), capacity);
    }

    boolean accepts(ItemStack rounds) {
        return !rounds.isEmpty() && ammunition.test(rounds);
    }

    int fill(int requested) {
        return fill(requested, () -> {});
    }

    int fill(int requested, Runnable afterWrite) {
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || requested <= 0) return 0;
        var shell = store.getItem(MAGAZINE);
        var stock = store.getItem(SUPPLY);
        if (!shell.is(magazine) || shell.getCount() != 1 || !accepts(stock)) return 0;
        var contents = shell.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        var stacks = contents.stream().toList();
        if (stacks.size() > 1) return 0;
        var existing = stacks.isEmpty() ? ItemStack.EMPTY : stacks.getFirst();
        if (!existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, stock)) return 0;
        int room = Math.min(capacity, stock.getMaxStackSize()) - existing.getCount();
        int moved = Math.min(room, Math.min(requested, stock.getCount()));
        if (moved <= 0) return 0;
        var rounds = stock.copyWithCount(existing.getCount() + moved);
        shell.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(rounds)));
        afterWrite.run();
        stock.shrink(moved);
        afterWrite.run();
        store.setChanged();
        return moved;
    }

    ItemStack unpack(int requested) {
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || requested <= 0) return ItemStack.EMPTY;
        var shell = store.getItem(MAGAZINE);
        if (!shell.is(magazine) || shell.getCount() != 1) return ItemStack.EMPTY;
        var stacks = shell.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList();
        if (stacks.size() != 1 || !accepts(stacks.getFirst())) return ItemStack.EMPTY;
        var remaining = stacks.getFirst().copy();
        var taken = remaining.split(requested);
        shell.set(DataComponents.CONTAINER, remaining.isEmpty() ? ItemContainerContents.EMPTY
                : ItemContainerContents.fromItems(List.of(remaining)));
        store.setChanged();
        return taken;
    }

    boolean depositEquipment(ItemStack source) {
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || source.isEmpty() || source.is(magazine)
                || accepts(source) || !store.getItem(EQUIPMENT).isEmpty()
                || !store.canPlaceItem(EQUIPMENT, source)) return false;
        store.setItem(EQUIPMENT, source.split(1));
        return true;
    }
}
