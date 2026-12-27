package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;

/**
 * Finishes committed transfers after a hard stop. Minecraft writes barrels and soldiers to different files at
 * different times, so either side can be missing from the save.
 *
 * <p>Each commit is forced to this log before the server thread returns and can save either side. Every place
 * also stores the number of its last transfer next to its own inventory. A smaller number means the save
 * predates the transfer. Only the lagging side is replayed, and only if its slots still hold the recorded stock.
 *
 * <p>A dead soldier or broken barrel leaves its last number in the log. That number shows whether the stock it
 * dropped already included the transfer, so the other side can be finished without creating a second copy.
 * Recorded barrels are also checked every tick and before their chunk is saved, because commands and other mods
 * can remove one without an event. Server thread only.
 */
final class TransferJournal {
    /** Fixture hook that runs before a transfer or departure is written to the log. */
    static Runnable beforeAppend = () -> {};

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SEQUENCE = "AfterfallTransferV1";
    private static final String STORE_ID = "AfterfallStoreIdV1";
    private static final Map<ServerLevel, TransferJournal> OPEN = new WeakHashMap<>();

    /** One inventory owner that Minecraft saves as a unit. */
    sealed interface Place {
        UUID id();
        CompoundTag data();
        ItemStack get(int slot);
        void set(int slot, ItemStack stack);
        void changed();

        /** False for a barrel that never took part in a transfer. */
        default boolean known() {
            return true;
        }

        default long sequence() {
            return data().getLong(SEQUENCE);
        }

        default void stamp(long sequence) {
            data().putLong(SEQUENCE, sequence);
            changed();
        }
    }

    record Store(BarrelBlockEntity barrel) implements Place {
        @Override public UUID id() { return data().getUUID(STORE_ID); }
        @Override public CompoundTag data() { return barrel.getPersistentData(); }
        @Override public ItemStack get(int slot) { return barrel.getItem(slot); }
        @Override public void set(int slot, ItemStack stack) { barrel.setItem(slot, stack); }
        @Override public void changed() { barrel.setChanged(); }
        @Override public boolean known() { return data().hasUUID(STORE_ID); }
    }

    record Hand(Responder member) implements Place {
        @Override public UUID id() { return member.getUUID(); }
        @Override public CompoundTag data() { return member.getPersistentData(); }
        @Override public ItemStack get(int slot) { return member.getOffhandItem(); }
        @Override public void set(int slot, ItemStack stack) { member.setItemSlot(EquipmentSlot.OFFHAND, stack); }
        @Override public void changed() {}
    }

    private final FrameLog log;
    // Everything in the file, including transfers from this session.
    private final List<CompoundTag> records = new ArrayList<>();
    // Transfers from earlier sessions that have not been checked against both saved sides.
    private final List<CompoundTag> pending = new ArrayList<>();
    private final Set<UUID> blocked = new HashSet<>();
    private final Set<Long> reported = new HashSet<>();
    // Transfers finished in this session, perhaps only in memory. Only a later session may forget them.
    private final Set<Long> finished = new HashSet<>();
    // Last transfer number of each dead soldier or broken barrel.
    private final Map<UUID, Long> gone = new HashMap<>();
    // Departures from this session. The save can still hold an older copy.
    private final Set<UUID> unsaved = new HashSet<>();
    // Departures whose session ended with a complete save.
    private final Set<UUID> confirmed = new HashSet<>();
    // Barrels named in the records, and the ones seen in place. A removed barrel object keeps its last number.
    private final Map<UUID, BlockPos> stores = new HashMap<>();
    private final Map<UUID, BarrelBlockEntity> present = new HashMap<>();
    private Place departing;
    // A recorded barrel or a soldier has loaded since the last check.
    private boolean arrived = true;
    private boolean usable;
    private long last;
    private int replayed;

