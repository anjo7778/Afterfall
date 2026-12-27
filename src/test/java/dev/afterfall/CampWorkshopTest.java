package dev.afterfall;

import static dev.afterfall.Construction.Plan.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.Construction.Order;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

class CampWorkshopTest {
    private static SettlementData absentFounder() {
        var data = new SettlementData();
        assertTrue(data.foundIndependent(id(610), 0, 0, 0));
        var site = data.memberHome(id(610));
        data.camps.put(site, new CampStock(8, 3, 11, 0, false, 0, 24000, 0));
        data.presence(id(610), true);
        return data;
    }

    private static SettlementData reload(SettlementData before) {
        var home = before.memberHome(id(610));
        var after = SettlementData.load(before.save(new CompoundTag(), null), null);
        assertEquals(home, after.memberHome(id(610)));
        assertEquals(before.camps.get(home), after.camps.get(home));
        assertEquals(before.camps.workshop.kits(home), after.camps.workshop.kits(home));
        assertEquals(before.depot(home), after.depot(home));
        assertEquals(before.survivors(), after.survivors());
        return after;
    }

    private static Order order(CampWorkshop.Kit kit, int x) {
        return new Order(kit.id(), kit.plan(), x, 64, 0);
    }

    private static SettlementData finish(SettlementData data, int x, int now) {
        var site = data.memberHome(id(610));
        var kit = data.camps.workshop.first(site);
        assertNotNull(kit);
        var before = data.camps.get(site);
        assertFalse(data.expand(site, new Order(id(611), kit.plan(), x, 64, 0), 64, now));
        assertSame(kit, data.camps.workshop.first(site));
        assertTrue(data.expand(site, order(kit, x), 64, now));
        assertFalse(data.expand(site, order(kit, x), 64, now));
        assertEquals(before.activate(kit.plan()), data.camps.get(site));
        assertEquals(kit.prepared(), data.depot(site).prepared());
        data = reload(data);
        for (int i = 0; i < kit.plan().cells.size(); i++) {
            var current = data.memberHome(id(610));
            var cargo = data.depot(current);
            assertEquals(kit.id(), current.queue().getFirst().id());
            assertEquals(kit.plan().cells.size() - i, cargo.prepared());
            assertFalse(data.deliver(current, cargo, () -> false));
            assertTrue(data.deliver(current, cargo, () -> true));
            assertFalse(data.deliver(current, cargo, () -> fail("duplicate delivery")));
        }
        assertEquals(before.activate(kit.plan()).finish(), data.camps.get(site));
        assertTrue(data.deliverySites().isEmpty());
        return reload(data);
    }

    @Test
    void twoProjectsPaidAndPreparedWhileAwayTransferOnceToLoadedSites() {
        var data = absentFounder();
        for (int tick = 200; tick <= 4200; tick += 200) {
            assertTrue(data.simulate(id(610), tick, false, false, true, true, null));
            data = reload(data);
            assertFalse(data.simulate(id(610), tick, false, false, true, true, null));
            var site = data.memberHome(id(610));
            var kits = data.camps.workshop.kits(site);
            assertEquals(tick <= 600 ? 1 : 2, kits.size());
            assertEquals(Math.min(20, tick / 200), kits.stream().mapToInt(CampWorkshop.Kit::prepared).sum());
            assertEquals(0, data.camps.get(site).built());
            assertEquals(1, data.camps.get(site).growth().beds());
            assertEquals(0, data.camps.get(site).stone());
            assertEquals(tick <= 600 ? 11 : 0, data.camps.get(site).timber());
            assertTrue(site.queue().isEmpty());
            assertTrue(data.deliverySites().isEmpty());
        }
        var site = data.memberHome(id(610));
        assertEquals(3, data.camps.get(site).food());
        assertEquals(BARRICADE_V1, data.camps.workshop.first(site).plan());
        data.presence(id(610), false);
        data = finish(data, 8, 4200);
        assertEquals(SHELTER_V1, data.camps.workshop.first(site).plan());
        data = finish(data, -8, 4200);
        assertEquals(2, data.camps.get(site).built());
        assertEquals(3, data.camps.get(site).growth().beds());
        assertTrue(data.camps.workshop.kits(site).isEmpty());
        assertFalse(data.save(new CompoundTag(), null).contains("CampKits"));
    }

    @Test
    void partialKitAndActiveOrderShareOneClockAndNeverSpendTwice() {
        var data = absentFounder();
        var site = data.memberHome(id(610));
        assertTrue(data.simulate(id(610), 200, false, false, true, true, null));
        var kit = data.camps.workshop.first(site);
        assertEquals(1, kit.prepared());
        data.presence(id(610), false);
        assertTrue(data.expand(site, order(kit, 8), 64, 200));
        data.presence(id(610), true);
        for (int tick = 400; tick <= 800; tick += 200) {
            assertTrue(data.simulate(id(610), tick, false, false, true, true, null));
            data = reload(data);
            assertEquals(Math.min(3, tick / 200), data.depot(site).prepared());
            assertEquals(tick < 800 ? 0 : 1, data.camps.workshop.kits(site).size());
        }
        assertEquals(1, data.camps.workshop.first(site).prepared());
        assertEquals(SHELTER_V1, data.camps.workshop.first(site).plan());
        assertEquals(0, data.camps.get(site).timber());
    }

    @Test
    void dangerAndCorruptKitsCannotCreateOrReplayWork() {
        var data = absentFounder();
        var site = data.memberHome(id(610));
        assertTrue(data.simulate(id(610), 200, false, false, true, true, null));
        var paid = data.camps.workshop.kits(site);
        data.camps.put(site, data.camps.get(site).survey(CampStock.DANGER, 400));
        assertTrue(data.simulate(id(610), 24000, false, false, true, true, null));
        assertEquals(paid, data.camps.workshop.kits(site));
        assertFalse(data.expand(site, order(paid.getFirst(), 8), 64, 24000));
        for (int variant = 0; variant < 3; variant++) {
            var tag = data.save(new CompoundTag(), null);
            var kits = tag.getCompound("CampKits").getList(site.id().toString(), Tag.TAG_COMPOUND);
            if (variant == 0) kits.getCompound(0).putInt("Prepared", 4);
            if (variant == 1) {
                kits.getCompound(0).putInt("Prepared", 3);
                kits.add(kits.getCompound(0).copy());
            }
            if (variant == 2) tag.remove("CampStores");
            var blocked = SettlementData.load(tag, null);
            assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));
        }
    }
}
