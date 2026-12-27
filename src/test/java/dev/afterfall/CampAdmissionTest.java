package dev.afterfall;

import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class CampAdmissionTest {
    @Test
    void residentGetsToEatBeforeNewAdmissionEvenAcrossReload() {
        var data = new SettlementData();
        var leader = id(301);
        var resident = id(302);
        var newcomer = id(303);
        assertTrue(data.foundIndependent(leader, 0, 0, 0));
        var home = data.civilianHome(leader);
        // One old barricade and one shelter provide room for three.
        data.camps.put(home, new CampStock(3, 0, 0, 2, false, 0, 24000, 0));
        assertTrue(data.joinCamp(home, resident, 200));
        var empty = new CampStock(0, 0, 0, 2, false, 0, 24000, 0).observe(2, null, 200);
        data.camps.put(home, empty);
        for (int tick = 400; tick <= 2200; tick += 200) {
            assertTrue(data.simulate(resident, tick, true, true, false, true, null));
        }
        assertFalse(data.canWorkAway(resident));
        var full = new CampStock(8, 0, 0, 2, false, 0, 24000, 0).observe(2, null, 2200);
        data.camps.put(home, full);
        data = SettlementData.load(data.save(new CompoundTag(), null), null);
        home = data.civilianHome(leader);
        assertFalse(data.joinCamp(home, newcomer, 2200));
        assertEquals(full, data.camps.get(home));
        assertNull(data.ration(newcomer));
        assertEquals(2, data.survivors().size());

        assertTrue(data.simulate(resident, 2400, true, true, false, true, null));
        assertEquals(1, data.ration(resident).bread());
        assertFalse(data.joinCamp(home, newcomer, 2400));
        assertEquals(7, data.camps.get(home).food());
        assertTrue(data.simulate(resident, 2600, true, true, false, true, null));
        assertTrue(data.canWorkAway(resident));
        assertTrue(data.joinCamp(home, newcomer, 2600));
        assertFalse(data.joinCamp(home, newcomer, 2600));
        assertEquals(5, data.camps.get(home).food());
        assertEquals(1, data.ration(newcomer).bread());
        assertEquals(3, data.survivors().size());
    }

    @Test
    void noSpaceInsufficientMealsAndUnsafeSurveyNeverDebitStock() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(311), 0, 0, 0));
        var home = data.civilianHome(id(311));
        for (var stock : new CampStock[]{
                new CampStock(8, 0, 0, 0, false, 0, 24000, 0),
                new CampStock(2, 0, 0, 2, false, 0, 24000, 0),
                new CampStock(8, 0, 0, 2, false, CampStock.UNSAFE, 200, 0)}) {
            data.camps.put(home, stock);
            assertFalse(data.joinCamp(home, id(312), 200));
            assertEquals(stock, data.camps.get(home));
            assertEquals(1, data.survivors().size());
            assertNull(data.ration(id(312)));
        }
    }
}
