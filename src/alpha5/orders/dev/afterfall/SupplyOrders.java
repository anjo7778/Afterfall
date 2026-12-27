package dev.afterfall;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Draft rules for a settlement's demands and the deliveries they are split into, following the Phase 4 review. Compiled
 * for its tests only, nothing in the game uses it.
 *
 * <p>It never moves, drops or refunds goods. A delivery that is unclear after pickup is held and keeps counting toward
 * its demand, so nobody sends the same goods again. Stock and cancellation are the subject of SupplyRequests.
 *
 * <p>The caller has to save a pickup here before the goods move. Otherwise goods used up at their destination could
 * leave no trace, and the delivery would look as if it had never started.
 */
final class SupplyOrders<K> {
    enum Stage { OPEN, ASSIGNED, MOVING, HELD, DELIVERED }
    /** LOOSE is anywhere else, such as on the ground after the carrier died. */
    enum Where { CARRIER, TARGET, LOOSE }
    enum Answer { ACCEPTED, KNOWN, CONFLICT, TOO_MUCH, INVALID, WAIT }

    /** Bound to the founder, not to the governor, so a new governor continues the same demand. */
    record Order<K>(UUID id, String world, UUID home, UUID founder, String destination, K item, String unit, int count) {}

    /** The carrier is set when assigned, the cargo on pickup. */
    record Split(UUID id, UUID order, int count, Stage stage, UUID carrier, UUID cargo) {}

    /** What the goods say about themselves, with the item and count really there. */
    record Cargo<K>(UUID id, UUID split, UUID carrier, Order<K> order, K item, int count) {}

    record Found<K>(Cargo<K> cargo, Where where) {}

    record Saved<K>(List<Order<K>> orders, List<Split> splits) {}

    private final Map<UUID, Order<K>> orders = new LinkedHashMap<>();
    private final Map<UUID, Split> splits = new LinkedHashMap<>();
    // Demands that only their goods still know. Accepting one again could deliver twice.
    private final Set<UUID> strays = new HashSet<>();
    private boolean open;

    SupplyOrders() {
        open = true;
    }

    /** After a restart. Everything waits for {@link #reconcile}. */
    SupplyOrders(Saved<K> saved) {
        for (var order : saved.orders()) orders.put(order.id(), order);
        for (var split : saved.splits()) splits.put(split.id(), split);
    }

    Saved<K> save() {
        return new Saved<>(List.copyOf(orders.values()), List.copyOf(splits.values()));
    }

    Split get(UUID split) {
        return splits.get(split);
    }

    Answer demand(Order<K> order) {
        if (order.count() <= 0) return Answer.INVALID;
        if (!open || strays.contains(order.id())) return Answer.WAIT;
        if (splits.containsKey(order.id())) return Answer.CONFLICT;
        var known = orders.putIfAbsent(order.id(), order);
        return known == null ? Answer.ACCEPTED : known.equals(order) ? Answer.KNOWN : Answer.CONFLICT;
    }

    /** Held and delivered splits count too, so nothing is sent a second time. */
    long unplanned(UUID order) {
        return orders.get(order).count() - planned(order);
    }

    private long planned(UUID order) {
        return splits.values().stream().filter(split -> split.order().equals(order)).mapToLong(Split::count).sum();
    }

    Answer split(UUID id, UUID order, int count) {
        if (count <= 0) return Answer.INVALID;
        if (!open) return Answer.WAIT;
        var known = splits.get(id);
        if (known != null) return known.order().equals(order) && known.count() == count ? Answer.KNOWN : Answer.CONFLICT;
        if (orders.containsKey(id)) return Answer.CONFLICT;
        if (!orders.containsKey(order)) return Answer.INVALID;
        if (unplanned(order) < count) return Answer.TOO_MUCH;
        splits.put(id, new Split(id, order, count, Stage.OPEN, null, null));
        return Answer.ACCEPTED;
    }

    boolean assign(UUID id, UUID carrier) {
        var split = splits.get(id);
        if (!open || split == null || split.stage() != Stage.OPEN) return false;
        set(split, Stage.ASSIGNED, carrier, null);
        return true;
    }

