package dev.afterfall;

import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.SupplyOrders.Cargo;
import dev.afterfall.SupplyOrders.Order;
import dev.afterfall.SupplyOrders.Split;
import dev.afterfall.SupplyOrders.Stage;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * What one depot has promised and handed out. It has to be saved together with its stock. {@link SupplyOrders} decides
 * whether a request may be served, so a request is served once. No Minecraft types.
 *
 * <p>The guard remembers its last receipt and the depot keeps it too. If they differ, one of them comes from an older
 * save, and nothing more is handed out. This detects a crash between the two saves but does not repair it.
 */
final class GuardDepot {
    /** Ticks until an unused reservation is free again. Nothing has moved by then. */
    static final long RESERVED = 1200;

    record Entry(UUID request, UUID guard, String ammo, int count, boolean collected, long until) {}

    private final String place;
    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    /** @param place names the depot, the same after every restart */
    GuardDepot(String place, Collection<Entry> saved) {
        this.place = place;
        for (var entry : saved) entries.put(entry.request(), entry);
    }

    List<Entry> save() {
        return List.copyOf(entries.values());
    }

    /** The last request this guard collected here, or null. */
    UUID receipt(UUID guard) {
        for (var entry : entries.values()) if (entry.collected() && entry.guard().equals(guard)) return entry.request();
        return null;
    }

    /** Repeating a request that has not been collected renews it with the current numbers. */
    Answer reserve(UUID request, UUID guard, UUID last, String ammo, int wanted, int stock, long now) {
        var known = entries.get(request);
        if (known != null && (known.collected() || !known.guard().equals(guard))
                || !Objects.equals(receipt(guard), last)) return Answer.HELD;
        entries.values().removeIf(entry -> !entry.collected() && (entry.guard().equals(guard) || entry.until() <= now));
        int promised = entries.values().stream().filter(entry -> !entry.collected() && entry.ammo().equals(ammo))
                .mapToInt(Entry::count).sum();
        int count = Math.min(wanted, stock - promised);
        if (count <= 0) return Answer.NO_STOCK;
        var orders = orders();
        var entry = new Entry(request, guard, ammo, count, false, now + RESERVED);
        if (orders.demand(order(entry)) != SupplyOrders.Answer.ACCEPTED
                || orders.split(part(entry, "split"), request, count) != SupplyOrders.Answer.ACCEPTED
                || !orders.assign(part(entry, "split"), guard)) return Answer.HELD;
        entries.put(request, entry);
        return Answer.READY;
    }

    /** How many rounds the caller has to hand over now, in the same call. 0 for nothing. */
    int collect(UUID request, UUID guard, String ammo, int stock) {
        var entry = entries.get(request);
        if (entry == null || !entry.guard().equals(guard) || !entry.ammo().equals(ammo) || stock < entry.count()) return 0;
        var orders = orders();
        var cargo = new Cargo<>(part(entry, "cargo"), part(entry, "split"), guard, order(entry), ammo, entry.count());
        if (!orders.pickup(cargo) || !orders.delivered(cargo)) return 0;
        // The guard has shown that it knows its older receipt, so only the new one is still needed.
        entries.values().removeIf(old -> old.collected() && old.guard().equals(guard));
        entries.put(request, new Entry(request, guard, ammo, entry.count(), true, 0));
        return entry.count();
    }

    void release(UUID request) {
        entries.values().removeIf(entry -> entry.request().equals(request) && !entry.collected());
    }

    /** After a death. A copy of the guard from an older save no longer matches and is held. */
    void forget(UUID guard) {
        entries.values().removeIf(entry -> entry.guard().equals(guard));
    }

    private SupplyOrders<String> orders() {
        var orders = new SupplyOrders<>(new SupplyOrders.Saved<>(entries.values().stream().map(this::order).toList(),
                entries.values().stream().map(entry -> new Split(part(entry, "split"), entry.request(), entry.count(),
                        entry.collected() ? Stage.DELIVERED : Stage.ASSIGNED, entry.guard(),
                        entry.collected() ? part(entry, "cargo") : null)).toList()));
        // Pickup and delivery happen in one call, so there are never goods on the way to look for.
        orders.reconcile(List.of());
        return orders;
    }

    private Order<String> order(Entry entry) {
        return new Order<>(entry.request(), place, id(place), entry.guard(), "hand", entry.ammo(), "round", entry.count());
    }

    private static UUID part(Entry entry, String name) {
        return id(entry.request() + name);
    }

    private static UUID id(String text) {
        return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8));
    }
}
