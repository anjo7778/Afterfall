package dev.afterfall;

import dev.afterfall.CampStock.Good;
import dev.afterfall.Construction.Plan;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** A deterministic pair of potential neighbors. No world access or chunk tickets. */
final class CampHistory {
    static final int SPACING = 192;
    enum Condition { NEW, THRIVING, SURVIVING, STRUGGLING, ABANDONED }

    record Site(int column, int row) {
        Site neighbor() { return new Site(column ^ 1, row); }

        long seed(long world) {
            return world ^ (column * 341873128712L) ^ (row * 132897987541L);
        }

        UUID identity(long world, int index) {
            long cell = ((long) column << 32) | (row & 0xffffffffL);
            return new UUID(world ^ cell ^ 0x414654455243414dL, seed(world) + index * 0x9e3779b97f4a7c15L);
        }

        int x(long world) { return column * SPACING + 72 + 16 * new Random(seed(world)).nextInt(4); }
        int z(long world) { return row * SPACING + 72 + 16 * new Random(~seed(world)).nextInt(4); }
    }

    record Past(long day, long abandoned, int residents, Condition condition, CampStock stock, List<Plan> buildings) {}

    // Both partners replay identical transfers up to the first encounter. After that, the
    // encountered site belongs exclusively to the live ledger, even when it unloads.
    static Past at(long world, Site site, long day, long neighborSeen) {
        if (day < 1 || neighborSeen < 0) throw new IllegalArgumentException("Invalid calendar");
        var west = new Site(site.column() & ~1, site.row());
        var a = new Community(west.seed(world));
        var b = new Community(west.neighbor().seed(world));
        var chosen = west.equals(site) ? a : b;
        for (long start = 1; start < day && chosen.people > 0;) {
            // Daily through the first year, progressively coarser periods for old worlds.
            long span = Math.min(day - start, 1 + start / 366);
            if (start < neighborSeen) span = Math.min(span, neighborSeen - start);
            boolean linked = neighborSeen == 0 || start < neighborSeen;
            if (linked || chosen == a) a.gather();
            if (linked || chosen == b) b.gather();
            if (linked && a.people > 0 && b.people > 0) {
                if (!a.trade(b)) b.trade(a);
            }
            if (linked || chosen == a) a.settle(start + span);
            if (linked || chosen == b) b.settle(start + span);
            start += span;
        }
        return chosen.result(day);
    }

    private static final class Community {
        final Random random;
        final int risk;
        final int resources;
        final List<Plan> projects = new ArrayList<>();
        int people = 1;
        int missed;
        long lost;
        CampStock stock;

        Community(long seed) {
            random = new Random(seed);
            risk = 10 + random.nextInt(81);
            int mask = 0;
            for (var good : Good.values()) {
                int chance = switch (good) {
                    case FOOD -> 75;
                    case STONE, TIMBER -> 85;
                    default -> 55;
                };
                if (random.nextInt(100) < chance) mask |= good.bit;
            }
            resources = mask;
            stock = new CampStock(5, 3, 3, 0, false, mask, Long.MAX_VALUE, 0);
        }

        void gather() {
            if (people == 0) return;
            var growth = stock.growth();
            int defense = 6 * growth.count(Plan.BARRICADE_V1) + 8 * growth.count(Plan.WALL_V1)
                    + 10 * growth.count(Plan.WATCHTOWER_V1) + 6 * growth.count(Plan.GUARD_STATION_V1);
            boolean danger = random.nextInt(100) < Math.max(5, risk - defense);
            stock = stock.observe(people, danger ? CampStock.DANGER : resources, 0);
            if (danger) return;
            stock = stock.produce(0);
            var plan = stock.plan();
            for (int i = 0; i < 3 + people; i++) stock = stock.forage(0, plan, stock.growth());
        }

        boolean trade(Community other) {
            var swap = stock.barter(other.stock, 0);
            if (swap == null) return false;
            stock = swap.buyer();
            other.stock = swap.seller();
            return true;
        }

        void settle(long day) {
            if (people == 0) return;
            int need = (people + 2) / 3;
            int served = Math.min(need, stock.food());
            for (int i = 0; i < served; i++) stock = stock.feed();
            missed = served < need ? missed + 1 : Math.max(0, missed - 1);
            if (missed >= 3) {
                missed = 0;
                if (--people == 0) {
                    lost = day;
                    return;
                }
            }
            if (!stock.safe(0)) return;
            if (stock.ready()) {
                projects.add(stock.plan());
                stock = stock.commit().finish();
            }
            if (missed == 0 && stock.food() > people && people < stock.growth().beds()
                    && random.nextInt(10) == 0) {
                people++;
                stock = stock.feed();
            }
        }

        Past result(long day) {
            var condition = people == 0 ? Condition.ABANDONED : day == 1 ? Condition.NEW
                    : missed > 0 || stock.food() < 2 || (people == 1 && day > 20) ? Condition.STRUGGLING
                    : people >= 4 && projects.size() >= 5 ? Condition.THRIVING : Condition.SURVIVING;
            return new Past(day, lost, people, condition, stock, List.copyOf(projects));
        }
    }

    private CampHistory() {}
}
