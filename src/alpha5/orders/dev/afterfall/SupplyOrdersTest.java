package dev.afterfall;

import static dev.afterfall.SupplyOrders.Answer.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.SupplyOrders.Cargo;
import dev.afterfall.SupplyOrders.Found;
import dev.afterfall.SupplyOrders.Order;
import dev.afterfall.SupplyOrders.Split;
import dev.afterfall.SupplyOrders.Stage;
import dev.afterfall.SupplyOrders.Where;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Identity of demands and splits, death of a carrier and recovery after a pause or restart. */
class SupplyOrdersTest {
    /** One item for every caliber, as in TaCZ. */
    private record Kind(String item, String caliber) {}

    private static final Kind NINE = new Kind("tacz:ammo", "tacz:9mm"), RIFLE = new Kind("tacz:ammo", "tacz:556x45");
    private static final UUID DEMAND = id(1), HOME = id(2), FOUNDER = id(3), ONE = id(11), TWO = id(12), THREE = id(13),
            CARRIER = id(21), OTHER = id(22), CRATE = id(31), CRATE2 = id(32);
    private static final Order<Kind> ORDER = order(DEMAND, "world", HOME, FOUNDER, "depot", NINE, "round", 60);
    private static final Cargo<Kind> GOODS = cargo(CRATE, ONE, CARRIER, 30);

    private static UUID id(int number) {
        return new UUID(0, number);
    }

    private static Order<Kind> order(UUID id, String world, UUID home, UUID founder, String destination, Kind item,
                                     String unit, int count) {
        return new Order<>(id, world, home, founder, destination, item, unit, count);
    }

    private static Cargo<Kind> cargo(UUID id, UUID split, UUID carrier, int count) {
        return new Cargo<>(id, split, carrier, ORDER, NINE, count);
    }

    /** The demand with its first split of 30, brought to a stage by ordinary calls. */
    private static SupplyOrders<Kind> at(Stage stage) {
        var orders = new SupplyOrders<Kind>();
        assertEquals(ACCEPTED, orders.demand(ORDER));
        assertEquals(ACCEPTED, orders.split(ONE, DEMAND, 30));
        if (stage != Stage.OPEN) assertTrue(orders.assign(ONE, CARRIER));
        if (stage.compareTo(Stage.MOVING) >= 0) assertTrue(orders.pickup(GOODS));
        if (stage == Stage.HELD) orders.died(CARRIER);
        if (stage == Stage.DELIVERED) assertTrue(orders.delivered(GOODS));
        assertEquals(stage, orders.get(ONE).stage());
        return orders;
    }

    private static SupplyOrders<Kind> reload(SupplyOrders<Kind> orders) {
        return new SupplyOrders<>(orders.save());
    }

    private static void assertStuck(SupplyOrders<Kind> orders, String what) {
        var before = orders.get(ONE);
        assertFalse(orders.assign(ONE, OTHER) || orders.pickup(GOODS) || orders.delivered(GOODS), what);
        assertEquals(before, orders.get(ONE), what);
    }

    // Demands and splits

    @Test
    void aDemandIsAcceptedOnceAndNeverChanges() {
        var orders = at(Stage.OPEN);
        assertEquals(KNOWN, orders.demand(order(DEMAND, "world", HOME, FOUNDER, "depot", NINE, "round", 60)));
        for (var changed : List.of(
                order(DEMAND, "other", HOME, FOUNDER, "depot", NINE, "round", 60),
                order(DEMAND, "world", OTHER, FOUNDER, "depot", NINE, "round", 60),
                order(DEMAND, "world", HOME, OTHER, "depot", NINE, "round", 60),
                order(DEMAND, "world", HOME, FOUNDER, "gate", NINE, "round", 60),
                order(DEMAND, "world", HOME, FOUNDER, "depot", RIFLE, "round", 60),
                order(DEMAND, "world", HOME, FOUNDER, "depot", NINE, "magazine", 60),
                order(DEMAND, "world", HOME, FOUNDER, "depot", NINE, "round", 90)))
            assertEquals(CONFLICT, orders.demand(changed), changed.toString());
        assertEquals(List.of(ORDER), orders.save().orders());
        assertEquals(INVALID, orders.demand(order(TWO, "world", HOME, FOUNDER, "depot", NINE, "round", 0)));
    }

    @Test
    void aNewGovernorContinuesTheSameDemand() {
        // The demand names no governor. The successor finds it in the save and asks for the same again.
        var orders = reload(at(Stage.MOVING));
        orders.reconcile(List.of(new Found<>(GOODS, Where.CARRIER)));
        assertEquals(KNOWN, orders.demand(ORDER));
        assertEquals(KNOWN, orders.split(ONE, DEMAND, 30));
        assertEquals(30, orders.unplanned(DEMAND));
        assertTrue(orders.delivered(GOODS));
    }

