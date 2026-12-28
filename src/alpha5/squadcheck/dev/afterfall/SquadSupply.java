package dev.afterfall;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Server-thread issue from a barrel. No independent stock ledger or recurring scans. */
record SquadSupply(Armory bench, BlockPos post, int interruptAt) {
    SquadSupply(Armory bench, BlockPos post) {
        this(bench, post, 0);
    }

    // Slots 0..2 belong to Armory. Only these rack slots can supply a member.
    static final int FIRST = 3, LIMIT = 12;

    enum Status { ISSUED, FULL, SHORT, BLOCKED, UNAVAILABLE }
    record Result(Status status, int count) {}

    private boolean available(ServerLevel level) {
        return AfterfallConfig.ALPHA5_LOGISTICS.get() && Responder.enabled()
                && bench.store() instanceof BarrelBlockEntity barrel && !barrel.isRemoved()
                && barrel.getLevel() == level && level.hasChunkAt(barrel.getBlockPos())
                && level.getBlockEntity(barrel.getBlockPos()) == barrel
                && post.closerThan(barrel.getBlockPos(), 5)
                && TransferJournal.get(level).ready(level, barrel);
    }

    private boolean eligible(ServerLevel level, Responder member) {
        return member.level() == level && level.getEntity(member.getUUID()) == member && member.role == Responder.Role.SOLDIER && member.assignedTo(post)
                && member.onDuty() && member.getTarget() == null
                && !TransferJournal.get(level).blocked(member.getUUID())
                && ((BarrelBlockEntity) bench.store()).getBlockPos().closerToCenterThan(member.position(), 4);
    }

