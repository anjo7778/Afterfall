package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampLayout.Square;
import dev.afterfall.Construction.Plan;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class CampLayoutTest {
    @Test
    void fullDayHundredTownFitsBeforeAnyChunkIsSent() {
        var past = CampHistory.at(42, new CampHistory.Site(0, 0), 100, 0);
        var unseen = List.of(new Square(-1, 0), new Square(-2, 0), new Square(-1, -1),
                new Square(-2, -1), new Square(-1, 1));
        var lots = CampLayout.arrange(past.buildings(), unseen, (x, z) -> 64).orElseThrow();
        assertEquals(18, lots.size());
        var occupied = new HashSet<String>();
        for (var plan : Plan.values()) {
            assertEquals(Collections.frequency(past.buildings(), plan),
                    lots.stream().filter(l -> l.plan() == plan).count());
        }
        for (var lot : lots) for (var cell : lot.plan().cells) {
            int x = lot.x() + cell.dx();
            int z = lot.z() + cell.dz();
            assertTrue(unseen.contains(new Square(x >> 4, z >> 4)));
            assertTrue(insidePad(x) && insidePad(z));
            assertTrue(occupied.add(x + "/" + (lot.y() + cell.dy()) + "/" + z));
        }
        assertEquals(389, occupied.size());
        assertTrue(CampLayout.arrange(past.buildings(), unseen.subList(0, 4), (x, z) -> 64).isEmpty());
    }

    private static boolean insidePad(int x) {
        int local = x & 15;
        return local >= 1 && local <= 6 || local >= 9 && local <= 14;
    }

    @Test
    void blockedAndSlopingLotsNeverReturnPartialTowns() {
        var a = new Square(0, 0);
        var b = new Square(1, 0);
        var plans = Collections.nCopies(4, Plan.HOUSE_V1);
        CampLayout.Terrain obstacle = (x, z) -> x == 3 && z == 3 ? CampLayout.Terrain.BLOCKED : 64;
        assertTrue(CampLayout.arrange(plans, List.of(a, a), obstacle).isEmpty());
        assertTrue(CampLayout.arrange(plans, List.of(a), (x, z) -> x + z).isEmpty());
        var lots = CampLayout.arrange(plans, List.of(a, b), obstacle).orElseThrow();
        assertEquals(4, lots.size());
        assertEquals(1, lots.stream().filter(lot -> lot.x() >= 16).count());
        assertTrue(CampLayout.arrange(List.of(), List.of(), obstacle).orElseThrow().isEmpty());
    }
}
