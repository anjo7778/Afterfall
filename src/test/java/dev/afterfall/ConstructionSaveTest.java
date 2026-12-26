package dev.afterfall;

import static dev.afterfall.Construction.*;
import static dev.afterfall.SettlementRoster.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

class ConstructionSaveTest {
    private final UUID home = new UUID(2, 1);
    private final Order first = new Order(new UUID(4, 1), Plan.BARRICADE_V1, -5, 74, 10);
    private final Order second = new Order(new UUID(4, 2), Plan.SHELTER_V1, 12, 74, 10);

    private SettlementData fixture() {
        var data = new SettlementData();
        assertTrue(data.found(home, Owner.FACTION, new UUID(3, 1), 0, 0, Optional.empty()));
        assertTrue(data.enqueue(data.settlements().getFirst(), first));
        assertTrue(data.enqueue(data.settlements().getFirst(), second));
        return data;
    }

    @Test
    void failedOrNestedWorkCannotDoubleChargeOrAdvance() {
        var data = fixture();
        var site = data.settlements().getFirst();
        data.setDirty(false);
        assertFalse(data.work(site, Material.OAK_LOG, () -> fail("wrong material charged")));
        assertFalse(data.work(site, Material.COBBLESTONE, () -> false));
        assertFalse(data.isDirty());
        assertTrue(data.work(site, Material.COBBLESTONE, () -> {
            assertFalse(data.cancel(site, 0));
            assertFalse(data.work(site, Material.COBBLESTONE, () -> fail("reentry")));
            return true;
        }));
        assertTrue(data.isDirty());
        assertFalse(data.work(site, Material.COBBLESTONE, () -> fail("stale")));
        var loaded = SettlementData.load(data.save(new CompoundTag(), null), null);
        assertEquals(data.settlements(), loaded.settlements());
        assertEquals(first.at(1), loaded.settlements().getFirst().project().orElseThrow());
        assertTrue(loaded.cancel(loaded.settlements().getFirst(), 0));
        assertEquals(second.at(0), loaded.settlements().getFirst().project().orElseThrow());
    }

    @Test
    void unknownPlanBlocksWrites() {
        var saved = fixture().save(new CompoundTag(), null);
        saved.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0)
                .getList("Queue", Tag.TAG_COMPOUND).getCompound(0).putString("Plan", "UNSUPPORTED");
        var blocked = SettlementData.load(saved, null);
        assertThrows(IllegalStateException.class, () -> blocked.save(new CompoundTag(), null));
    }
}
