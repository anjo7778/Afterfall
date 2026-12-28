package dev.afterfall;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;

/**
 * A proposal, compiled for GuardMatchCheck only. Compares one side of a recorded handover with its record, without the other
 * side. It only answers. It gets copies, changes no player, guard or file, and has nothing that forgets a record.
 *
 * <p>The record has the fields that HandoverLog writes. What should happen to a side that does not match, or to a gun whose
 * guard never comes back, is not decided here.
 */
record HandoverMatch(long sequence, UUID owner, int slot, UUID guard, long depot, ItemStack gun, ItemStack sword) {
    enum Verdict {
        /** The side carries the number of this handover or a later one. Its items do not matter any more. */
        DONE,
        /** Saved before the handover, and exactly as recorded. */
        EXACT,
        /** Saved before the handover, but anything is different. */
        REFUSED
    }

    /** A copy of what one side has saved. The item is the one in the recorded slot, or in the guard's main hand. */
    record Side(long number, ItemStack item, boolean assigned) {}

    Verdict owner(Side side) {
        return match(side, gun);
    }

    Verdict guard(Side side) {
        return side.assigned() && side.number() < sequence ? Verdict.REFUSED : match(side, sword);
    }

    private Verdict match(Side side, ItemStack before) {
        if (side.number() >= sequence) return Verdict.DONE;
        return ItemStack.matches(side.item(), before) ? Verdict.EXACT : Verdict.REFUSED;
    }

    /** The owner's copy after the handover. The same copy unless it matched exactly, so a repeat does nothing. */
    Side replayOwner(Side side) {
        return owner(side) == Verdict.EXACT ? new Side(sequence, sword.copy(), false) : side;
    }

    Side replayGuard(Side side) {
        return guard(side) == Verdict.EXACT ? new Side(sequence, gun.copy(), true) : side;
    }

    static List<HandoverMatch> read(Path path, HolderLookup.Provider registries) throws IOException {
        var records = new ArrayList<HandoverMatch>();
        for (var frame : new FrameLog(path).open()) {
            try (var in = new DataInputStream(new ByteArrayInputStream(frame))) {
                var tag = NbtIo.read(in);
                records.add(new HandoverMatch(tag.getLong("sequence"), tag.getUUID("owner"), tag.getInt("slot"), tag.getUUID("guard"),
                        tag.getLong("depot"), stack(registries, tag, "gun"), stack(registries, tag, "sword")));
            }
        }
        return records;
    }

    byte[] encode(HolderLookup.Provider registries) throws IOException {
        var tag = new CompoundTag();
        tag.putLong("sequence", sequence);
        tag.putUUID("owner", owner);
        tag.putInt("slot", slot);
        tag.putUUID("guard", guard);
        tag.putLong("depot", depot);
        tag.put("gun", gun.saveOptional(registries));
        tag.put("sword", sword.saveOptional(registries));
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            NbtIo.write(tag, out);
        }
        return bytes.toByteArray();
    }

    /** An unreadable item is a failure and never an empty hand. */
    private static ItemStack stack(HolderLookup.Provider registries, CompoundTag tag, String key) {
        return ItemStack.parse(registries, tag.getCompound(key)).orElseThrow();
    }
}
