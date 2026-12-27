package dev.afterfall;

import static dev.afterfall.Construction.*;

import dev.afterfall.SettlementRoster.Settlement;
import java.util.Optional;
import java.util.UUID;

/** Stock includes cargo in transit and prepared cells. It never also exists in an entity inventory. */
record Depot(int x, int y, int z, int stone, int logs, int planks, Optional<UUID> worker, boolean carrying,
             int prepared, Optional<UUID> sponsor) {
    Depot(int x, int y, int z, int stone, int logs, int planks, Optional<UUID> worker, boolean carrying) {
        this(x, y, z, stone, logs, planks, worker, carrying, 0, Optional.empty());
    }

    Depot {
        if (stone < 0 || stone > 32 || logs < 0 || logs > LIMIT * 8 || planks < 0 || planks > 64
                || prepared < 0 || (prepared > 0 && carrying)
                || (worker.isEmpty() && (carrying || prepared > 0 || sponsor.isPresent()))) throw new IllegalArgumentException("Invalid delivery");
    }

    int count(Material material) {
        return switch (material) {
            case COBBLESTONE -> stone;
            case OAK_LOG -> logs;
            case OAK_PLANKS -> planks;
        };
    }

    Depot supply(Settlement site, Material material, int offered) {
        int bill = 0;
        for (int i = 0; i < site.queue().size(); i++) {
            bill += site.queue().get(i).plan().remaining(material, i == 0 ? completed(site) : 0);
        }
        int accepted = Math.min(offered, bill - count(material));
        return accepted > 0 ? change(material, accepted) : this;
    }

    private Depot change(Material material, int delta) {
        return new Depot(x, y, z, stone + (material == Material.COBBLESTONE ? delta : 0),
                logs + (material == Material.OAK_LOG ? delta : 0),
                planks + (material == Material.OAK_PLANKS ? delta : 0), worker, carrying, prepared, sponsor);
    }

    Depot withdraw(Material material) {
        if (worker.isPresent() || count(material) == 0) return this;
        return change(material, -count(material));
    }

    Depot assign(Optional<UUID> id) {
        return worker.equals(id) ? this : new Depot(x, y, z, stone, logs, planks, id, false);
    }

    boolean ready() {
        return carrying || prepared > 0;
    }

    // Reservations are a prefix of the active order, starting at its next unplaced cell.
    boolean covers(Settlement site, int length) {
        if (site.queue().isEmpty()) return false;
        var cells = site.queue().getFirst().plan().cells;
        int first = completed(site);
        if (length < 0 || length > cells.size() - first) return false;
        int[] used = new int[Material.values().length];
        for (int i = first; i < first + length; i++) {
            var material = cells.get(i).material();
            if (++used[material.ordinal()] > count(material)) return false;
        }
        return true;
    }

    Depot prepare(Settlement site) {
        if (worker.isEmpty() || !covers(site, prepared + 1)) return this;
        // An existing trip supplies the first cell. It cannot also be picked up on return.
        return new Depot(x, y, z, stone, logs, planks, worker, false, prepared + 1, sponsor);
    }

    Depot pickup(Material material) {
        if (worker.isEmpty() || ready() || count(material) == 0) return this;
        return new Depot(x, y, z, stone, logs, planks, worker, true, 0, sponsor);
    }

    // A successful delivery can outlive its worker assignment or in-flight flag on disk.
    Depot payRecorded(Material material) {
        if (count(material) < 1) throw new IllegalStateException("Receipt missing stock");
        return new Depot(x, y, z, stone, logs, planks, worker, false, Math.max(0, prepared - 1), sponsor)
                .change(material, -1);
    }

    Depot delivered(Material material) {
        if (!ready() || count(material) == 0) throw new IllegalStateException("No delivery");
        return payRecorded(material);
    }
}