    private TransferJournal(ServerLevel level) {
        log = new FrameLog(level.getServer().getWorldPath(LevelResource.ROOT).resolve("afterfall-transfers")
                .resolve(level.dimension().location().toDebugFileName() + ".log"));
        try {
            for (var frame : log.open()) {
                var tag = decode(frame);
                last = Math.max(last, tag.getLong("last"));
                if (tag.hasUUID("gone")) {
                    gone.put(tag.getUUID("gone"), tag.getLong("sequence"));
                    confirmed.remove(tag.getUUID("gone"));
                }
                for (var id : tag.getList("saved", Tag.TAG_INT_ARRAY)) confirmed.add(NbtUtils.loadUUID(id));
                if (!tag.contains("at", Tag.TAG_LIST)) continue;
                records.add(tag);
            }
            pending.addAll(records);
            track();
            usable = true;
        } catch (IOException | RuntimeException failure) {
            // Supply stays closed. Continuing without the history could duplicate or lose stock.
            LOGGER.error("Squad transfers disabled, unreadable transfer log", failure);
        }
    }

    static TransferJournal get(ServerLevel level) {
        return OPEN.computeIfAbsent(level, TransferJournal::new);
    }

    /**
     * Releases the levels of a stopped server. Known barrels refer to their level, so the weak keys alone would keep
     * every single-player world in memory until the game closes.
     */
    static void forget(MinecraftServer server) {
        OPEN.keySet().removeIf(level -> level.getServer() == server);
    }

    int replayed() {
        return replayed;
    }

    int pending() {
        return pending.size();
    }

    int size() {
        return records.size();
    }

    boolean blocked(UUID id) {
        return blocked.contains(id);
    }

    boolean departed(UUID id) {
        return gone.containsKey(id);
    }

    void arrived(ChunkPos chunk) {
        if (!pending.isEmpty() && stores.values().stream().anyMatch(pos -> new ChunkPos(pos).equals(chunk))) arrived = true;
    }

    void arrived() {
        arrived = true;
    }

    /** Settles what has just loaded, before a hopper or player can take stock from an outdated side. */
    void settle(ServerLevel level) {
        if (!arrived) return;
        arrived = false;
        recover(level);
    }

    /** Settles earlier transfers, then admits a barrel unless one of its own is unresolved. */
    boolean ready(ServerLevel level, BarrelBlockEntity barrel) {
        if (!recover(level)) return false;
        if (!barrel.getPersistentData().hasUUID(STORE_ID)) {
            // Save the identity before first use. A replacement at this position must never receive a replay.
            barrel.getPersistentData().putUUID(STORE_ID, UUID.randomUUID());
            barrel.setChanged();
            level.getChunkSource().save(true);
        }
        return !blocked(new Store(barrel).id());
    }

    /** Makes one finished in-memory transfer durable. On failure the caller must undo it. */
    void commit(ServerLevel level, Map<Place, ? extends SortedMap<Integer, ItemStack>> touched) throws IOException {
        if (!usable) throw new IOException("Transfer log unavailable");
        long sequence = last;
        for (var place : touched.keySet()) sequence = Math.max(sequence, place.sequence());
        sequence++;

        var at = new ListTag();
        for (var entry : touched.entrySet()) {
            var place = entry.getKey();
            var tag = new CompoundTag();
            tag.putUUID("id", place.id());
            if (place instanceof Store store) tag.putLong("pos", store.barrel().getBlockPos().asLong());
            var slots = new ListTag();
            entry.getValue().forEach((slot, before) -> {
                var change = new CompoundTag();
                change.putInt("slot", slot);
                change.put("before", before.saveOptional(level.registryAccess()));
                change.put("after", place.get(slot).saveOptional(level.registryAccess()));
                slots.add(change);
            });
            tag.put("slots", slots);
            at.add(tag);
        }
        var record = new CompoundTag();
        record.putLong("last", sequence);
        record.put("at", at);

        beforeAppend.run();
        log.append(encode(record));
        last = sequence;
        records.add(record);
        for (var place : touched.keySet()) {
            place.stamp(sequence);
            returned(place.id());
            if (place instanceof Store store) {
                stores.put(place.id(), store.barrel().getBlockPos());
                present.put(place.id(), store.barrel());
            }
        }
    }