    private int rounds(ItemStack shell) {
        if (!shell.is(bench.magazine()) || shell.getCount() != 1) return -1;
        var contents = shell.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).stream().toList();
        if (contents.isEmpty()) return 0;
        if (contents.size() != 1 || !bench.accepts(contents.getFirst())) return -1;
        return contents.getFirst().getCount();
    }

    Result issue(ServerLevel level, List<Responder> roster) {
        if (!available(level) || roster.isEmpty() || roster.size() > LIMIT - FIRST)
            return new Result(Status.UNAVAILABLE, 0);
        var ids = new HashSet<UUID>();
        var waiting = new ArrayList<Responder>();
        for (var member : roster) {
            if (!ids.add(member.getUUID()) || !eligible(level, member)) return new Result(Status.UNAVAILABLE, 0);
            var hand = member.getOffhandItem();
            if (hand.isEmpty()) waiting.add(member);
            else if (rounds(hand) != bench.capacity()) return new Result(Status.BLOCKED, 0);
        }
        if (waiting.isEmpty()) return new Result(Status.FULL, 0);

        var slots = new ArrayList<Integer>();
        var store = bench.store();
        for (int slot = FIRST; slot < LIMIT && slots.size() < waiting.size(); slot++) {
            if (rounds(store.getItem(slot)) == bench.capacity()) slots.add(slot);
        }
        if (slots.size() < waiting.size()) return new Result(Status.SHORT, waiting.size() - slots.size());

        // Validate the whole roster and reserve all slots before moving even one stack.
        try (var tx = new Transfer(level, interruptAt)) {
            for (int i = 0; i < waiting.size(); i++) {
                tx.hand(waiting.get(i), tx.take(store, slots.get(i)));
            }
            if (!tx.commit()) return new Result(Status.UNAVAILABLE, 0);
        }
        return new Result(Status.ISSUED, waiting.size());
    }

    boolean acceptReturn(ServerLevel level, Responder member) {
        if (!available(level) || !eligible(level, member) || !bench.store().getItem(Armory.MAGAZINE).isEmpty())
            return false;
        var shell = member.getOffhandItem();
        int count = rounds(shell);
        if (count < 0 || count >= bench.capacity()) return false;
        try (var tx = new Transfer(level, interruptAt)) {
            tx.hand(member, ItemStack.EMPTY);
            tx.put(bench.store(), Armory.MAGAZINE, shell);
            return tx.commit();
        }
    }

    boolean rack(ServerLevel level) {
        if (!available(level)) return false;
        var store = bench.store();
        if (rounds(store.getItem(Armory.MAGAZINE)) != bench.capacity()) return false;
        for (int slot = FIRST; slot < LIMIT; slot++) {
            if (store.getItem(slot).isEmpty()) {
                try (var tx = new Transfer(level, interruptAt)) {
                    tx.put(store, slot, tx.take(store, Armory.MAGAZINE));
                    return tx.commit();
                }
            }
        }
        return false;
    }

    static final int RETURNS = 15, END = 24;

    // One bounded pull per bench. Leave other types and malformed returns in the inbox.
    boolean queueNext(ServerLevel level, BarrelBlockEntity inbox) {
        var store = bench.store();
        if (!available(level) || inbox == store || inbox.isRemoved() || inbox.getLevel() != level
                || !post.closerThan(inbox.getBlockPos(), 5) || !level.hasChunkAt(inbox.getBlockPos())
                || level.getBlockEntity(inbox.getBlockPos()) != inbox
                || !TransferJournal.get(level).ready(level, inbox)) return false;

        int target = RETURNS;
        while (target < END && !store.getItem(target).isEmpty()) target++;
        if (target == END) return false;
        int source = -1, best = -1;
        for (int slot = 0; slot < inbox.getContainerSize(); slot++) {
            int count = rounds(inbox.getItem(slot));
            if (count > best && count <= bench.capacity()) {
                source = slot;
                best = count;
            }
        }
        if (source < 0) return false;
        try (var tx = new Transfer(level, interruptAt)) {
            tx.put(store, target, tx.take(inbox, source));
            return tx.commit();
        }
    }

    enum Refill { READY, SHORT, NO_MATCH, BLOCKED, IDLE }
    record RefillResult(Refill status, int missing) {}

    // Returned shells stay in slots 15..23 until one can be completed and shelved.
    // Prefer the fullest compatible shell, then the lowest slot. No saved queue index.
    RefillResult refillNext(ServerLevel level) {
        var store = bench.store();
        if (!available(level) || !store.getItem(Armory.MAGAZINE).isEmpty())
            return new RefillResult(Refill.BLOCKED, 0);
        int output = FIRST;
        while (output < LIMIT && !store.getItem(output).isEmpty()) output++;
        if (output == LIMIT) return new RefillResult(Refill.BLOCKED, 0);

        var stock = store.getItem(Armory.SUPPLY);
        boolean pending = false;
        int best = -1, selected = -1;
        for (int slot = RETURNS; slot < END; slot++) {
            var shell = store.getItem(slot);
            if (shell.isEmpty()) continue;
            pending = true;
            int count = rounds(shell);
            if (count <= best || count > bench.capacity()) continue;
            if (count < bench.capacity() && !stock.isEmpty()) {
                if (!bench.accepts(stock) || stock.getMaxStackSize() < bench.capacity()) continue;
                if (count > 0 && !ItemStack.isSameItemSameComponents(stock,
                        shell.get(DataComponents.CONTAINER).stream().findFirst().orElseThrow())) continue;
            }
            selected = slot;
            best = count;
        }
        if (selected < 0) return new RefillResult(pending ? Refill.NO_MATCH : Refill.IDLE, 0);
        int needed = bench.capacity() - best;
        if (stock.getCount() < needed) return new RefillResult(Refill.SHORT, needed - stock.getCount());

        try (var tx = new Transfer(level, interruptAt)) {
            tx.put(store, Armory.MAGAZINE, tx.take(store, selected));
            if (needed > 0 && tx.fill(bench, needed) != needed)
                return new RefillResult(Refill.BLOCKED, 0);
            tx.put(store, output, tx.take(store, Armory.MAGAZINE));
            if (!tx.commit()) return new RefillResult(Refill.BLOCKED, 0);
        }
        return new RefillResult(Refill.READY, 0);
    }
}
