package dev.afterfall;

import static dev.afterfall.Construction.Plan.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampStock.Good;
import dev.afterfall.Construction.Order;
import dev.afterfall.Construction.Plan;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import org.junit.jupiter.api.Test;

class CampGrowthTest {
    private static CampStock supplied(CampGrowth growth) {
        var salvage = new EnumMap<Good, Integer>(Good.class);
        for (var good : Good.values()) if (good.bit > Good.TIMBER.bit) salvage.put(good, good.cap);
        return new CampStock(8, 32, 32, growth.total(), false, 2047, 24000, 0, salvage, false, Optional.of(growth));
    }

    @Test
    void largerPopulationCanFundEveryPlanAndRepeatServicesUntilNeedsAreMet() {
        var growth = CampGrowth.legacy(0, false, false).observe(14, null);
        for (int i = 0; i < 100; i++) {
            var stock = supplied(growth);
            if (stock.plan() == null) break;
            var paid = stock.commit();
            assertFalse(paid.ready());
            assertEquals(stock.plan(), paid.plan());
            for (var good : Good.values()) {
                assertEquals(CampStock.cost(stock.plan(), good), stock.count(good) - paid.count(good));
            }
            var tag = CampStock.CODEC.encodeStart(NbtOps.INSTANCE, paid).getOrThrow();
            var saved = CampStock.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
            assertEquals(paid, saved);
            growth = saved.finish().growth();
        }
        assertNull(supplied(growth).plan());
        for (var plan : Plan.values()) assertTrue(growth.count(plan) > 0, plan.key);
        assertEquals(4, growth.count(FARM_V1));
        assertTrue(growth.beds() > 14);
        assertTrue(supplied(growth.observe(23, null)).ready());
    }

    @Test
    void fullCampWithoutWindowMaterialsCanStillAddShelter() {
        var population = CampGrowth.legacy(2, false, false).observe(3, null);
        var timber = new CampStock(4, 32, 32, 2, false, 7, 24000, 0, Map.of(), false, Optional.of(population));
        assertEquals(SHELTER_V1, timber.plan());
        assertEquals(5, timber.commit().finish().growth().beds());
        assertEquals(HOUSE_V1, supplied(population).plan());
    }

    @Test
    void recentDangerRedirectsTheNextOrderWithoutReplacingPaidWork() {
        var stock = supplied(CampGrowth.legacy(2, false, false).observe(2, null));
        assertEquals(HOUSE_V1, stock.plan());
        var unsafe = stock.survey(CampStock.DANGER, 200);
        assertFalse(unsafe.safe(200));
        assertEquals(WATCHTOWER_V1, unsafe.survey(7, 400).plan());
        var paid = stock.commit().survey(CampStock.DANGER, 200);
        assertEquals(HOUSE_V1, paid.plan());
        var remaining = paid.finish().survey(7, 400);
        assertEquals(15, remaining.timber());
        assertFalse(remaining.affords(WATCHTOWER_V1));
        assertTrue(remaining.affords(GATE_V1));
        assertEquals(GATE_V1, remaining.plan());
        for (int i = 1; i <= 12; i++) unsafe = unsafe.survey(7, 200 + i * 200);
        assertEquals(HOUSE_V1, unsafe.plan());
    }

    @Test
    void actualResidentAndFifthProjectSurviveUnloadAndReload() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(280), 0, 0, 0));
        var site = data.civilianHome(id(280));
        data.camps.put(site, supplied(new CampGrowth(Map.of(BARRICADE_V1, 1, SHELTER_V1, 1,
                WELL_V1, 1, FARM_V1, 1), 1, 0, Optional.empty())));
        assertTrue(data.joinCamp(site, id(281), 200));
        assertFalse(data.joinCamp(site, id(281), 200));
        assertEquals(7, data.camps.get(site).food());
        assertEquals(2, data.camps.get(site).growth().population());
        assertTrue(data.expand(site, new Order(id(282), HOUSE_V1, 24, 64, 0), 64, 200));
        var charged = data.camps.get(site);
        assertEquals(21, charged.stone());
        assertEquals(15, charged.timber());
        assertEquals(4, charged.count(Good.SAND));
        data.presence(id(280), true);
        data.presence(id(281), true);
        assertTrue(data.simulate(id(280), 400, false, false, true, true, null));
        var expected = data.camps.get(site);
        var restored = SettlementData.load(data.save(new CompoundTag(), null), null);
        var current = restored.civilianHome(id(280));
        assertEquals(current, restored.civilianHome(id(281)));
        assertEquals(expected, restored.camps.get(current));
        assertEquals(1, restored.depot(current).prepared());
        assertFalse(restored.simulate(id(280), 400, false, false, true, true, null));
        for (int i = 0; i < HOUSE_V1.cells.size(); i++) {
            current = restored.civilianHome(id(280));
            var depot = restored.depot(current);
            if (!depot.ready()) assertTrue(restored.update(current, depot, depot.pickup(SettlementData.required(current))));
            var trip = restored.depot(current);
            if (i == HOUSE_V1.cells.size() / 2) {
                var snapshot = restored.save(new CompoundTag(), null);
                restored = SettlementData.load(snapshot, null);
                current = restored.civilianHome(id(280));
                assertEquals(2, restored.survivors().size());
                assertEquals(current, restored.civilianHome(id(281)));
                assertEquals(i, Construction.completed(current));
                assertEquals(expected, restored.camps.get(current));
                assertEquals(trip, restored.depot(current));
                assertFalse(restored.deliver(current, trip, () -> fail("stale cargo")));
                trip = restored.depot(current);
            }
            assertTrue(restored.deliver(current, trip, () -> true));
            assertFalse(restored.deliver(current, trip, () -> fail("duplicate charge")));
        }
        restored = SettlementData.load(restored.save(new CompoundTag(), null), null);
        assertEquals(2, restored.survivors().size());
        assertTrue(restored.deliverySites().isEmpty());
        assertTrue(restored.civilianHome(id(280)).queue().isEmpty());
        assertEquals(expected.finish(), restored.camps.get(site));
        restored.residentKilled(id(281), 600);
        assertEquals(1, restored.camps.get(site).growth().population());
        assertEquals(5, restored.camps.get(site).built());
    }

    @Test
    void wideFootprintsAndLegacyReversedPairRemainValid() {
        var house = new Order(id(290), HOUSE_V1, 0, 64, 0);
        assertTrue(house.conflicts(new Order(id(291), CLINIC_V1, 4, 64, 0)));
        assertFalse(house.conflicts(new Order(id(292), CLINIC_V1, 5, 64, 0)));
        assertEquals(BARRICADE_V1, CampGrowth.legacy(1, true, true).active().orElseThrow());
        assertEquals(SHELTER_V1, CampGrowth.legacy(1, true, false).active().orElseThrow());
    }
}
