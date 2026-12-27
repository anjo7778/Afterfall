package dev.afterfall;

import static dev.afterfall.Construction.Plan.*;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.afterfall.Construction.Plan;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** The census and recent danger guide the next order. Paid work keeps its original identity. */
record CampGrowth(Map<Plan, Integer> counts, int population, int alert, Optional<Plan> active) {
    static final Codec<CampGrowth> CODEC = RecordCodecBuilder.create(b -> b.group(
            Codec.unboundedMap(Codec.STRING.xmap(Plan::valueOf, Plan::name), Codec.INT)
                    .fieldOf("Counts").forGetter(CampGrowth::counts),
            Codec.INT.fieldOf("Population").forGetter(CampGrowth::population),
            Codec.INT.fieldOf("Alert").forGetter(CampGrowth::alert),
            Codec.STRING.xmap(Plan::valueOf, Plan::name).optionalFieldOf("Active").forGetter(CampGrowth::active)
    ).apply(b, CampGrowth::new));

    CampGrowth {
        counts = Map.copyOf(counts);
        if (population < 1 || alert < 0 || alert > 30 || counts.values().stream().anyMatch(n -> n <= 0)) {
            throw new IllegalArgumentException("Invalid camp census");
        }
    }

    static CampGrowth legacy(int built, boolean building, boolean reversed) {
        var counts = new EnumMap<Plan, Integer>(Plan.class);
        int shelters = built / 2 + (reversed ? built % 2 : 0);
        if (shelters > 0) counts.put(SHELTER_V1, shelters);
        if (built > shelters) counts.put(BARRICADE_V1, built - shelters);
        var next = (built % 2 == 0) != reversed ? BARRICADE_V1 : SHELTER_V1;
        return new CampGrowth(counts, 1, 0, building ? Optional.of(next) : Optional.empty());
    }

    CampGrowth observe(int residents, Integer survey) {
        int pressure = survey == null || survey == CampStock.UNSAFE ? alert
                : survey == CampStock.DANGER ? Math.min(30, alert + 12) : Math.max(0, alert - 1);
        return new CampGrowth(counts, residents, pressure, active);
    }

    int count(Plan plan) {
        return counts.getOrDefault(plan, 0);
    }

    long beds() {
        return 1L + 2L * count(SHELTER_V1) + 4L * count(HOUSE_V1);
    }

    int radius() {
        return 8 * (2 + (int) Math.ceil(Math.sqrt(population + (double) total())));
    }

    int total() {
        return counts.values().stream().reduce(0, Math::addExact);
    }

    CampGrowth start(Plan plan) {
        if (active.isPresent()) throw new IllegalStateException("Already building");
        return new CampGrowth(counts, population, alert, Optional.of(plan));
    }

    CampGrowth finish() {
        var next = new EnumMap<Plan, Integer>(Plan.class);
        next.putAll(counts);
        next.merge(active.orElseThrow(), 1, Math::addExact);
        return new CampGrowth(next, population, alert, Optional.empty());
    }

    // Choose the most urgent affordable improvement. Unfunded needs guide salvage and trade.
    Plan choose(CampStock stock) {
        if (active.isPresent()) return active.get();
        Plan best = null;
        int priority = 0;
        for (var plan : Plan.values()) {
            int score = need(plan);
            if (score == 0) continue;
            if (stock.affords(plan)) score += 200;
            if (score > priority) {
                best = plan;
                priority = score;
            }
        }
        return best;
    }

    private int need(Plan plan) {
        int n = count(plan);
        int p = population;
        boolean danger = alert > 0;
        return switch (plan) {
            case BARRICADE_V1 -> n == 0 ? 99 : 0;
            case SHELTER_V1 -> n == 0 ? 98 : (p >= beds() ? 95 : 0);
            case HOUSE_V1 -> p >= 2 && p + 1L >= beds() ? 96 : 0;
            case WELL_V1 -> 8L * n < p ? 91 : 0;
            case FARM_V1 -> 4L * n < p ? 90 : 0;
            case KITCHEN_V1 -> 8L * n + 2 < p ? 80 : 0;
            case WAREHOUSE_V1 -> 6L * n + 2 < p ? 79 : 0;
            case WORKSHOP_V1 -> 8L * n + 3 < p ? 78 : 0;
            case PURIFIER_V1 -> 8L * n + 3 < p && count(WELL_V1) > n ? 76 : 0;
            case CLINIC_V1 -> 10L * n + 4 < p ? 82 : 0;
            case TRADING_POST_V1 -> 12L * n + 1 < p ? 75 : 0;
            case WATCHTOWER_V1 -> 8L * n + (danger ? 0 : 5) < p ? (danger ? 116 : 72) : 0;
            case GUARD_STATION_V1 -> 8L * n + (danger ? 1 : 7) < p ? (danger ? 108 : 68) : 0;
            case GATE_V1 -> 12L * n + (danger ? 0 : 5) < p ? (danger ? 114 : 71) : 0;
            case WALL_V1 -> 2L * n < p + (danger ? 3L : -4L) ? (danger ? 110 : 70) : 0;
        };
    }
}
