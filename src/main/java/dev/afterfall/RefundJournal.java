package dev.afterfall;

import dev.afterfall.SettlementRoster.Settlement;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;

/** Single server writer. The journal commits cancellation before any inventory grant.
 * Retain both sides across saves. Neither an empty hand nor terrain proves non-payment. */
final class RefundJournal {
    record Credit(UUID site, UUID founder, UUID order, UUID donor, int x, int y, int z, int stone, boolean retired) {
        Credit {
            if (stone < 1 || stone > (retired ? 2 : 3)) throw new IllegalArgumentException("Invalid return");
        }

        String stamp() {
            return "v1|" + site + "|" + founder + "|" + order + "|" + donor + "|" + x + "|" + y + "|" + z
                    + "|" + stone + "|" + retired;
        }

        static Credit read(Path file, Settlement home) throws IOException {
            if (Files.size(file) > 256) throw new IOException("Oversized credit");
            String text = Files.readString(file);
            String[] v = text.split("\\|");
            var c = new Credit(home.id(), home.owner(), UUID.fromString(v[3]), UUID.fromString(v[4]),
                    Integer.parseInt(v[5]), Integer.parseInt(v[6]), Integer.parseInt(v[7]),
                    Integer.parseInt(v[8]), Boolean.parseBoolean(v[9]));
            if (!text.equals(c.stamp()) || !file.getFileName().toString().equals(c.order + ".credit")
                    || Math.hypot((double)c.x - home.x(), (double)c.z - home.z()) > 32)
                throw new IOException("Mismatched credit");
            return c;
        }
    }

    private Path root;
    private final Map<UUID, Map<UUID, Credit>> entries = new HashMap<>();
    private final Set<UUID> held = new HashSet<>();

    boolean held(Settlement site) { return held.contains(site.id()); }

    boolean recorded(Settlement site, UUID order) {
        return entries.getOrDefault(site.id(), Map.of()).containsKey(order);
    }

    private void hold(UUID id, Exception error) {
        held.add(id);
        com.mojang.logging.LogUtils.getLogger().error("Cannot reconcile sponsor returns for {}", id, error);
    }

    void attach(Path directory, SettlementData data) {
        if (root != null) return;
        root = directory.resolve("refunds");
        for (var home : data.settlements()) {
            if (data.losses.contains(home.owner()) || home.kind() != SettlementRoster.Owner.FACTION) continue;
            Path folder = root.resolve(home.id().toString());
            if (Files.notExists(folder)) continue;
            try (var files = Files.newDirectoryStream(folder, "*.credit")) {
                var rows = new TreeMap<UUID, Credit>();
                for (Path file : files) {
                    var credit = Credit.read(file, home);
                    if (rows.putIfAbsent(credit.order, credit) != null) throw new IOException("Duplicate credit");
                }
                entries.put(home.id(), rows);
                for (var credit : rows.values()) {
                    if (!data.reconcileReturn(credit)) throw new IOException("Inconsistent sponsor balance");
                }
            } catch (IOException | RuntimeException error) {
                hold(home.id(), error);
            }
        }
    }

    boolean commit(Credit credit) {
        if (held.contains(credit.site)) return false;
        var rows = entries.computeIfAbsent(credit.site, k -> new TreeMap<>());
        var existing = rows.get(credit.order);
        if (existing != null) return existing.equals(credit);
        if (root != null) {
            try {
                var folder = Files.createDirectories(root.resolve(credit.site.toString()));
                var draft = Files.createTempFile(folder, "refund-", ".tmp");
                var bytes = ByteBuffer.wrap(credit.stamp().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                try (var out = FileChannel.open(draft, StandardOpenOption.WRITE)) {
                    while (bytes.hasRemaining()) out.write(bytes);
                    out.force(true);
                }
                // A hard link publishes a complete record without replacing an existing order.
                Files.createLink(folder.resolve(credit.order + ".credit"), draft);
                Files.delete(draft);
            } catch (IOException | RuntimeException error) {
                hold(credit.site, error);
                return false;
            }
        }
        rows.put(credit.order, credit);
        return true;
    }

    // The callback must deliver exactly the requested stack or leave the hand unchanged.
    // The marker belongs to the same player save as the stack, including after death/slot changes.
    int redeem(Settlement site, UUID owner, CompoundTag player, Predicate<Credit> nearby, IntPredicate deliver) {
        if (held(site)) return 0;
        for (var c : entries.getOrDefault(site.id(), Map.of()).values()) {
            if (!c.donor.equals(owner) || !site.owner().equals(c.founder) || !nearby.test(c)) continue;
            String key = "afterfall.refund." + c.site + "." + c.order;
            if (player.contains(key)) {
                if (!player.getString(key).equals(c.stamp())) return -1;
                continue;
            }
            if (!deliver.test(c.stone)) return -1;
            player.putString(key, c.stamp());
            return c.stone;
        }
        return 0;
    }
}
