package dev.afterfall;

import static dev.afterfall.Construction.Plan.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampStock.Good;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class CampLongAbsenceTest {
    private static final UUID FOUNDER = id(621);
    private static final long DAY = 24000;

    private static SettlementData reopen(SettlementData data) {
        var site = data.memberHome(FOUNDER);
        var loaded = SettlementData.load(data.save(new CompoundTag(), null), null);
        assertEquals(data.survivors(), loaded.survivors());
        assertEquals(1, loaded.survivors().size());
        assertEquals(data.ration(FOUNDER), loaded.ration(FOUNDER));
        assertEquals(site, loaded.memberHome(FOUNDER));
        assertEquals(data.camps.get(site), loaded.camps.get(site));
        assertEquals(data.camps.workshop.kits(site), loaded.camps.workshop.kits(site));
        assertEquals(data.depot(site), loaded.depot(site));
        return loaded;
    }

    private static void away(SettlementData data, long now) {
        assertTrue(data.simulate(FOUNDER, now, false, false, true, true, null));
    }

    @Test
    void distantFarmFeedsFounderForOneHundredDaysThenTransfersExactlyOnce() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(FOUNDER, 0, 0, 0));
        var home = data.memberHome(FOUNDER);
        var original = home;
        var growth = new CampGrowth(Map.of(BARRICADE_V1, 1, SHELTER_V1, 1), 1, 0, Optional.empty());
        // Legacy expiry at day one. No food in the environment, no kitchen, no trading partner.
        data.camps.put(home, new CampStock(8, 0, 5, 2, false, 0, DAY, 0, Map.of(Good.SEEDS, 2),
                false, Optional.of(growth)));
        data.presence(FOUNDER, true);
        for (long now = Ration.INTERVAL; now <= 100 * DAY; now += Ration.INTERVAL) {
            away(data, now);
            if (now == 4000) assertEquals(3, data.camps.get(home).food());
            if (now == 4200) assertEquals(4, data.camps.get(home).food());
            if (now % DAY == 0) {
                data = reopen(data);
                home = data.memberHome(FOUNDER);
                assertFalse(data.simulate(FOUNDER, now, false, false, true, true, null));
                assertTrue(data.canWorkAway(FOUNDER));
                assertEquals(7, data.camps.get(home).food());
                assertEquals(1, data.ration(FOUNDER).bread());
                assertEquals(1, data.camps.workshop.kits(home).size());
                assertEquals(0, data.camps.get(home).growth().count(FARM_V1));
                assertEquals(0, data.camps.get(home).timber());
                assertEquals(0, data.camps.get(home).count(Good.SEEDS));
                assertEquals(0, data.camps.get(home).trades());
            }
        }

        var kit = data.camps.workshop.first(home);
        assertEquals(FARM_V1, kit.plan());
        assertTrue(kit.complete());
        var before = data.camps.get(home);
        assertEquals(1, data.camps.workshop.services(home, before, null).count(FARM_V1));
        data.presence(FOUNDER, false);
        var order = new Construction.Order(kit.id(), kit.plan(), 8, 64, 0);
        // The same ID survives reload. Only the settlement from the current roster can accept work.
        assertEquals(original, home);
        assertNotSame(original, home);
        assertFalse(data.expand(original, order, 64, 100 * DAY));
        assertSame(kit, data.camps.workshop.first(home));
        assertEquals(before, data.camps.get(home));
        assertNull(data.depot(home));
        assertTrue(data.expand(home, order, 64, 100 * DAY));
        data = reopen(data);
        home = data.memberHome(FOUNDER);
        assertTrue(data.camps.workshop.kits(home).isEmpty());
        for (int i = 0; i < FARM_V1.cells.size(); i++) {
            var site = data.memberHome(FOUNDER);
            var cargo = data.depot(site);
            assertEquals(1, data.camps.workshop.services(site, data.camps.get(site), cargo).count(FARM_V1));
            assertTrue(data.deliver(site, cargo, () -> true));
            assertFalse(data.deliver(site, cargo, () -> fail("duplicate delivery")));
        }
        data = reopen(data);
        home = data.memberHome(FOUNDER);
        assertEquals(before.activate(FARM_V1).finish(), data.camps.get(home));
        assertEquals(1, data.camps.workshop.services(data.memberHome(FOUNDER), data.camps.get(home), null).count(FARM_V1));
        assertTrue(data.deliverySites().isEmpty());
    }

    @Test
    void oldSurveyCanFundNewProjectsLongAfterDayOneButDangerHaltsWork() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(FOUNDER, 0, 0, 0));
        var site = data.memberHome(FOUNDER);
        data.camps.put(site, new CampStock(5, 2, 0, 0, false, Good.STONE.bit, DAY, 0));
        data.presence(FOUNDER, true);
        data = reopen(data);
        away(data, DAY * 100);
        var kit = data.camps.workshop.first(site);
        assertNotNull(kit);
        assertEquals(BARRICADE_V1, kit.plan());
        assertEquals(1, kit.prepared());
        assertEquals(0, data.camps.get(site).stone());
        data.camps.put(site, data.camps.get(site).survey(CampStock.DANGER, DAY * 100));
        data = reopen(data);
        away(data, DAY * 101);
        assertEquals(kit, data.camps.workshop.first(site));
        assertEquals(0, data.camps.get(site).stone());
        var seller = new CampStock(4, 3, 0, 0, false, 7, DAY, 0);
        var buyer = new CampStock(0, 0, 1, 0, false, CampStock.UNSAFE, DAY, 0);
        var exchange = buyer.barter(seller, DAY * 101);
        assertNotNull(exchange);
        assertEquals(1, exchange.buyer().food());
        assertEquals(3, exchange.seller().food());
        assertEquals(1, exchange.seller().timber());
        assertNull(buyer.barter(seller.survey(CampStock.DANGER, DAY), DAY * 101));
    }
}