    /**
     * Records a death or broken barrel before anything drops. Earlier transfers are settled first where possible,
     * so an outdated copy is corrected before its contents leave the inventory.
     */
    void leaving(ServerLevel level, Place place) {
        if (!usable || !place.known()) return;
        departing = place;
        try {
            recover(level);
        } finally {
            departing = null;
        }
        var id = place.id();
        if (records.stream().flatMap(record -> sides(record).stream()).noneMatch(side -> side.getUUID("id").equals(id)))
            return;
        depart(id, place.sequence());
    }

    /**
     * Records barrels that disappeared without an event. Called every tick, and with a chunk just before that chunk
     * is written, so the save cannot lose a barrel that the log still expects.
     */
    void watch(ServerLevel level, LevelChunk saving) {
        if (!usable) return;
        for (var entry : stores.entrySet()) {
            var id = entry.getKey();
            var at = new ChunkPos(entry.getValue());
            if (saving != null && !saving.getPos().equals(at)) continue;
            var chunk = saving != null ? saving : loaded(level, entry.getValue());
            // Unloading takes several ticks. Remember the barrel, because the last save of its chunk is still to come.
            if (chunk == null) continue;
            if (chunk.getBlockEntity(entry.getValue()) instanceof BarrelBlockEntity barrel
                    && barrel.getPersistentData().hasUUID(STORE_ID) && new Store(barrel).id().equals(id)) {
                present.put(id, barrel);
                returned(id);
            } else {
                var removed = present.remove(id);
                if (removed != null && !gone.containsKey(id)) depart(id, new Store(removed).sequence());
            }
        }
    }

    /**
     * The final save of a clean stop holds every loaded soldier and barrel, so it also holds the departures of
     * this session.
     */
    void saved() {
        if (!usable || unsaved.isEmpty()) return;
        try {
            log.append(encode(saved(unsaved)));
        } catch (IOException failure) {
            // The records are kept longer than needed.
            LOGGER.warn("Could not confirm saved departures", failure);
        }
    }

    /** Forgets one transfer that an operator has inspected. Moves nothing. False if it cannot be cleared. */
    boolean clear(ServerLevel level, long sequence) {
        if (!recover(level)) return false;
        var record = pending.stream().filter(entry -> entry.getLong("last") == sequence).findFirst().orElse(null);
        if (record == null || !Settlement.clearable(sides(record).stream()
                .map(side -> state(level, side, sequence)).toList())) return false;
        var description = describe(level, record);
        // A side finished in this session may exist only in memory. Without the record a crash could not repeat it.
        level.save(null, true, false);
        var remaining = new ArrayList<>(records);
        remaining.remove(record);
        try {
            rewrite(remaining);
        } catch (IOException failure) {
            LOGGER.error("Could not clear squad transfer {}", sequence, failure);
            return false;
        }
        records.remove(record);
        pending.remove(record);
        track();
        LOGGER.warn("Operator cleared squad transfer, no items moved. {}", description);
        // Reopens sides that nothing else holds.
        return recover(level);
    }

    private void depart(UUID id, long sequence) {
        try {
            beforeAppend.run();
            log.append(encode(departure(id, sequence)));
            gone.put(id, sequence);
            unsaved.add(id);
            confirmed.remove(id);
        } catch (IOException | RuntimeException failure) {
            // Without the entry the next session holds the transfer and does not finish it.
            LOGGER.error("Could not record that {} left squad supply", id, failure);
        }
    }

    /** Present after all, so an earlier departure no longer describes it. */
    private void returned(UUID id) {
        gone.remove(id);
        unsaved.remove(id);
        confirmed.remove(id);
    }

    private void track() {
        stores.clear();
        for (var record : records) for (var side : sides(record))
            if (side.contains("pos", Tag.TAG_LONG)) stores.put(side.getUUID("id"), BlockPos.of(side.getLong("pos")));
        present.keySet().retainAll(stores.keySet());
    }

