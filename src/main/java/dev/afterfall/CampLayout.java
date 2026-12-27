package dev.afterfall;

import dev.afterfall.Construction.Plan;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Each square is one unseen, ready chunk. Leave two central streets and an outer margin. */
final class CampLayout {
    record Square(int x, int z) {}
    record Lot(Plan plan, int x, int y, int z) {}
    record Pad(int x, int z) {}
    interface Terrain {
        int BLOCKED = Integer.MIN_VALUE;
        int ground(int x, int z);
    }

    static Optional<List<Lot>> arrange(List<Plan> history, List<Square> squares, Terrain terrain) {
        var pads = new ArrayList<Pad>();
        for (var square : squares.stream().distinct().toList()) {
            for (int dx = 1; dx <= 9; dx += 8) for (int dz = 1; dz <= 9; dz += 8) {
                pads.add(new Pad(square.x() * 16 + dx, square.z() * 16 + dz));
            }
        }
        if (history.size() > pads.size()) return Optional.empty();
        var plans = new ArrayList<>(history);
        plans.sort(Comparator.comparingInt((Plan p) -> p.width * p.depth).reversed());
        var lots = new ArrayList<Lot>();
        for (var plan : plans) {
            Lot lot = null;
            for (var it = pads.iterator(); it.hasNext();) {
                lot = fit(plan, it.next(), terrain);
                if (lot != null) {
                    it.remove();
                    break;
                }
            }
            if (lot == null) return Optional.empty();
            lots.add(lot);
        }
        return Optional.of(List.copyOf(lots));
    }

    private static Lot fit(Plan plan, Pad pad, Terrain terrain) {
        for (int x = pad.x(); x + plan.width <= pad.x() + 6; x++) {
            next: for (int z = pad.z(); z + plan.depth <= pad.z() + 6; z++) {
                int y = terrain.ground(x, z);
                if (y == Terrain.BLOCKED) continue;
                for (int dx = 0; dx < plan.width; dx++) for (int dz = 0; dz < plan.depth; dz++) {
                    if (terrain.ground(x + dx, z + dz) != y) continue next;
                }
                return new Lot(plan, x + plan.width / 2, y, z + plan.depth / 2);
            }
        }
        return null;
    }

    private CampLayout() {}
}
