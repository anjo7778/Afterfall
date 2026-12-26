package dev.afterfall;

import java.util.EnumMap;
import java.util.Map;

/**
 * One server tick of shelter load allocation. All amounts are FE. The caller owns the
 * energy, supplies only available budgets and omits isolated or unloaded circuits.
 * This calculator neither loads chunks nor performs transfers.
 */
final class ShelterDispatch {
    enum Circuit { MEDICAL, PUMPS, VENTILATION, LIGHTING, INDUSTRY }

    private static final Circuit[] ESSENTIAL = {Circuit.MEDICAL, Circuit.PUMPS, Circuit.VENTILATION};
    private static final Circuit[] GENERAL = {Circuit.LIGHTING, Circuit.INDUSTRY};

    record Debit(int generation, int battery) {}

    private final int generation;
    private final Map<Circuit, Integer> grants;

    private ShelterDispatch(int generation, Map<Circuit, Integer> grants) {
        this.generation = generation;
        this.grants = Map.copyOf(grants);
    }

    static ShelterDispatch plan(long gameTick, int generation, int batteryOffer, Map<Circuit, Integer> demand) {
        if (generation < 0 || batteryOffer < 0) throw new IllegalArgumentException("Negative FE supply");
        var remaining = new EnumMap<Circuit, Integer>(Circuit.class);
        remaining.putAll(demand);
        for (int amount : remaining.values()) {
            if (amount < 0) throw new IllegalArgumentException("Negative FE request");
        }

        var grants = new EnumMap<Circuit, Integer>(Circuit.class);
        long available = (long) generation + batteryOffer;
        long unused = share(gameTick, ESSENTIAL, available, remaining, grants);
        // Use generation first. Only essential circuits may discharge backup power.
        share(gameTick, GENERAL, Math.max(0L, unused - batteryOffer), remaining, grants);
        return new ShelterDispatch(generation, grants);
    }

    int grant(Circuit circuit) {
        return grants.getOrDefault(circuit, 0);
    }

    /** Compute source costs once from actual acceptance. Unused offers stay at their source. */
    Debit debit(Map<Circuit, Integer> accepted) {
        long total = 0;
        for (var entry : accepted.entrySet()) {
            int amount = entry.getValue();
            if (amount < 0 || amount > grant(entry.getKey())) {
                throw new IllegalArgumentException("Invalid acceptance for " + entry.getKey());
            }
            total += amount;
        }
        int primary = (int) Math.min(total, generation);
        return new Debit(primary, Math.toIntExact(total - primary));
    }

    // Split equally within a tier. Redistribute unused shares from small loads first.
    // Rotate indivisible FE among the still-hungry circuits using persisted game time.
    private static long share(long tick, Circuit[] tier, long budget, EnumMap<Circuit, Integer> remaining,
            EnumMap<Circuit, Integer> grants) {
        while (budget > 0) {
            int active = 0;
            for (var circuit : tier) if (remaining.getOrDefault(circuit, 0) > 0) active++;
            if (active == 0) break;
            long each = budget / active;
            int start = Math.floorMod(tick, active);
            int index = 0;
            long allocated = 0;
            for (var circuit : tier) {
                int need = remaining.getOrDefault(circuit, 0);
                if (need == 0) continue;
                int rank = Math.floorMod(index++ - start, active);
                int amount = each == 0 ? (rank < budget ? 1 : 0) : (int) Math.min(each, need);
                if (amount > 0) {
                    allocated += amount;
                    remaining.put(circuit, need - amount);
                    grants.merge(circuit, amount, Integer::sum);
                }
            }
            budget -= allocated;
        }
        return budget;
    }
}
