package dev.afterfall;

import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampStock.Good;
import dev.afterfall.Construction.Order;
import dev.afterfall.Construction.Plan;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class CampEconomyTest {
    private static SettlementData reload(SettlementData data) {
        return SettlementData.load(data.save(new CompoundTag(), null), null);
    }

    @Test
    void noDonationNeededAndAnUnsafeSurveyStopsGatheringAcrossUnload() {
        var data = new SettlementData();
        var worker = id(201);
        assertTrue(data.foundIndependent(worker, 0, 0, 0));
        var site = data.civilianHome(worker);
        assertEquals(0, data.ration(worker).bread());
        assertTrue(data.simulate(worker, 200, true, true, false, true, 7));
        assertEquals(1, data.ration(worker).bread());
        assertEquals(0, data.camps.get(site).food());
        assertFalse(data.simulate(worker, 200, true, true, false, true, 7));
        data.presence(worker, true);
        assertTrue(data.simulate(worker, 400, false, false, true, true, null));
        assertEquals(1, data.camps.get(site).food());
        assertTrue(data.simulate(worker, 600, true, false, false, true, 7));
        var stopped = data.camps.get(site);
        assertFalse(stopped.safe(600));
        data.presence(worker, true);
        var restored = reload(data);
        assertTrue(restored.simulate(worker, 800, false, false, true, true, null));
        assertEquals(stopped, restored.camps.get(site));
        var known = CampStock.EMPTY.survey(7, 0);
        assertEquals(1, known.forage(24000).food());
        assertEquals(1, known.forage(2400000).food());
        var danger = known.survey(CampStock.DANGER, 200);
        assertSame(danger, danger.forage(2400000));
    }

    @Test
    void threatenedBuyerTradesOnlyWithNearbySafeSurplusAndCannotReplayPayment() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(211), 0, 0, 0));
        assertTrue(data.foundIndependent(id(212), 90, 0, 0));
        assertTrue(data.foundIndependent(id(213), 300, 0, 0));
        var buyer = data.civilianHome(id(211));
        var seller = data.civilianHome(id(212));
        var distant = data.civilianHome(id(213));
        var goods = new CampStock(3, 3, 0, 0, false, 7, 24000, 0);
        var payment = new CampStock(0, 0, 2, 0, false, -1, 24000, 0);
        assertNull(payment.barter(goods.survey(CampStock.UNSAFE, 0), 200));
        assertNull(CampStock.EMPTY.barter(goods, 200));
        data.camps.put(buyer, payment);
        data.camps.put(seller, goods);
        data.camps.put(distant, goods);
        assertTrue(data.simulate(id(211), 200, true, false, false, true, 7));
        assertEquals(1, data.ration(id(211)).bread());
        assertEquals(1, data.camps.get(buyer).timber());
        assertEquals(2, data.camps.get(seller).food());
        assertEquals(1, data.camps.get(seller).timber());
        assertEquals(1, data.camps.get(seller).trades());
        var restored = reload(data);
        assertFalse(restored.simulate(id(211), 200, true, false, false, true, 7));
        assertTrue(restored.simulate(id(211), 400, true, false, false, true, 7));
        assertEquals(data.camps.get(buyer).survey(CampStock.UNSAFE, 400), restored.camps.get(buyer));
        assertEquals(data.camps.get(seller), restored.camps.get(seller));
        assertEquals(goods, restored.camps.get(distant));
    }

    @Test
    void independentConstructionSurvivesEveryPickupAndCannotBeReclaimedByPlayer() {
        var data = new SettlementData();
        var founder = id(221);
        assertTrue(data.foundIndependent(founder, 0, 0, 0));
        var home = data.civilianHome(founder);
        for (int t = 200; t <= 12000; t += 200) {
            assertTrue(data.simulate(founder, t, true, true, false, true, 7));
        }
        assertTrue(data.camps.get(home).ready());
        for (int n = 0; n < 2; n++) {
            var site = data.civilianHome(founder);
            var plan = n == 0 ? Plan.BARRICADE_V1 : Plan.SHELTER_V1;
            var order = new Order(id(222 + n), plan, 6, 64, n * 6);
            var reserves = data.camps.get(site);
            assertTrue(data.expand(site, order, 64, 12000));
            assertFalse(data.expand(site, order, 64, 12000));
            assertEquals(reserves.commit(), data.camps.get(site));
            for (int i = 0; i < plan.cells.size(); i++) {
                var current = data.civilianHome(founder);
                assertEquals(order.at(i), current.project().orElseThrow());
                var depot = data.depot(current);
                assertTrue(depot.sponsor().isEmpty());
                assertFalse(data.reclaim(current, id(227), depot));
                assertTrue(data.update(current, depot, depot.pickup(SettlementData.required(current))));
                data = reload(data);
                var loaded = data.civilianHome(founder);
                var cargo = data.depot(loaded);
                assertTrue(cargo.carrying());
                assertFalse(data.deliver(loaded, cargo, () -> false));
                assertTrue(data.deliver(loaded, cargo, () -> true));
                assertFalse(data.deliver(loaded, cargo, () -> fail("duplicate delivery")));
            }
            data = reload(data);
            assertEquals(home, data.civilianHome(founder));
            assertEquals(reserves.commit().finish(), data.camps.get(home));
            assertTrue(data.deliverySites().isEmpty());
        }
    }

    @Test
    void missingCommittedStockBlocksWrites() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(231), 0, 0, 0));
        var site = data.civilianHome(id(231));
        data.camps.put(site, new CampStock(2, 3, 0, 0, false, 7, 24000, 0));
        assertTrue(data.expand(site, new Order(id(232), Plan.BARRICADE_V1, 0, 64, 6), 64, 200));
        var tag = data.save(new CompoundTag(), null);
        tag.remove("Depots");
        var blocked = SettlementData.load(tag, null);
        assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));
    }

    @Test
    void localSalvageCanPayForFoodWithoutGivingUpBuildingStock() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(241), 0, 0, 0));
        var home = data.civilianHome(id(241));
        var supplies = new CampStock(0, 3, 0, 0, false, 0, 24000, 0);
        for (var good : Good.values()) {
            if (good.bit <= Good.TIMBER.bit) continue;
            supplies = supplies.survey(good.bit, 0).forage(200);
            assertEquals(1, supplies.count(good));
        }
        data.camps.put(home, supplies);
        var saved = reload(data).camps.get(home);
        assertEquals(supplies, saved);
        var buyer = saved.survey(CampStock.UNSAFE, 400);
        assertSame(buyer, buyer.forage(600));
        var seller = new CampStock(4, 3, 0, 0, false, 7, 24000, 0);
        var swap = buyer.barter(seller, 600);
        assertNotNull(swap);
        assertEquals(1, swap.buyer().food());
        assertEquals(3, swap.buyer().stone());
        assertEquals(1, swap.seller().salvage().size());
        for (var good : Good.values()) {
            assertEquals(buyer.count(good) + seller.count(good),
                    swap.buyer().count(good) + swap.seller().count(good));
        }
    }

    @Test
    void timberRichCampCanBuildShelterFirstAndRememberItsDecision() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(251), 0, 0, 0));
        var site = data.civilianHome(id(251));
        var stock = new CampStock(2, 0, 11, 0, false, Good.TIMBER.bit, 24000, 0);
        data.camps.put(site, stock);
        assertTrue(stock.ready());
        assertEquals(Plan.SHELTER_V1, stock.plan());
        assertTrue(data.expand(site, new Order(id(252), Plan.SHELTER_V1, 6, 64, 0), 64, 200));
        var loaded = reload(data);
        var committed = loaded.camps.get(site);
        assertEquals(Plan.SHELTER_V1, committed.plan());
        assertEquals(0, committed.timber());
        assertEquals(8, loaded.depot(site).logs());
        assertEquals(9, loaded.depot(site).planks());
        assertEquals(Plan.BARRICADE_V1, committed.finish().plan());
        assertFalse(committed.finish().ready());
    }
}