    /**
     * Replays what can be proven. A transfer waits while one side is unloaded, and is held without changes if the
     * stock no longer matches or a side left with its older stock. Later transfers of that side wait behind it.
     */
    boolean recover(ServerLevel level) {
        blocked.clear();
        if (!usable || pending.isEmpty()) return usable;
        boolean retired = false;
        for (var record : List.copyOf(pending)) {
            long sequence = record.getLong("last");
            var states = new LinkedHashMap<CompoundTag, Settlement.Side>();
            var open = new HashSet<UUID>();
            for (var side : sides(record)) {
                var id = side.getUUID("id");
                var state = state(level, side, sequence);
                states.put(side, state);
                if (!state.settled()) open.add(id);
                if (find(level, side) != null) returned(id);
            }
            switch (Settlement.of(states.values(), open.stream().anyMatch(blocked::contains))) {
                case RETIRE -> {
                    pending.remove(record);
                    if (!finished.contains(sequence)) {
                        records.remove(record);
                        retired = true;
                    }
                }
                case WAIT -> {}
                case HOLD -> {
                    blocked.addAll(open);
                    if (states.values().stream().anyMatch(Settlement.Side::suspicious) && reported.add(sequence))
                        LOGGER.error("Held squad transfer, no items moved. {}", describe(level, record));
                }
                case REPLAY -> {
                    int count = 0;
                    for (var entry : states.entrySet()) {
                        if (entry.getValue() != Settlement.Side.LAGGING) continue;
                        var place = find(level, entry.getKey());
                        replay(level, place, entry.getKey()).orElseThrow().forEach(place::set);
                        place.stamp(sequence);
                        count++;
                    }
                    finished.add(sequence);
                    // Keep the record. The next session retires it after reading both sides from the save.
                    // A departed side could still load from an older save, so keep checking for it.
                    if (!states.containsValue(Settlement.Side.LEFT)) pending.remove(record);
                    replayed++;
                    LOGGER.warn("Finished interrupted squad transfer {} on {} side(s)", sequence, count);
                }
            }
        }
        if (retired) {
            track();
            compact();
        }
        return usable;
    }

    /** One line per unsettled transfer. Reads the world and changes nothing. */
    List<String> diagnose(ServerLevel level) {
        return pending.stream().map(record -> describe(level, record)).toList();
    }

    private Settlement.Side state(ServerLevel level, CompoundTag side, long sequence) {
        var place = find(level, side);
        if (place != null) {
            if (place.sequence() >= sequence) return Settlement.Side.CURRENT;
            return replay(level, place, side).isPresent() ? Settlement.Side.LAGGING : Settlement.Side.CHANGED;
        }
        var id = side.getUUID("id");
        // Barrels do not move. A loaded chunk without this barrel shows that it is gone.
        boolean absent = side.contains("pos", Tag.TAG_LONG) && loaded(level, BlockPos.of(side.getLong("pos"))) != null;
        var left = gone.get(id);
        if (left == null) return absent ? Settlement.Side.UNKNOWN : Settlement.Side.AWAY;
        if (left < sequence) return Settlement.Side.LOST;
        return confirmed.contains(id) || absent && !unsaved.contains(id) ? Settlement.Side.ERASED : Settlement.Side.LEFT;
    }

    private String describe(ServerLevel level, CompoundTag record) {
        long sequence = record.getLong("last");
        var text = new StringBuilder("transfer ").append(sequence);
        for (var side : sides(record)) {
            var state = state(level, side, sequence);
            text.append("; ").append(side.contains("pos", Tag.TAG_LONG)
                    ? "barrel " + BlockPos.of(side.getLong("pos")).toShortString()
                    : "soldier " + side.getUUID("id")).append(' ').append(state);
            if (state.settled()) continue;
            var place = find(level, side);
            for (var tag : side.getList("slots", Tag.TAG_COMPOUND)) {
                var change = (CompoundTag) tag;
                int slot = change.getInt("slot");
                text.append(", slot ").append(slot)
                        .append(" before ").append(name(level, change.getCompound("before")))
                        .append(" after ").append(name(level, change.getCompound("after")));
                if (place != null) text.append(" found ").append(place.get(slot));
            }
        }
        return text.toString();
    }

