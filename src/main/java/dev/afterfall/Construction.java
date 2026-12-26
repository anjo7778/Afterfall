package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Immutable, versioned plans. A saved index always addresses the same cell and material. */
final class Construction {
    static final int LIMIT = 4;

    enum Material { COBBLESTONE, OAK_LOG, OAK_PLANKS }
    record Cell(int dx, int dy, int dz, Material material) {}

    enum Plan {
        BARRICADE_V1("afterfall:barricade_v1", "CCC"),
        SHELTER_V1("afterfall:shelter_v1", "L.L/.../L.L", "L.L/.../L.L", "PPP/PPP/PPP");
        final String key;
        final List<Cell> cells;
        final int depth;
        final int height;

        Plan(String key, String... layers) {
            this.key = key;
            depth = layers[0].split("/").length;
            height = layers.length;
            var steps = new ArrayList<Cell>();
            for (int y = 0; y < height; y++) {
                String[] rows = layers[y].split("/");
                if (rows.length != depth) throw new IllegalArgumentException(key);
                for (int z = 0; z < depth; z++) {
                    if (rows[z].length() != 3) throw new IllegalArgumentException(key);
                    for (int x = 0; x < 3; x++) {
                        char symbol = rows[z].charAt(x);
                        if (symbol == '.') continue;
                        Material material = switch (symbol) {
                            case 'C' -> Material.COBBLESTONE;
                            case 'L' -> Material.OAK_LOG;
                            case 'P' -> Material.OAK_PLANKS;
                            default -> throw new IllegalArgumentException(key);
                        };
                        steps.add(new Cell(x - 1, y, z - depth / 2, material));
                    }
                }
            }
            cells = List.copyOf(steps);
        }

        int remaining(Material material, int completed) {
            return (int) cells.stream().skip(completed).filter(c -> c.material() == material).count();
        }
    }

    record Order(UUID id, Plan plan, int x, int y, int z) {
        Order {
            if (id == null || plan == null || Math.abs((long) x) > 30_000_000
                    || Math.abs((long) z) > 30_000_000 || y < -2048 || y > 2047) {
                throw new IllegalArgumentException("Invalid site");
            }
        }

        Project at(int completed) {
            return new Project(id, plan.key, completed, plan.cells.size());
        }

        boolean conflicts(Order other) {
            return id.equals(other.id) || (Math.abs(x - other.x) < 3
                    && Math.abs(z - other.z) <= plan.depth / 2 + other.plan.depth / 2
                    && y < other.y + other.plan.height && other.y < y + plan.height);
        }
    }

    static void validate(List<Order> queue, Optional<Project> project) {
        if (queue.isEmpty()) return;
        var current = project.orElseThrow();
        if (queue.size() > LIMIT || current.completed() >= current.required()
                || !current.equals(queue.getFirst().at(current.completed()))) {
            throw new IllegalArgumentException("Inconsistent construction progress");
        }
        for (int i = 0; i < queue.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (queue.get(i).conflicts(queue.get(j))) throw new IllegalArgumentException("Site conflict");
            }
        }
    }

    static Settlement enqueue(Settlement site, Order order) {
        if (site.queue().size() >= LIMIT || (site.queue().isEmpty() && site.project().isPresent())
                || site.queue().stream().anyMatch(order::conflicts)) return site;
        var queue = new ArrayList<>(site.queue());
        queue.add(order);
        return updated(site, queue, completed(site));
    }

    static Settlement cancel(Settlement site, int index) {
        if (index < 0 || index >= site.queue().size()) return site;
        var queue = new ArrayList<>(site.queue());
        queue.remove(index);
        return updated(site, queue, index == 0 ? 0 : completed(site));
    }

    static int completed(Settlement site) {
        return site.project().map(Project::completed).orElse(0);
    }

    static Settlement next(Settlement site, Project expected, Material offered) {
        if (site.queue().isEmpty() || !site.project().orElseThrow().equals(expected)) return site;
        var order = site.queue().getFirst();
        if (order.plan.cells.get(expected.completed()).material() != offered) return site;
        int done = expected.completed() + 1;
        return done == expected.required() ? cancel(site, 0) : updated(site, site.queue(), done);
    }

    private static Settlement updated(Settlement site, List<Order> queue, int done) {
        var project = queue.isEmpty() ? Optional.<Project>empty() : Optional.of(queue.getFirst().at(done));
        return new Settlement(site.id(), site.kind(), site.owner(), site.x(), site.z(), project, queue);
    }

    private Construction() {}
}