    @Test
    void splitsNeverExceedTheDemand() {
        var orders = at(Stage.OPEN);
        assertEquals(TOO_MUCH, orders.split(TWO, DEMAND, 31));
        assertEquals(TOO_MUCH, orders.split(TWO, DEMAND, Integer.MAX_VALUE));
        assertEquals(INVALID, orders.split(TWO, DEMAND, 0));
        assertEquals(INVALID, orders.split(TWO, OTHER, 10));
        assertEquals(ACCEPTED, orders.split(TWO, DEMAND, 30));
        assertEquals(TOO_MUCH, orders.split(THREE, DEMAND, 1));
    }

    @Test
    void aSplitNumberIsNeverReused() {
        var second = order(TWO, "world", HOME, FOUNDER, "depot", NINE, "round", 60);
        for (var stage : Stage.values()) {
            var orders = at(stage);
            assertEquals(ACCEPTED, orders.demand(second));
            assertEquals(KNOWN, orders.split(ONE, DEMAND, 30), stage.name());
            assertEquals(CONFLICT, orders.split(ONE, DEMAND, 29), stage.name());
            assertEquals(CONFLICT, orders.split(ONE, TWO, 30), stage.name());
            assertEquals(CONFLICT, orders.split(DEMAND, TWO, 30), "number of a demand");
            assertEquals(CONFLICT, orders.demand(order(ONE, "world", HOME, FOUNDER, "depot", NINE, "round", 60)),
                    "number of a split");
            assertEquals(30, orders.unplanned(DEMAND), stage.name());
        }
    }

    // Carrier and cargo

    @Test
    void onlyTheRightCarrierMovesTheRightCargo() {
        var foreign = order(DEMAND, "other", HOME, FOUNDER, "depot", NINE, "round", 60);
        var wrong = List.of(cargo(CRATE, ONE, OTHER, 30), cargo(CRATE, ONE, CARRIER, 29), cargo(CRATE, TWO, CARRIER, 30),
                new Cargo<>(CRATE, ONE, CARRIER, ORDER, RIFLE, 30), new Cargo<>(CRATE, ONE, CARRIER, foreign, NINE, 30));
        var orders = at(Stage.ASSIGNED);
        assertFalse(orders.assign(ONE, OTHER));
        for (var each : wrong) assertFalse(orders.pickup(each), each.toString());
        assertTrue(orders.pickup(GOODS));
        assertFalse(orders.pickup(GOODS));
        for (var each : wrong) assertFalse(orders.delivered(each), each.toString());
        assertFalse(orders.delivered(cargo(CRATE2, ONE, CARRIER, 30)), "another crate");
        assertTrue(orders.delivered(GOODS));
        assertFalse(orders.delivered(GOODS));
    }

    @Test
    void oneCargoBelongsToOneSplit() {
        var orders = at(Stage.MOVING);
        orders.split(TWO, DEMAND, 30);
        orders.assign(TWO, CARRIER);
        assertFalse(orders.pickup(cargo(CRATE, TWO, CARRIER, 30)));
        assertTrue(orders.pickup(cargo(CRATE2, TWO, CARRIER, 30)));
    }

    @Test
    void deathBeforePickupFreesTheSplit() {
        var orders = at(Stage.ASSIGNED);
        orders.died(OTHER);
        assertEquals(Stage.ASSIGNED, orders.get(ONE).stage());
        orders.died(CARRIER);
        assertEquals(new Split(ONE, DEMAND, 30, Stage.OPEN, null, null), orders.get(ONE));
        assertFalse(orders.pickup(GOODS));
        assertTrue(orders.assign(ONE, OTHER));
        assertTrue(orders.pickup(cargo(CRATE, ONE, OTHER, 30)));
    }

    @Test
    void deathAfterPickupHoldsTheSplit() {
        var orders = at(Stage.MOVING);
        orders.died(CARRIER);
        orders.died(CARRIER);
        assertEquals(new Split(ONE, DEMAND, 30, Stage.HELD, CARRIER, CRATE), orders.get(ONE));
        assertStuck(orders, "held");
        // Not sent again under a new number either.
        assertEquals(30, orders.unplanned(DEMAND));
        assertEquals(TOO_MUCH, orders.split(TWO, DEMAND, 31));
        assertEquals(ACCEPTED, orders.split(TWO, DEMAND, 30));

        var delivered = at(Stage.DELIVERED);
        delivered.died(CARRIER);
        assertEquals(Stage.DELIVERED, delivered.get(ONE).stage());
    }

    // Pause and restart

