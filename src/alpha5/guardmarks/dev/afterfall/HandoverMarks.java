package dev.afterfall;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

/**
 * A proposal, compiled for GuardMarksCheck only. A recorded handover with an ID of its own. Each side keeps the IDs of the
 * handovers it has finished, and not only the highest number, so finishing one says nothing about any other.
 *
 * <p>The comparison itself stays that of HandoverMatch. Nothing here removes an ID or a record.
 */
record HandoverMarks(UUID id, HandoverMatch match) {
    /** Test data, not a save format. */
    private static final String FINISHED = "AfterfallMarksTest";

    /** What HandoverMatch has to be told about a side: this handover's number if finished, otherwise the one before. */
    long number(CompoundTag side) {
        return finished(side) ? match.sequence() : match.sequence() - 1;
    }

    void finish(CompoundTag side) {
        if (finished(side)) return;
        var ids = side.getList(FINISHED, Tag.TAG_INT_ARRAY);
        ids.add(NbtUtils.createUUID(id));
        side.put(FINISHED, ids);
    }

    private boolean finished(CompoundTag side) {
        ListTag ids = side.getList(FINISHED, Tag.TAG_INT_ARRAY);
        return ids.contains(NbtUtils.createUUID(id));
    }

    /** The record of HandoverMatch with one more field, which HandoverMatch.read ignores. */
    byte[] encode(HolderLookup.Provider registries) throws IOException {
        var tag = tag(match.encode(registries));
        tag.putUUID("id", id);
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            NbtIo.write(tag, out);
        }
        return bytes.toByteArray();
    }

    static List<HandoverMarks> read(Path path, HolderLookup.Provider registries) throws IOException {
        var matches = HandoverMatch.read(path, registries);
        var records = new ArrayList<HandoverMarks>();
        var known = new HashSet<UUID>();
        for (var frame : new FrameLog(path).open()) {
            var tag = tag(frame);
            if (!tag.hasUUID("id") || !known.add(tag.getUUID("id"))) throw new IOException("Handover without its own ID in " + path);
            records.add(new HandoverMarks(tag.getUUID("id"), matches.get(records.size())));
        }
        return records;
    }

    private static CompoundTag tag(byte[] frame) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(frame))) {
            return NbtIo.read(in);
        }
    }
}
