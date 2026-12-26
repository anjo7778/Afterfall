package dev.afterfall;

import static dev.afterfall.Construction.*;

import dev.afterfall.SettlementRoster.Settlement;
import java.util.Optional;
import java.util.UUID;

/** Stock includes the single item in transit. It never also exists in an entity inventory. */
record Depot(int x, int y, int z, int stone, int logs, int planks, Optional<UUID> worker, boolean carrying) {
    Depot {
        if (stone < 0 || stone > LIMIT * 3 || logs < 0 || logs > LIMIT * 8 || planks < 0 || planks > LIMIT * 9
                || (worker.isEmpty() && carrying)) throw new IllegalArgumentException("Invalid delivery");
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
                planks + (material == Material.OAK_PLANKS ? delta : 0), worker, carrying);
    }

    Depot withdraw(Material material) {
        if (worker.isPresent() || count(material) == 0) return this;
        return change(material, -count(material));
    }

    Depot assign(Optional<UUID> id) {
        return worker.equals(id) ? this : new Depot(x, y, z, stone, logs, planks, id, false);
    }

    Depot pickup(Material material) {
        if (worker.isEmpty() || carrying || count(material) == 0) return this;
        return new Depot(x, y, z, stone, logs, planks, worker, true);
    }

    Depot delivered(Material material) {
        if (!carrying || count(material) == 0) throw new IllegalStateException("No delivery");
        return new Depot(x, y, z, stone, logs, planks, worker, false).change(material, -1);
    }
}
