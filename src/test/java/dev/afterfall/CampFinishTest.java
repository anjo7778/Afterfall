package dev.afterfall;

import static dev.afterfall.Construction.Plan.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.CampStock.Good;
import dev.afterfall.SettlementRoster.Role;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CampFinishTest {
    private static SettlementData reopen(SettlementData data, Path file) throws IOException {
        NbtIo.writeCompressed(data.save(new CompoundTag(), null), file);
        var restored = SettlementData.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), null);
        assertEquals(3, restored.survivors().size());
        assertEquals(data.survivors(), restored.survivors());
        assertEquals(data.settlements(), restored.settlements());
        var site = restored.memberHome(id(601));
        assertEquals(3, restored.camps.get(site).growth().population());
        assertEquals(data.camps.get(site), restored.camps.get(site));
        assertEquals(data.depot(site), restored.depot(site));
        for (var person : restored.survivors()) {
            assertEquals(site, restored.memberHome(person.id()));
            assertEquals(data.ration(person.id()), restored.ration(person.id()));
        }
        return restored;
    }

    @Test
    void lastFarmDeliveryAndFirstHarvestStraddleTwoUnloads(@TempDir Path dir) throws IOException {
        var builder = id(601);
        var guard = id(602);
        var civilian = id(603);
        var members = List.of(builder, guard, civilian);
        var data = new SettlementData();
        assertTrue(data.foundIndependent(builder, 0, 0, 0));
        var home = data.memberHome(builder);
        var growth = new CampGrowth(Map.of(SHELTER_V1, 1, BARRICADE_V1, 1), 1, 0, Optional.empty());
        data.camps.put(home, new CampStock(8, 0, 5, 2, false, 0, 24000, 0, Map.of(Good.SEEDS, 2),
                false, Optional.of(growth)));
        assertTrue(data.joinCamp(home, guard, 0, Role.MILITARY));
        assertTrue(data.joinCamp(home, civilian, 0));
        assertTrue(data.expand(home, new Construction.Order(id(604), FARM_V1, 8, 64, 0), 64, 0));
        for (int i = 0; i < FARM_V1.cells.size(); i++) {
            var site = data.memberHome(builder);
            var depot = data.depot(site);
            assertTrue(data.update(site, depot, depot.pickup(SettlementData.required(site))));
            if (i + 1 < FARM_V1.cells.size()) assertTrue(data.deliver(site, data.depot(site), () -> true));
        }

        var last = data.memberHome(builder);
        assertTrue(data.depot(last).carrying());
        for (var person : members) {
            data.presence(person, true);
            assertTrue(data.simulate(person, 200, false, false, true, true, null));
        }
        assertEquals(1, data.depot(last).prepared());
        assertEquals(1, data.depot(last).planks());
        assertEquals(5, data.camps.get(last).food());
        assertEquals(0, data.camps.get(last).timber());
        assertEquals(0, data.camps.get(last).count(Good.SEEDS));
        var staged = reopen(data, dir.resolve("before.dat"));
        var blocked = staged.memberHome(builder);
        staged.presence(builder, false);
        assertFalse(staged.deliver(blocked, staged.depot(blocked), () -> false));
        staged.presence(builder, true);
        var returned = reopen(staged, dir.resolve("blocked.dat"));
        var site = returned.memberHome(builder);
        var cargo = returned.depot(site);
        assertEquals(FARM_V1.cells.size() - 1, Construction.completed(site));
        returned.presence(builder, false);
        assertFalse(returned.deliver(site, staged.depot(blocked), () -> fail("old cargo")));
        assertTrue(returned.deliver(site, cargo, () -> true));
        assertFalse(returned.deliver(site, cargo, () -> fail("duplicate final block")));
        returned.presence(builder, true);

        var complete = reopen(returned, dir.resolve("after.dat"));
        assertTrue(complete.deliverySites().isEmpty());
        assertTrue(complete.memberHome(builder).queue().isEmpty());
        assertEquals(data.camps.get(last).finish(), complete.camps.get(site));
        assertFalse(complete.deliver(site, cargo, () -> fail("replayed after restart")));
        for (var person : members) assertFalse(complete.simulate(person, 200, false, false, true, true, null));
        assertEquals(5, complete.camps.get(site).food());
        for (var person : members) assertTrue(complete.simulate(person, 400, false, false, true, true, null));
        var harvested = reopen(complete, dir.resolve("harvest.dat"));
        for (var person : members) assertFalse(harvested.simulate(person, 400, false, false, true, true, null));
        assertEquals(1, harvested.camps.get(site).growth().count(FARM_V1));
        assertEquals(6, harvested.camps.get(site).food(), "one farm, no kitchen, no surveyed food");
    }

    @Test
    void naturallyAvailableFoodCanStillBeGatheredSeparately() {
        var growth = new CampGrowth(Map.of(FARM_V1, 1), 1, 0, Optional.empty());
        var farm = new CampStock(0, 0, 0, 1, false, 0, 24000, 0, Map.of(), false, Optional.of(growth));
        assertEquals(1, farm.produce(200).forage(200).food());
        assertEquals(2, farm.survey(Good.FOOD.bit, 0).produce(200).forage(200).food());
        assertEquals(1, farm.produce(24000).forage(24000).food());
        assertEquals(0, farm.survey(CampStock.UNSAFE, 0).produce(24000).forage(24000).food());
    }
}
