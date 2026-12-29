package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/** Per-world confirmed removals only. No entity searches, death guesses, item grants or chunk tickets. */
final class ResidentLosses {
    private final Set<UUID> confirmed = new LinkedHashSet<>();
    private final Set<UUID> pending = new LinkedHashSet<>();
    private Path root, witness;
    boolean contains(UUID id) { return confirmed.contains(id); }

    static void joining(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof AbstractVillager resident)) return;
        var server = level.getServer();
        if (!server.isSingleplayer() || !server.isSameThread() || server.overworld()==null) return;
        if (SettlementData.confirmedDead(server, resident.getUUID()))
            event.setCanceled(true);
    }

    void load(CompoundTag tag) {
        if (!tag.contains("ConfirmedResidentDeaths")) return;
        if (!(tag.get("ConfirmedResidentDeaths") instanceof ListTag ids))
            throw new IllegalArgumentException("Invalid resident death records");
        for (var item : ids) confirmed.add(NbtUtils.loadUUID(item));
    }

    void save(CompoundTag tag) {
        if (confirmed.isEmpty()) return;
        var ids = new ListTag();
        for (var id : confirmed) ids.add(NbtUtils.createUUID(id));
        tag.put("ConfirmedResidentDeaths", ids);
    }

    private static String proof(UUID id) { return "afterfall-resident-killed-v1 " + id; }

    void validate(Path directory, Path witnessDirectory, SettlementData data) {
        if (root != null) return;
        root = directory;
        witness = witnessDirectory;
        var history = new HashSet<UUID>();
        var markers = new HashSet<UUID>();
        // Read both even on error. Verified identities still gate stale joins on a held world.
        boolean validHistory = read(witness, history);
        boolean validMarkers = read(root, markers);
        int before = confirmed.size();
        confirmed.addAll(history);
        confirmed.addAll(markers);
        if (!validHistory || !validMarkers) {
            data.holdForReview();
            return;
        }
        for (var id : confirmed) {
            if (!history.contains(id) || !markers.contains(id)) pending.add(id);
        }
        if (before != confirmed.size() || !pending.isEmpty()) data.setDirty();
    }

    private boolean checkedHeld;

    // Decode failed before validation. Cache verified IDs only, without activating or scheduling repairs.
    void readHeld(Path world) {
        if (root != null || checkedHeld) return;
        checkedHeld = true;
        read(world.resolve("afterfall_resident_history"), confirmed);
        read(world.resolve("data/afterfall_resident_deaths"), confirmed);
    }

    private static boolean read(Path root, Set<UUID> present) {
        try {
            boolean invalid = false;
            if (!Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid death directory");
                try (var records = Files.newDirectoryStream(root, "*.dead")) {
                    for (var file : records) {
                        try {
                            String name = file.getFileName().toString();
                            if (name.length()!=41 || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                                throw new IOException("Invalid death marker");
                            var id = UUID.fromString(name.substring(0,36));
                            if (!name.equals(id+".dead") || Files.size(file)!=proof(id).length()
                                    || !proof(id).equals(Files.readString(file)))
                                throw new IOException("Invalid death proof");
                            present.add(id);
                        } catch (IOException | IllegalArgumentException badRecord) {
                            // Still collect other independently verified deaths for the join filter.
                            invalid = true;
                        }
                    }
                }
            }
            if (invalid) throw new IOException("Invalid resident death history");
            return true;
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Resident history unreadable. Settlement simulation held.", error);
            return false;
        }
    }

    void cleanup(SettlementData data, ServerLevel level) {
        for (var id : confirmed) {
            if (data.memberHome(id)!=null) data.residentKilled(id, level.getGameTime());
            // Feature may have been enabled after the overworld loaded.
            if (level.getEntity(id) instanceof AbstractVillager old && old.isAlive()) old.discard();
        }
    }

    void record(UUID id) {
        if (!confirmed.add(id)) return;
        pending.add(id);
        if (root!=null && write(id)) pending.remove(id);
    }

    boolean flushPending() {
        if (root!=null) pending.removeIf(this::write);
        return pending.isEmpty();
    }

    private boolean write(UUID id) {
        // Independent world-local proof first. Always attempt the legacy marker as well.
        boolean witnessed = write(witness, id);
        boolean marked = write(root, id);
        return witnessed && marked;
    }

    private static boolean write(Path root, UUID id) {
        try {
            Files.createDirectories(root);
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid death directory");
            var marker = root.resolve(id+".dead");
            if (!Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) {
                if (Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS) && Files.size(marker)==proof(id).length()
                        && proof(id).equals(Files.readString(marker))) return true;
                throw new IOException("Conflicting death marker");
            }
            var tmp = Files.createTempFile(root, "loss-", ".tmp");
            try {
                try (var out = FileChannel.open(tmp, StandardOpenOption.WRITE)) {
                    var bytes = ByteBuffer.wrap(proof(id).getBytes(StandardCharsets.US_ASCII));
                    while (bytes.hasRemaining()) out.write(bytes);
                    out.force(true);
                }
                Files.move(tmp, root.resolve(id+".dead"), StandardCopyOption.ATOMIC_MOVE);
            } finally { Files.deleteIfExists(tmp); }
            return true;
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().error("Death marker unavailable. Retaining ledger proof and retrying on save.",error);
            return false;
        }
    }
}