    @Test
    void nothingMovesBeforeTheWorldWasChecked() {
        for (var stage : Stage.values()) {
            var paused = at(stage);
            paused.pause();
            for (var orders : List.of(paused, reload(at(stage)))) {
                assertStuck(orders, stage.name());
                assertEquals(WAIT, orders.demand(ORDER));
                assertEquals(WAIT, orders.split(TWO, DEMAND, 30));
            }
        }
        var dying = at(Stage.MOVING);
        dying.pause();
        dying.died(CARRIER);
        assertEquals(Stage.HELD, dying.get(ONE).stage());
        assertThrows(IllegalStateException.class, () -> at(Stage.OPEN).reconcile(List.of()));
    }

    @Test
    void oneMatchingFindIsRecovered() {
        // An open or assigned split can come from an older save than the goods.
        for (var stage : List.of(Stage.OPEN, Stage.ASSIGNED, Stage.MOVING, Stage.HELD)) {
            for (var where : List.of(Where.CARRIER, Where.TARGET)) {
                var orders = reload(at(stage));
                assertEquals(List.of(), orders.reconcile(List.of(new Found<>(GOODS, where))));
                var expected = where == Where.TARGET ? Stage.DELIVERED : Stage.MOVING;
                assertEquals(new Split(ONE, DEMAND, 30, expected, CARRIER, CRATE), orders.get(ONE), stage + " " + where);
                assertFalse(orders.pickup(GOODS));
                assertEquals(where == Where.CARRIER, orders.delivered(GOODS));
                assertEquals(30, orders.unplanned(DEMAND));
            }
        }
    }

    @Test
    void unclearFindsAreHeld() {
        var here = new Found<>(GOODS, Where.CARRIER);
        var foreign = order(DEMAND, "other", HOME, FOUNDER, "depot", NINE, "round", 60);
        var cases = new HashMap<String, List<Found<Kind>>>();
        cases.put("missing", List.of());
        cases.put("same goods twice", List.of(here, here));
        cases.put("carrier and target", List.of(here, new Found<>(GOODS, Where.TARGET)));
        cases.put("two crates", List.of(here, new Found<>(cargo(CRATE2, ONE, CARRIER, 30), Where.CARRIER)));
        cases.put("crate of another split", List.of(here, new Found<>(cargo(CRATE, TWO, CARRIER, 30), Where.CARRIER)));
        cases.put("on the ground", List.of(new Found<>(GOODS, Where.LOOSE)));
        cases.put("other carrier", List.of(new Found<>(cargo(CRATE, ONE, OTHER, 30), Where.CARRIER)));
        cases.put("other crate", List.of(new Found<>(cargo(CRATE2, ONE, CARRIER, 30), Where.CARRIER)));
        cases.put("part of it", List.of(new Found<>(cargo(CRATE, ONE, CARRIER, 29), Where.CARRIER)));
        cases.put("other caliber", List.of(new Found<>(new Cargo<>(CRATE, ONE, CARRIER, ORDER, RIFLE, 30), Where.CARRIER)));
        cases.put("other world", List.of(new Found<>(new Cargo<>(CRATE, ONE, CARRIER, foreign, NINE, 30), Where.CARRIER)));
        cases.forEach((what, finds) -> {
            for (var stage : List.of(Stage.MOVING, Stage.HELD)) {
                var orders = reload(at(stage));
                assertEquals(finds, orders.reconcile(finds), what);
                assertEquals(new Split(ONE, DEMAND, 30, Stage.HELD, CARRIER, CRATE), orders.get(ONE), what);
                assertStuck(orders, what);
                assertTrue(orders.unplanned(DEMAND) <= 30, what);
                // A later check with one clear find still recovers it, unless another split now claims the goods too.
                if (orders.get(TWO) != null) continue;
                orders.pause();
                orders.reconcile(List.of(here));
                assertEquals(Stage.MOVING, orders.get(ONE).stage(), what);
            }
        });
    }

    @Test
    void waitingSplitsSurviveARestart() {
        for (var stage : List.of(Stage.OPEN, Stage.ASSIGNED)) {
            var orders = reload(at(stage));
            var before = orders.get(ONE);
            assertEquals(List.of(), orders.reconcile(List.of()));
            assertEquals(before, orders.get(ONE));
        }
    }

    @Test
    void aDeliveryIsFinal() {
        for (var finds : List.of(List.<Found<Kind>>of(), List.of(new Found<>(GOODS, Where.TARGET)),
                List.of(new Found<>(GOODS, Where.CARRIER)), List.of(new Found<>(GOODS, Where.LOOSE)))) {
            var orders = reload(at(Stage.DELIVERED));
            var rest = orders.reconcile(finds);
            boolean fits = finds.isEmpty() || finds.getFirst().where() == Where.TARGET;
            assertEquals(fits ? List.of() : finds, rest);
            assertEquals(Stage.DELIVERED, orders.get(ONE).stage());
            assertStuck(orders, finds.toString());
            assertEquals(30, orders.unplanned(DEMAND));
        }
    }

