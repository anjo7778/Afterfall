package dev.afterfall;

import java.util.ArrayList;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.IntStream;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * An existing host plus the contents of worn equipment. Opt-in: nothing installs it by itself.
 *
 * <p>A box and a magazine in the same piece are two slots but one stack. Their writes are collected, and the piece is written once,
 * when {@link PackActions#commit} looks whether they arrived. From then on every read shows what the equipment really holds, so a
 * refusal is noticed and put back as in any other slot.
 */
final class WornGearHost implements PackHost {
    /** Far above every real slot number. */
    static final int FIRST = 1 << 20, PER_PIECE = 1 << 10;

    private final PackHost base;
    private final WornGear gear;
    // Server thread only. Empty again after every step.
    private final TreeMap<Integer, ItemStack> waiting = new TreeMap<>();
    private ServerPlayer writer;

    WornGearHost(PackHost base, WornGear gear) {
        this.base = base;
        this.gear = gear;
    }

    static int slot(int piece, int index) {
        return FIRST + piece * PER_PIECE + index;
    }

    /** Several pieces in one stack would share their contents, so they are not opened. */
    private ItemStack piece(ServerPlayer player, int piece) {
        var worn = gear.read(player, piece);
        return worn.getCount() == 1 ? worn : ItemStack.EMPTY;
    }

    /** Only worn pieces are opened, and only one level deep. A pouch in an ordinary slot or in a piece is just an item. */
    @Override
    public IntStream storage(ServerPlayer player) {
        return IntStream.concat(base.storage(player), IntStream.range(0, gear.pieces()).flatMap(piece -> {
            var worn = piece(player, piece);
            int size = worn.isEmpty() ? 0 : Math.min(gear.contents(worn).size(), PER_PIECE);
            return IntStream.range(slot(piece, 0), slot(piece, size));
        }));
    }

    @Override
    public ItemStack read(ServerPlayer player, int slot) {
        if (slot < FIRST) return base.read(player, slot);
        flush(player);
        var worn = piece(player, (slot - FIRST) / PER_PIECE);
        if (worn.isEmpty()) return ItemStack.EMPTY;
        var contents = gear.contents(worn);
        int index = (slot - FIRST) % PER_PIECE;
        return index < contents.size() ? contents.get(index) : ItemStack.EMPTY;
    }

    @Override
    public void write(ServerPlayer player, int slot, ItemStack stack) {
        if (slot < FIRST) {
            base.write(player, slot, stack);
            return;
        }
        if (writer != player) waiting.clear();
        writer = player;
        waiting.put(slot, stack);
    }

    /** Also after a step that was put back without another read. */
    @Override
    public void sync(ServerPlayer player) {
        try {
            flush(player);
        } finally {
            base.sync(player);
        }
    }

    private void flush(ServerPlayer player) {
        if (waiting.isEmpty()) return;
        var writes = new TreeMap<>(waiting);
        boolean own = writer == player;
        // Before the equipment is called, so a failure in it can never write the same step again later.
        waiting.clear();
        writer = null;
        if (!own) return;
        for (int piece : writes.keySet().stream().map(slot -> (slot - FIRST) / PER_PIECE).distinct().toList()) {
            var worn = piece(player, piece);
            // Taken off in between. The read that follows finds nothing, and the step is put back.
            if (worn.isEmpty()) continue;
            var contents = new ArrayList<>(gear.contents(worn));
            writes.subMap(slot(piece, 0), slot(piece + 1, 0)).forEach((slot, stack) -> {
                int index = (slot - FIRST) % PER_PIECE;
                if (index < contents.size()) contents.set(index, stack);
            });
            var after = gear.with(worn, contents);
            // Putting back what a refusal never changed is no write.
            if (!ItemStack.matches(worn, after)) gear.write(player, piece, after);
        }
    }

    // Everything else is the existing host's.

    @Override public ItemStack worn(LivingEntity wearer) { return base.worn(wearer); }

    @Override public boolean drawsPack() { return base.drawsPack(); }

    @Override public int packSlot() { return base.packSlot(); }

    @Override public Optional<PackMounts.Pack> kind(ItemStack pack) { return base.kind(pack); }

    @Override public Optional<PackMounts.Size> size(ItemStack gun) { return base.size(gun); }

    @Override public boolean locked(ServerPlayer player) { return base.locked(player); }

    @Override public int rigSwapTicks() { return base.rigSwapTicks(); }

    @Override public boolean round(ItemStack stack) { return base.round(stack); }

    @Override public boolean magazine(ItemStack stack) { return base.magazine(stack); }

    @Override public void load(ItemStack magazine, ItemStack loose) { base.load(magazine, loose); }

    @Override public long grams(ItemStack stack) { return base.grams(stack); }
}