    private static String name(ServerLevel level, CompoundTag tag) {
        return stack(level, tag).map(ItemStack::toString).orElse("unreadable item");
    }

    private static List<CompoundTag> sides(CompoundTag record) {
        return record.getList("at", Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).toList();
    }

    private CompoundTag departure(UUID id, long sequence) {
        var tag = new CompoundTag();
        tag.putLong("last", last);
        tag.putUUID("gone", id);
        tag.putLong("sequence", sequence);
        return tag;
    }

    private CompoundTag saved(Set<UUID> ids) {
        var list = new ListTag();
        for (var id : ids) list.add(NbtUtils.createUUID(id));
        var tag = new CompoundTag();
        tag.putLong("last", last);
        tag.put("saved", list);
        return tag;
    }

    /** Replaces the log with these transfers and the departures they still refer to. */
    private void rewrite(List<CompoundTag> remaining) throws IOException {
        var ids = remaining.stream().flatMap(record -> sides(record).stream())
                .map(side -> side.getUUID("id")).collect(Collectors.toSet());
        var frames = new ArrayList<byte[]>();
        var header = new CompoundTag();
        header.putLong("last", last);
        frames.add(encode(header));
        for (var entry : gone.entrySet())
            if (ids.contains(entry.getKey())) frames.add(encode(departure(entry.getKey(), entry.getValue())));
        var kept = new HashSet<>(confirmed);
        kept.retainAll(ids);
        if (!kept.isEmpty()) frames.add(encode(saved(kept)));
        for (var record : remaining) frames.add(encode(record));
        log.replace(frames);
        gone.keySet().retainAll(ids);
        unsaved.retainAll(ids);
        confirmed.retainAll(ids);
    }

    private void compact() {
        try {
            rewrite(records);
        } catch (IOException failure) {
            // The previous file is intact. Its settled records are recognized again next time.
            LOGGER.warn("Could not compact the squad transfer log", failure);
        }
    }

    private Place find(ServerLevel level, CompoundTag side) {
        var id = side.getUUID("id");
        // Still holds its inventory, although a dying soldier no longer counts as alive.
        if (departing != null && departing.id().equals(id)) return departing;
        if (!side.contains("pos", Tag.TAG_LONG))
            return level.getEntity(id) instanceof Responder member && member.isAlive() ? new Hand(member) : null;
        var pos = BlockPos.of(side.getLong("pos"));
        var chunk = loaded(level, pos);
        return chunk != null && chunk.getBlockEntity(pos) instanceof BarrelBlockEntity barrel
                && barrel.getPersistentData().hasUUID(STORE_ID) && new Store(barrel).id().equals(id)
                ? new Store(barrel) : null;
    }

    /** Never waits for a chunk that is still loading. */
    private static LevelChunk loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** The recorded result, if every touched slot still holds the recorded stock. */
    private static Optional<Map<Integer, ItemStack>> replay(ServerLevel level, Place place, CompoundTag side) {
        var result = new LinkedHashMap<Integer, ItemStack>();
        for (var tag : side.getList("slots", Tag.TAG_COMPOUND)) {
            var change = (CompoundTag) tag;
            int slot = change.getInt("slot");
            var before = stack(level, change.getCompound("before"));
            var after = stack(level, change.getCompound("after"));
            if (before.isEmpty() || after.isEmpty() || !ItemStack.matches(place.get(slot), before.get()))
                return Optional.empty();
            result.put(slot, after.get());
        }
        return Optional.of(result);
    }

    // Unlike ItemStack.parseOptional, an unreadable item is a failure and never an empty slot.
    private static Optional<ItemStack> stack(ServerLevel level, CompoundTag tag) {
        if (tag.isEmpty()) return Optional.of(ItemStack.EMPTY);
        return ItemStack.CODEC.parse(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), tag).result();
    }

    private static byte[] encode(CompoundTag tag) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            NbtIo.write(tag, out);
        }
        return bytes.toByteArray();
    }

    private static CompoundTag decode(byte[] frame) throws IOException {
        try (var in = new DataInputStream(new ByteArrayInputStream(frame))) {
            return NbtIo.read(in);
        }
    }
}
