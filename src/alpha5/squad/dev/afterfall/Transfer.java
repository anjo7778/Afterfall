package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** One synchronous, server-thread operation. Roll back touched slots unless the journal accepts the result. */
final class Transfer implements AutoCloseable {
    static final class Interrupted extends RuntimeException {}

    private final ServerLevel level;
    private final ArrayDeque<Runnable> undo = new ArrayDeque<>();
    private final Map<TransferJournal.Place, TreeMap<Integer, ItemStack>> original = new LinkedHashMap<>();
    private final int interruptAt;
    private int writes;

    Transfer(ServerLevel level, int interruptAt) {
        this.level = level;
        this.interruptAt = interruptAt;
    }

    private void checkpoint() {
        if (++writes == interruptAt) throw new Interrupted();
    }

    private void remember(TransferJournal.Place place, int slot) {
        var previous = place.get(slot).copy();
        original.computeIfAbsent(place, p -> new TreeMap<>()).putIfAbsent(slot, previous);
        // Copy again on undo so the journal's image can never share a stack with the world.
        undo.push(() -> place.set(slot, previous.copy()));
    }

    private void remember(Container store, int slot) {
        remember(new TransferJournal.Store((BarrelBlockEntity) store), slot);
    }

    ItemStack take(Container store, int slot) {
        remember(store, slot);
        var stack = store.removeItem(slot, 1);
        checkpoint();
        return stack;
    }

    void put(Container store, int slot, ItemStack stack) {
        remember(store, slot);
        store.setItem(slot, stack);
        checkpoint();
    }

    void hand(Responder member, ItemStack stack) {
        var place = new TransferJournal.Hand(member);
        remember(place, 0);
        place.set(0, stack);
        checkpoint();
    }

    int fill(Armory bench, int count) {
        remember(bench.store(), Armory.MAGAZINE);
        remember(bench.store(), Armory.SUPPLY);
        return bench.fill(count, this::checkpoint);
    }

    /** False means nothing was recorded and close will restore every slot. */
    boolean commit() {
        try {
            TransferJournal.get(level).commit(level, original);
        } catch (IOException failure) {
            LogUtils.getLogger().error("Squad transfer not recorded, rolling back", failure);
            return false;
        }
        undo.clear();
        return true;
    }

    @Override
    public void close() {
        while (!undo.isEmpty()) undo.pop().run();
    }
}
