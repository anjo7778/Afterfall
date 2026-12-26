package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.SettlementRoster.Needs;
import org.junit.jupiter.api.Test;

class RationTest {
    @Test
    void oneMealAcrossTransitionsAndNoDisabledBackfill() {
        var initial = new Needs(16, 23, 41);
        var stock = new Ration(2, 100, false);
        assertSame(stock, stock.step(initial, 299, true).stock());
        var meal = stock.presence(true).step(initial, 300, true);
        assertEquals(new Ration(1, 300, true), meal.stock());
        assertEquals(new Needs(0, 23, 41), meal.needs());
        var loaded = meal.stock().presence(false);
        assertEquals(stock.step(initial, 300, true).stock(), loaded);
        assertSame(loaded, loaded.step(meal.needs(), 300, true).stock());
        assertSame(loaded, loaded.step(meal.needs(), 99, true).stock());
        var later = loaded.step(meal.needs(), 100000, true);
        assertEquals(new Needs(4, 23, 41), later.needs());
        assertEquals(1, later.stock().bread());
    }

    @Test
    void shortageSafetyAndFiniteStock() {
        var hungry = new Needs(99, 0, 0);
        var empty = new Ration(0, 0, true);
        assertEquals(100, empty.step(hungry, 200, true).needs().hunger());
        var wait = empty.supply().step(hungry, 200, false);
        assertEquals(1, wait.stock().bread());
        var fed = wait.stock().step(wait.needs(), 400, true);
        assertEquals(80, fed.needs().hunger());
        assertEquals(0, fed.stock().bread());
        var full = new Ration(Ration.LIMIT, 0, false);
        assertSame(full, full.supply());
        assertThrows(IllegalArgumentException.class, () -> new Ration(-1, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new Ration(Ration.LIMIT + 1, 0, false));
    }
}
