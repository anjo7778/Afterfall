package dev.afterfall;

import static dev.afterfall.SupplyRequests.Answer.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.SupplyRequests.Stage;
import dev.afterfall.SupplyRequests.Where;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Duplicate reservations, canceled deliveries and stock that a restart brings back in an older state. */
class SupplyRequestsTest {
    /** One item for every caliber, as in TaCZ. */
    private record Kind(String item, String caliber) {}

    private static final Kind NINE = new Kind("tacz:ammo", "tacz:9mm"), RIFLE = new Kind("tacz:ammo", "tacz:556x45");
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3);

    private final SupplyRequests<Kind> requests = new SupplyRequests<>();

    private static SupplyRequests<Kind> saved(Stage stage) {
        return new SupplyRequests<>(List.of(new SupplyRequests.Claim<>(A, NINE, 30, stage)));
    }

    // Duplicate reservations

    @Test
    void askingTwiceReservesOnce() {
        assertEquals(RESERVED, requests.request(A, NINE, 30, 60));
        assertEquals(KNOWN, requests.request(A, NINE, 30, 60));
        assertEquals(30, requests.free(NINE, 60));
        assertTrue(requests.pickup(A, 60));
        assertFalse(requests.pickup(A, 30));
        assertEquals(KNOWN, requests.request(A, NINE, 30, 30));
        assertTrue(requests.delivered(A));
        assertFalse(requests.delivered(A));
        assertEquals(KNOWN, requests.request(A, NINE, 30, 30));
        assertEquals(30, requests.free(NINE, 30));
    }

    @Test
    void twoRequestsCannotShareTheSameStock() {
        assertEquals(RESERVED, requests.request(A, NINE, 30, 50));
        assertEquals(SHORT, requests.request(B, NINE, 30, 50));
        assertNull(requests.stage(B));
        assertEquals(RESERVED, requests.request(C, NINE, 20, 50));
        assertEquals(0, requests.free(NINE, 50));
        // The refused request may ask again with the same number once there is more.
        assertEquals(RESERVED, requests.request(B, NINE, 30, 80));
    }

    @Test
    void calibersOfOneItemAreSeparate() {
        assertEquals(RESERVED, requests.request(A, NINE, 30, 30));
        assertEquals(RESERVED, requests.request(B, RIFLE, 30, 30));
        assertEquals(CONFLICT, requests.request(A, RIFLE, 30, 60));
        assertEquals(CONFLICT, requests.request(A, NINE, 31, 60));
    }

    @Test
    void impossibleAmountsAreRefused() {
        assertEquals(INVALID, requests.request(A, NINE, 0, 60));
        assertEquals(INVALID, requests.request(A, NINE, -5, 60));
        assertEquals(SHORT, requests.request(A, NINE, Integer.MAX_VALUE, 60));
        assertEquals(RESERVED, requests.request(A, NINE, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(SHORT, requests.request(B, NINE, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(0, requests.free(NINE, 60));
    }

    // Canceled deliveries

    @Test
    void cancelingAReservationFreesItOnce() {
        requests.request(A, NINE, 30, 60);
        assertTrue(requests.cancel(A));
        assertTrue(requests.cancel(A));
        assertEquals(60, requests.free(NINE, 60));
        assertFalse(requests.pickup(A, 60));
        assertFalse(requests.returned(A), "nothing was taken, so nothing may be put back");
        assertFalse(requests.cancel(B));
    }

    @Test
    void cancelingOnTheWayFreesNothingUntilTheGoodsAreBack() {
        requests.request(A, NINE, 30, 30);
        assertTrue(requests.pickup(A, 30));
        assertTrue(requests.cancel(A));
        assertEquals(SHORT, requests.request(B, NINE, 30, 0));
        assertFalse(requests.delivered(A));
        assertFalse(requests.forget(A));
        assertTrue(requests.returned(A));
        assertFalse(requests.returned(A));
        assertEquals(RESERVED, requests.request(B, NINE, 30, 30));
    }

    @Test
    void cancelingAfterTheDeliveryIsTooLate() {
        requests.request(A, NINE, 30, 30);
        requests.pickup(A, 30);
        requests.delivered(A);
        assertFalse(requests.cancel(A));
        assertFalse(requests.returned(A));
        assertEquals(Stage.DELIVERED, requests.stage(A));
        assertTrue(requests.forget(A));
        assertFalse(requests.forget(A));
    }

    // Stock that changes or comes back after a restart

    @Test
    void olderRequestsComeFirstWhenStockDisappears() {
        requests.request(A, NINE, 30, 60);
        requests.request(B, NINE, 30, 60);
        // A player took 20 rounds.
        assertFalse(requests.pickup(B, 40));
        assertTrue(requests.pickup(A, 40));
        assertFalse(requests.pickup(B, 10));
        assertEquals(Stage.RESERVED, requests.stage(B));
        assertTrue(requests.pickup(B, 30));
    }

    @Test
    void nothingMovesBeforeTheWorldWasChecked() {
        for (var stage : Stage.values()) {
            var loaded = saved(stage);
            assertEquals(WAIT, loaded.request(B, NINE, 1, 60));
            assertFalse(loaded.pickup(A, 60) || loaded.delivered(A) || loaded.returned(A) || loaded.cancel(A)
                    || loaded.forget(A), stage.name());
            assertEquals(30, loaded.free(NINE, 60), stage.name());
        }
    }

    @Test
    void theWorldWinsOverTheSavedStage() {
        for (var stage : Stage.values()) {
            boolean canceled = stage == Stage.RETURNING || stage == Stage.CANCELED;
            var expected = Map.of(Where.STOCK, canceled ? Stage.CANCELED : Stage.RESERVED,
                    Where.CARGO, canceled ? Stage.RETURNING : Stage.MOVING, Where.TARGET, Stage.DELIVERED);
            expected.forEach((where, result) -> {
                var loaded = saved(stage);
                loaded.settle(A, NINE, 30, where);
                loaded.resume();
                assertEquals(result, loaded.stage(A), stage + " found in " + where);
                assertFalse(loaded.held(A));
                assertEquals(result == Stage.RESERVED ? 30 : 60, loaded.free(NINE, 60));
            });
        }
    }

    @Test
    void aLostRequestIsFoundThroughItsGoods() {
        for (var where : List.of(Where.CARGO, Where.TARGET)) {
            var loaded = new SupplyRequests<Kind>(List.of());
            loaded.settle(A, NINE, 30, where);
            loaded.resume();
            assertEquals(KNOWN, loaded.request(A, NINE, 30, 60), "second delivery with goods in " + where);
        }
        var untouched = new SupplyRequests<Kind>(List.of());
        untouched.settle(A, NINE, 30, Where.STOCK);
        untouched.resume();
        assertEquals(RESERVED, untouched.request(A, NINE, 30, 60));
    }

    @Test
    void unclearGoodsAreHeld() {
        var unknown = saved(Stage.MOVING);
        unknown.settle(A, NINE, 30, Where.UNKNOWN);
        var twice = saved(Stage.MOVING);
        twice.settle(A, NINE, 30, Where.CARGO);
        twice.settle(A, NINE, 30, Where.TARGET);
        var different = saved(Stage.MOVING);
        different.settle(A, RIFLE, 30, Where.TARGET);
        var unchecked = saved(Stage.MOVING);
        var lost = new SupplyRequests<Kind>(List.of());
        lost.settle(A, NINE, 30, Where.UNKNOWN);
        for (var loaded : List.of(unknown, twice, different, unchecked, lost)) {
            loaded.resume();
            assertTrue(loaded.held(A));
            assertFalse(loaded.pickup(A, 60) || loaded.delivered(A) || loaded.returned(A) || loaded.cancel(A) || loaded.forget(A));
            assertEquals(KNOWN, loaded.request(A, NINE, 30, 60));
            assertEquals(30, loaded.free(NINE, 60));
            // Other requests go on.
            assertEquals(RESERVED, loaded.request(B, NINE, 30, 60));
        }
    }

    /** Goods outside the stock, by request. */
    private record World(Map<Kind, Integer> stock, Map<UUID, Where> goods) {
        World copy() { return new World(new HashMap<>(stock), new HashMap<>(goods)); }
    }

    private record Order(UUID id, Kind kind, int count) {}

    /**
     * Requests and world are saved at different times, and a crash loads both. Each single move of goods counts as
     * complete, which is what the transfer log is for.
     */
    @Test
    void randomCrashesNeitherLoseNorDeliverTwice() {
        int crashes = 0, deliveries = 0, returns = 0;
        for (int seed = 0; seed < 300; seed++) {
            var random = new Random(seed);
            var orders = new ArrayList<Order>();
            for (int i = 0; i < 8; i++)
                orders.add(new Order(new UUID(seed, i), random.nextBoolean() ? NINE : RIFLE, 10 + random.nextInt(21)));
            var world = new World(new HashMap<>(Map.of(NINE, 60, RIFLE, 60)), new HashMap<>());
            var claims = new SupplyRequests<Kind>();
            var savedWorld = world.copy();
            var savedClaims = claims.save();

            for (int step = 0; step < 400; step++) {
                var order = orders.get(random.nextInt(orders.size()));
                var id = order.id();
                int stock = world.stock().get(order.kind());
                var where = world.goods().get(id);
                var what = "seed " + seed + " step " + step;
                int action = random.nextInt(100);
                if (action < 25) {
                    if (claims.request(id, order.kind(), order.count(), stock) == RESERVED) assertNull(where, what);
                } else if (action < 45) {
                    if (claims.pickup(id, stock)) {
                        assertNull(where, what);
                        assertTrue(stock >= order.count(), what);
                        world.stock().put(order.kind(), stock - order.count());
                        world.goods().put(id, Where.CARGO);
                    }
                } else if (action < 60) {
                    if (claims.delivered(id)) {
                        assertEquals(Where.CARGO, where, what);
                        world.goods().put(id, Where.TARGET);
                        deliveries++;
                    }
                } else if (action < 65) {
                    claims.cancel(id);
                } else if (action < 75) {
                    if (claims.returned(id)) {
                        assertEquals(Where.CARGO, where, what);
                        world.stock().put(order.kind(), stock + order.count());
                        world.goods().remove(id);
                        returns++;
                    }
                } else if (action < 85) {
                    savedClaims = claims.save();
                } else if (action < 95) {
                    savedWorld = world.copy();
                } else {
                    world = savedWorld.copy();
                    claims = new SupplyRequests<>(savedClaims);
                    for (var each : orders)
                        claims.settle(each.id(), each.kind(), each.count(), world.goods().getOrDefault(each.id(), Where.STOCK));
                    claims.resume();
                    crashes++;
                }
                check(world, claims, orders, what);
            }
        }
        assertTrue(crashes > 1000 && deliveries > 100 && returns > 100, crashes + " " + deliveries + " " + returns);
    }

    private static void check(World world, SupplyRequests<Kind> claims, List<Order> orders, String what) {
        for (var kind : List.of(NINE, RIFLE)) {
            int total = world.stock().get(kind);
            for (var order : orders) if (order.kind().equals(kind) && world.goods().containsKey(order.id())) total += order.count();
            assertEquals(60, total, what);
        }
        var known = new HashSet<UUID>();
        for (var claim : claims.save()) {
            known.add(claim.id());
            var expected = switch (claim.stage()) {
                case RESERVED, CANCELED -> null;
                case MOVING, RETURNING -> Where.CARGO;
                case DELIVERED -> Where.TARGET;
            };
            assertEquals(expected, world.goods().get(claim.id()), what + " " + claim);
        }
        assertTrue(known.containsAll(world.goods().keySet()), what + " goods without a request");
    }
}
