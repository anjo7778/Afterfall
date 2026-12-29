package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.SettlementRoster.Settlement;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Server-thread only. No chunk access, terrain repair, item spawning or elapsed-time simulation. */
final class DeliveryReceipts {
    static final class UncertainPlacement extends RuntimeException {}
    private final Set<UUID> held = new HashSet<>();
    private Path root;

    // A restored unused permit can predate a durable payment. Keep the hold even if the permit is revoked.
    private final java.util.Map<UUID,UUID> permitHolds=new java.util.LinkedHashMap<>();

    boolean held(Settlement site) { return held.contains(site.id()) || permitHolds.containsKey(site.id()); }

    void savePermitHolds(net.minecraft.nbt.CompoundTag tag) {
        if(permitHolds.isEmpty()) return;
        var rows=new net.minecraft.nbt.CompoundTag();
        permitHolds.forEach((site,order)->rows.putUUID(site.toString(),order));
        tag.put("RainPaymentHolds",rows);
    }

    void loadPermitHolds(net.minecraft.nbt.CompoundTag tag,SettlementData data) {
        if(!tag.contains("RainPaymentHolds")) return;
        if(!(tag.get("RainPaymentHolds") instanceof net.minecraft.nbt.CompoundTag rows))
            throw new IllegalArgumentException("Invalid rain holds");
        for(String key:rows.getAllKeys()) {
            var site=data.settlement(UUID.fromString(key));
            if(site==null || site.kind()!=SettlementRoster.Owner.PLAYER || !rows.hasUUID(key)
                    || permitHolds.putIfAbsent(site.id(),rows.getUUID(key))!=null)
                throw new IllegalArgumentException("Invalid held rain permit");
        }
    }

    private void checkPermit(Settlement site,SettlementData data) {
        var plot=data.governors.rainPlot(site);
        if(plot==null || permitHolds.containsKey(site.id())) return;
        try {
            var directory=folder(site,plot);
            if(Files.notExists(directory)) return;
            for(int i=0;i<plot.plan().cells.size();i++) {
                if(!absent(directory.resolve(i+".paid")) || !absent(directory.resolve(i+".pending")))
                    throw new IOException("Unconsumed rain permit has delivery records");
            }
        } catch(IOException | SecurityException failure) {
            permitHolds.put(site.id(),plot.id());
            data.setDirty();
            hold(site,failure);
        }
    }

    private void hold(Settlement site, Exception cause) {
        held.add(site.id());
        LogUtils.getLogger().error("Construction held at {}. Preserve stock and inspect delivery receipts.",site.id(),cause);
    }

    private Path folder(Settlement site, Construction.Order order) {
        return root.resolve(site.id().toString()).resolve(order.id().toString());
    }

    // Match exactly against the older ledger before touching its stock. No worker or citizen recreation.
    static byte[] proof(Settlement site, Depot stock) {
        var order=site.queue().getFirst();
        return String.join("|","delivery-v1",site.id().toString(),site.kind().name(),site.owner().toString(),
                order.id().toString(),order.plan().key,order.x()+","+order.y()+","+order.z(),
                Integer.toString(Construction.completed(site)),SettlementData.required(site).name(),
                stock.x()+","+stock.y()+","+stock.z(),stock.sponsor().map(UUID::toString).orElse("-"),
                stock.stone()+","+stock.logs()+","+stock.planks()).getBytes(StandardCharsets.UTF_8);
    }

    private static boolean absent(Path file) throws IOException {
        if (Files.notExists(file)) return true;
        if (!Files.isRegularFile(file)) throw new IOException("Inaccessible receipt");
        return false;
    }