    /** True once per split. Binds carrier and cargo for good. */
    boolean pickup(Cargo<K> cargo) {
        return move(cargo, Stage.ASSIGNED, Stage.MOVING);
    }

    boolean delivered(Cargo<K> cargo) {
        return move(cargo, Stage.MOVING, Stage.DELIVERED);
    }

    private boolean move(Cargo<K> cargo, Stage from, Stage to) {
        var split = splits.get(cargo.split());
        if (!open || split == null || split.stage() != from || !matches(split, cargo)) return false;
        set(split, to, cargo.carrier(), cargo.id());
        return true;
    }

    /** Before pickup the split is free again. After it nobody knows yet where the goods went. Also counts while paused. */
    void died(UUID carrier) {
        for (var split : List.copyOf(splits.values())) {
            if (!carrier.equals(split.carrier())) continue;
            if (split.stage() == Stage.ASSIGNED) set(split, Stage.OPEN, null, null);
            if (split.stage() == Stage.MOVING) set(split, Stage.HELD, carrier, split.cargo());
        }
    }

    void pause() {
        open = false;
    }

    /**
     * Compares every split with all goods found in the world and then continues. Only one single find that matches in
     * everything moves a split on. Returns the finds that fit nothing, which the caller has to leave alone.
     */
    List<Found<K>> reconcile(Collection<Found<K>> world) {
        if (open) throw new IllegalStateException("Only while paused or after loading");
        // Splits missing from an older save. Until proven they are held, but they already count toward the demand.
        for (var found : world) {
            var cargo = found.cargo();
            var order = cargo.order().id();
            if (orders.containsKey(order) && !orders.containsKey(cargo.split()))
                splits.putIfAbsent(cargo.split(),
                        new Split(cargo.split(), order, Math.max(1, cargo.count()), Stage.HELD, null, null));
        }
        var accepted = new ArrayList<Found<K>>();
        for (var split : List.copyOf(splits.values())) {
            var finds = world.stream().filter(found -> found.cargo().split().equals(split.id())
                    || found.cargo().id().equals(split.cargo())).toList();
            var clear = finds.size() == 1 && clear(split, finds.getFirst(), world) ? finds.getFirst() : null;
            if (split.stage() == Stage.DELIVERED) {
                // Final. Goods may be used up, and any found elsewhere are not delivered a second time.
                if (clear != null && clear.where() == Where.TARGET) accepted.add(clear);
            } else if (clear != null) {
                accepted.add(clear);
                set(split, clear.where() == Where.TARGET ? Stage.DELIVERED : Stage.MOVING,
                        clear.cargo().carrier(), clear.cargo().id());
            } else if (!finds.isEmpty() || split.stage() == Stage.MOVING) {
                set(split, Stage.HELD, split.carrier(), split.cargo());
            }
        }
        var rest = new ArrayList<>(world);
        rest.removeAll(accepted);
        strays.clear();
        for (var found : rest)
            if (!orders.containsKey(found.cargo().order().id())) strays.add(found.cargo().order().id());
        open = true;
        return rest;
    }

    private boolean clear(Split split, Found<K> found, Collection<Found<K>> world) {
        return found.where() != Where.LOOSE && matches(split, found.cargo())
                && world.stream().filter(other -> other.cargo().id().equals(found.cargo().id())).count() == 1;
    }

    /** Also false while a demand has more goods than it asked for. */
    private boolean matches(Split split, Cargo<K> cargo) {
        var order = orders.get(split.order());
        return cargo.split().equals(split.id()) && cargo.order().equals(order) && cargo.item().equals(order.item())
                && cargo.count() == split.count()
                && (split.carrier() == null || split.carrier().equals(cargo.carrier()))
                && (split.cargo() == null || split.cargo().equals(cargo.id()))
                && splits.values().stream().noneMatch(other -> other != split && cargo.id().equals(other.cargo()))
                && planned(order.id()) <= order.count();
    }

    private void set(Split split, Stage stage, UUID carrier, UUID cargo) {
        splits.put(split.id(), new Split(split.id(), split.order(), split.count(), stage, carrier, cargo));
    }
}
