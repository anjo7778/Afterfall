package dev.afterfall;

import static dev.afterfall.Construction.*;
import static dev.afterfall.Construction.Material.*;
import static dev.afterfall.SettlementRoster.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DepotTest {
    @Test
    void interruptionsAndExactBills() {
        var home = new Settlement(new UUID(1, 1), Owner.PLAYER, new UUID(2, 2), 0, 0, Optional.empty());
        var wall = new Order(new UUID(3, 3), Plan.BARRICADE_V1, 0, 0, 0);
        var roof = new Order(new UUID(4, 4), Plan.SHELTER_V1, 5, 0, 0);
        var site = next(enqueue(enqueue(home, wall), roof), wall.at(0), COBBLESTONE);
        var depot = new Depot(1, 2, 3, 0, 0, 0, Optional.empty(), false)
                .supply(site, COBBLESTONE, 64).supply(site, OAK_LOG, 64).supply(site, OAK_PLANKS, 64);
        assertEquals(2, depot.stone());
        assertEquals(8, depot.logs());
        assertEquals(9, depot.planks());
        assertSame(depot, depot.supply(site, COBBLESTONE, 1));
        var active = depot.assign(Optional.of(new UUID(5, 5)));
        assertThrows(IllegalStateException.class, () -> active.delivered(COBBLESTONE));
        var trip = active.pickup(COBBLESTONE);
        assertSame(trip, trip.pickup(COBBLESTONE));
        assertSame(trip, trip.withdraw(COBBLESTONE));
        assertEquals(depot, trip.assign(Optional.empty()));
        assertEquals(0, depot.withdraw(COBBLESTONE).stone());
        var stock = active;
        while (!site.queue().isEmpty()) {
            var material = site.queue().getFirst().plan().cells.get(completed(site)).material();
            stock = stock.pickup(material).delivered(material);
            site = next(site, site.project().orElseThrow(), material);
        }
        assertEquals(0, stock.stone() + stock.logs() + stock.planks());
        assertSame(stock, stock.pickup(COBBLESTONE));
    }
}