    boolean record(Settlement site, Depot stock, BooleanSupplier place) {
        if (held(site)) return false;
        if (root==null) return place.getAsBoolean(); // detached unit data
        var dir=folder(site,site.queue().getFirst());
        String cell=Integer.toString(Construction.completed(site));
        var intent=dir.resolve(cell+".pending");
        var paid=dir.resolve(cell+".paid");
        try {
            Files.createDirectories(dir);
            if (!absent(paid)) throw new IOException("Duplicate delivery");
            try (var out=FileChannel.open(intent,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                var bytes=ByteBuffer.wrap(proof(site,stock));
                while(bytes.hasRemaining()) out.write(bytes);
                out.force(true);
            }
            boolean accepted;
            try {
                accepted=place.getAsBoolean();
            } catch (UncertainPlacement changed) {
                hold(site,changed);
                return false; // Keep the pending receipt. No automatic retry, debit or terrain edit.
            } catch (RuntimeException failure) {
                hold(site,failure);
                throw failure;
            }
            if (!accepted) {
                Files.delete(intent);
                return false;
            }
            // A crash before this rename is ambiguous. Do not guess from air or matching blocks.
            Files.move(intent,paid,StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException | SecurityException failure) {
            hold(site,failure);
            return false;
        }
    }

    void attach(Path directory, SettlementData data, java.util.function.BiPredicate<Settlement,Depot> apply) {
        if (root!=null) return;
        root=directory;
        for (var site:data.settlements()) {
            if (data.losses.contains(site.owner())) continue;
            if(site.queue().isEmpty()) checkPermit(site,data);
            if(site.queue().isEmpty() || permitHolds.containsKey(site.id())) continue;
            try {
                reconcile(site,data,apply);
            } catch (IOException | RuntimeException failure) {
                hold(site,failure);
            }
        }
    }

    // Only release the suffix after a verified interrupted attempt. Never infer use from terrain.
    int uncertainThrough(Settlement site, Depot depot) {
        if (!held(site) || root==null) return -1;
        var order=site.queue().getFirst();
        int cell=Construction.completed(site);
        var directory=folder(site,order);
        try {
            var file=directory.resolve(cell+".pending");
            if (absent(file)) {
                if (absent(directory.resolve(cell+".paid"))) {
                    boolean later=false;
                    for(int i=cell+1;i<order.plan().cells.size();i++) {
                        if (!absent(directory.resolve(i+".paid")) || !absent(directory.resolve(i+".pending"))) later=true;
                    }
                    if (!later) {
                        // Storage failed before a placement was attempted. Retry the unchanged job.
                        if (java.nio.file.Files.isDirectory(directory) && java.nio.file.Files.isWritable(directory))
                            held.remove(site.id());
                        return -1;
                    }
                }
                return order.plan().cells.size(); // inconsistent paid receipt, no refund
            }
            var expected=proof(site,depot);
            if (Files.size(file)!=expected.length || !java.util.Arrays.equals(expected, Files.readAllBytes(file)))
                return order.plan().cells.size();
            for(int i=cell;i<order.plan().cells.size();i++) {
                if (!absent(directory.resolve(i+".paid")) || (i>cell && !absent(directory.resolve(i+".pending"))))
                    return order.plan().cells.size();
            }
            return cell+1;
        } catch (IOException | SecurityException unavailable) {
            return -1; // Retry once storage is readable.
        }
    }

    void retired(Settlement site) { held.remove(site.id()); }

    private void reconcile(Settlement initial, SettlementData data, java.util.function.BiPredicate<Settlement,Depot> apply) throws IOException {
        for (var order:initial.queue()) {
            var dir=folder(initial,order);
            if (Files.notExists(dir)) continue;
            // Every cell beyond the persisted prefix needs a contiguous receipt.
            int first=order.equals(initial.queue().getFirst()) ? Construction.completed(initial) : 0;
            for (int i=first;i<order.plan().cells.size();i++) {
                var paid=dir.resolve(i+".paid");
                if (!absent(dir.resolve(i+".pending"))) throw new IOException("Uncertain placement");
                if (absent(paid)) continue;
                var site=data.settlement(initial.id());
                var depot=data.depot(site);
                if (site.queue().isEmpty() || !order.equals(site.queue().getFirst())
                        || Construction.completed(site)!=i || depot==null
                        || depot.count(SettlementData.required(site))<1)
                    throw new IOException("Delivery gap or missing stock");
                byte[] expected=proof(site,depot);
                if (Files.size(paid)!=expected.length || !java.util.Arrays.equals(expected,Files.readAllBytes(paid)))
                    throw new IOException("Receipt does not match site, bill or stock");
                if (!apply.test(site,depot)) throw new IOException("Cannot advance paid work");
            }
        }
    }
}
