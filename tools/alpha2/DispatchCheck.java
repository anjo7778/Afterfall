package dev.afterfall;

import static dev.afterfall.ShelterDispatch.Circuit.*;

import java.util.EnumMap;
import java.util.Map;

/** Exercise the production planner without loading Minecraft or optional providers. */
public final class DispatchCheck {
    public static void main(String[] args) {
        int[] budgets = {0, 1, 40, 60, 256, 257, 5000, Integer.MAX_VALUE};
        int plans = 0;
        for (int generation : budgets) {
            for (int battery : budgets) {
                for (int load : budgets) {
                    for (long tick : new long[]{0, 1, 2, Long.MAX_VALUE}) {
                        verify(tick, generation, battery, load);
                        plans++;
                    }
                }
            }
        }
        System.out.println("Verified " + plans + " plans with zero, partial and full acceptance");
    }

    private static void verify(long tick, int generation, int battery, int load) {
        var demand = Map.of(MEDICAL, load, PUMPS, 5000, VENTILATION, 60, LIGHTING, load, INDUSTRY, 257);
        var plan = ShelterDispatch.plan(tick, generation, battery, demand);
        long essential = Math.min((long) generation + battery, load + 5060L);
        long general = Math.min(Math.max(0L, generation - essential), load + 257L);
        if ((long) plan.grant(MEDICAL) + plan.grant(PUMPS) + plan.grant(VENTILATION) != essential
                || (long) plan.grant(LIGHTING) + plan.grant(INDUSTRY) != general) {
            throw new AssertionError("Incorrect tier budget at " + tick + " " + demand);
        }
        for (int mode = 0; mode < 3; mode++) {
            var accepted = new EnumMap<ShelterDispatch.Circuit, Integer>(ShelterDispatch.Circuit.class);
            long total = 0;
            for (var circuit : demand.keySet()) {
                int grant = plan.grant(circuit);
                if (grant < 0 || grant > demand.get(circuit)) throw new AssertionError(circuit);
                int amount = mode == 0 ? 0 : mode == 1 ? Math.min(40, grant) : grant;
                accepted.put(circuit, amount);
                total += amount;
            }
            var debit = plan.debit(accepted);
            if (debit.generation() != Math.min(total, generation) || debit.battery() > battery
                    || (long) debit.generation() + debit.battery() != total) {
                throw new AssertionError("Incorrect debit " + debit + " for " + accepted);
            }
        }
    }
}