    @Test
    void goodsOfAForgottenSplitStillCount() {
        var orders = reload(at(Stage.OPEN));
        var second = cargo(CRATE2, TWO, OTHER, 30);
        assertEquals(List.of(), orders.reconcile(List.of(new Found<>(second, Where.CARRIER))));
        assertEquals(new Split(TWO, DEMAND, 30, Stage.MOVING, OTHER, CRATE2), orders.get(TWO));
        assertEquals(TOO_MUCH, orders.split(THREE, DEMAND, 1));

        // More goods than the demand asked for. Neither they nor the open split go on.
        var over = reload(at(Stage.ASSIGNED));
        var finds = List.of(new Found<>(cargo(CRATE2, TWO, OTHER, 31), Where.CARRIER));
        assertEquals(finds, over.reconcile(finds));
        assertEquals(Stage.HELD, over.get(TWO).stage());
        assertFalse(over.pickup(GOODS));
    }

    @Test
    void goodsOfAForgottenDemandBlockIt() {
        var orders = new SupplyOrders<>(new SupplyOrders.Saved<Kind>(List.of(), List.of()));
        var finds = List.of(new Found<>(GOODS, Where.CARRIER));
        assertEquals(finds, orders.reconcile(finds));
        assertEquals(WAIT, orders.demand(ORDER));
        assertEquals(ACCEPTED, orders.demand(order(TWO, "world", HOME, FOUNDER, "depot", NINE, "round", 60)));
        orders.pause();
        orders.reconcile(List.of());
        assertEquals(ACCEPTED, orders.demand(ORDER));
    }

    /** Orders are saved after each step, the world only now and then. A crash loads the old world with the new orders. */
    @Test
    void randomCrashesAndDeathsNeverSendGoodsTwice() {
        int crashes = 0, deliveries = 0, recoveries = 0;
        var ids = List.of(ONE, TWO, THREE);
        for (int seed = 0; seed < 300; seed++) {
            var random = new Random(seed);
            var orders = new SupplyOrders<Kind>();
            orders.demand(ORDER);
            for (var id : ids) orders.split(id, DEMAND, 20);
            Map<UUID, Found<Kind>> world = new HashMap<>(), savedWorld = new HashMap<>();

            for (int step = 0; step < 400; step++) {
                var what = "seed " + seed + " step " + step;
                var id = ids.get(random.nextInt(ids.size()));
                var carrier = random.nextBoolean() ? CARRIER : OTHER;
                var found = world.get(id);
                int action = random.nextInt(100);
                if (action < 20) {
                    orders.assign(id, carrier);
                } else if (action < 45) {
                    var goods = cargo(new UUID(seed + 1, step), id, carrier, 20);
                    if (orders.pickup(goods)) {
                        assertNull(found, what);
                        world.put(id, new Found<>(goods, Where.CARRIER));
                    }
                } else if (action < 55) {
                    if (found != null && orders.delivered(found.cargo())) {
                        assertEquals(Where.CARRIER, found.where(), what);
                        world.put(id, new Found<>(found.cargo(), Where.TARGET));
                        deliveries++;
                    }
                } else if (action < 60) {
                    orders.died(carrier);
                    world.replaceAll((split, goods) -> goods.where() == Where.CARRIER && goods.cargo().carrier().equals(carrier)
                            ? new Found<>(goods.cargo(), Where.LOOSE) : goods);
                } else if (action < 75) {
                    savedWorld = new HashMap<>(world);
                } else if (action < 80) {
                    world = new HashMap<>(savedWorld);
                    orders = reload(orders);
                    var held = new ArrayList<UUID>();
                    for (var each : ids) if (orders.get(each).stage() == Stage.HELD) held.add(each);
                    orders.reconcile(world.values());
                    for (var each : held) if (orders.get(each).stage() != Stage.HELD) recoveries++;
                    crashes++;
                }
                for (var each : ids) {
                    var goods = world.get(each);
                    switch (orders.get(each).stage()) {
                        case OPEN, ASSIGNED -> assertNull(goods, what);
                        case MOVING -> assertEquals(Where.CARRIER, goods == null ? null : goods.where(), what);
                        case HELD, DELIVERED -> { }
                    }
                }
                assertEquals(0, orders.unplanned(DEMAND), what);
            }
        }
        assertTrue(crashes > 1000 && deliveries > 100 && recoveries > 10, crashes + " " + deliveries + " " + recoveries);
    }
}
