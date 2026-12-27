package dev.afterfall;

import java.util.IdentityHashMap;

/** Passive recorder for one isolated server trial. Verify only after the firing lane settles. */
final class ShotAudit {
    private enum Step { CAPTURING, STORED, ENTERED, CONSUMED, OBSERVED }

    private final IdentityHashMap<Object, Step> events = new IdentityHashMap<>();
    private int attempts, stored, entries, consumed, observed, requests, errors;

    private void advance(Object event, Step from, Step to) {
        if (event == null || events.put(event, to) != from) errors++;
    }

    // Record before putIfAbsent, including attempts that the map will silently absorb.
    void capture(Object event) {
        attempts++;
        advance(event, null, Step.CAPTURING);
    }

    void inserted(Object event, boolean first) {
        if (first) stored++;
        else errors++;
        advance(event, Step.CAPTURING, Step.STORED);
    }

    void enter(Object event, int zombieRequests, int staffRequests) {
        entries++;
        if (zombieRequests != requests || staffRequests != requests) errors++;
        advance(event, Step.STORED, Step.ENTERED);
    }

    void consume(Object event, boolean found) {
        if (found) consumed++;
        else errors++;
        advance(event, Step.ENTERED, Step.CONSUMED);
    }

    // The lowest-priority observer samples both cumulative counters before throttling.
    void observe(Object event, boolean audible, int zombieRequests, int staffRequests) {
        observed++;
        if (audible) requests++;
        if (zombieRequests != requests || staffRequests != requests) errors++;
        advance(event, Step.CONSUMED, Step.OBSERVED);
    }

    boolean matches(int paid, int audible, int zombieRequests, int staffRequests,
                    int admitted, int expectedProjectiles) {
        return errors == 0 && attempts == paid && stored == paid && entries == paid
                && consumed == paid && observed == paid && events.size() == paid
                && events.values().stream().allMatch(step -> step == Step.OBSERVED)
                && requests == audible && zombieRequests == audible && staffRequests == audible
                && admitted == expectedProjectiles;
    }

    String summary() {
        return "attempts=" + attempts + " distinct=" + events.size() + " stored=" + stored
                + " entries=" + entries + " consumed=" + consumed + " observed=" + observed
                + " requests=" + requests + " errors=" + errors;
    }
}
