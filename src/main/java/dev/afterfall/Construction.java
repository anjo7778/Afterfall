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
    record Cell(int dx, int dy, int dz, Material material, char symbol) {}

    enum Plan {
        BARRICADE_V1("afterfall:barricade_v1", "CCC"),
        SHELTER_V1("afterfall:shelter_v1", "L.L/.../L.L", "L.L/.../L.L", "PPP/PPP/PPP"),
        HOUSE_V1("afterfall:house_v1", "LCCCL/C...C/C...C/C...C/LC.CL",
                "LPVPL/V...V/P...P/V...V/LP.PL", "PPPPP/PPPPP/PPPPP/PPPPP/PPPPP"),
        KITCHEN_V1("afterfall:kitchen_v1", "LBSBL/...../L...L", "L...L/...../L...L",
                "PPPPP/PPPPP/PPPPP"),
        FARM_V1("afterfall:farm_v1", "HK.KH/KM.MK/MM.KK/KM.MK/HK.DH"),
        WELL_V1("afterfall:well_v1", "CCC/LWL/C.C", ".../L.L/...", "PPP/PPP/PPP"),
        PURIFIER_V1("afterfall:purifier_v1", "CIC/WUW/...", "CIC/.../..."),
        WAREHOUSE_V1("afterfall:warehouse_v1", "LBBBL/B...B/B...B/B...B/L...L",
                "L...L/...../...../...../L...L", "PPPPP/PPPPP/PPPPP/PPPPP/PPPPP"),
        WORKSHOP_V1("afterfall:workshop_v1", "LUTAL/...../L...L", "L...L/...../L...L",
                "PPPPP/PPPPP/PPPPP"),
        WATCHTOWER_V1("afterfall:watchtower_v1", "LJL/.L./L.L", "LJL/.L./L.L", "LJL/.L./L.L",
                "PJP/PPP/PPP", "F.F/F.F/FFF"),
        WALL_V1("afterfall:wall_v1", "CCCCC", "CCCCC", "C.C.C"),
        GATE_V1("afterfall:gate_v1", "CLGLC", "CL.LC", ".PPP."),
        CLINIC_V1("afterfall:clinic_v1", "LCCCL/C...C/C...C/C...C/LC.CL",
                "LVRVL/V...V/P...P/V...V/LN.NL", "NNRNN/NNRNN/NRRRN/NNRNN/NNRNN"),
        TRADING_POST_V1("afterfall:trading_post_v1", "L...L/.BQB./L...L", "L...L/...../L...L",
                "RNRNR/RNRNR/RNRNR"),
        GUARD_STATION_V1("afterfall:guard_station_v1", "LCCCL/C...C/LF.FL", "L.I.L/...../L...L",
                "PPPPP/PPPPP/PPPPP");
        final String key;
        final List<Cell> cells;
        final int width;
        final int depth;
        final int height;
        final int stoneCost;
        final int timberCost;

        Plan(String key, String... layers) {
            this.key = key;
            width = layers[0].split("/")[0].length();
            depth = layers[0].split("/").length;
            if (width % 2 == 0 || depth % 2 == 0) throw new IllegalArgumentException(key);
            height = layers.length;
            var steps = new ArrayList<Cell>();
            for (int y = 0; y < height; y++) {
                String[] rows = layers[y].split("/");
                if (rows.length != depth) throw new IllegalArgumentException(key);
                for (int z = 0; z < depth; z++) {
                    if (rows[z].length() != width) throw new IllegalArgumentException(key);
                    for (int x = 0; x < width; x++) {
                        char symbol = rows[z].charAt(x);
                        if (symbol == '.') continue;
                        Material material = switch (symbol) {
                            case 'C', 'U', 'W', 'S', 'I', 'A' -> Material.COBBLESTONE;
                            case 'L' -> Material.OAK_LOG;
                            case 'P', 'V', 'G', 'F', 'J', 'N', 'R', 'K', 'M', 'D', 'H', 'T', 'Q', 'B' -> Material.OAK_PLANKS;
                            default -> throw new IllegalArgumentException(key);
                        };
                        steps.add(new Cell(x - width / 2, y, z - depth / 2, material, symbol));
                    }
                }
            }
            // The backing posts must exist before ladder placement. Preserve the v1 checkpoint order.
            steps.sort(java.util.Comparator.comparingInt(cell -> cell.symbol() == 'J' ? 1 : 0));
            cells = List.copyOf(steps);
            stoneCost = remaining(Material.COBBLESTONE, 0);
            timberCost = remaining(Material.OAK_LOG, 0) + (remaining(Material.OAK_PLANKS, 0) + 3) / 4;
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
            return id.equals(other.id) || (Math.abs(x - other.x) <= plan.width / 2 + other.plan.width / 2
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
