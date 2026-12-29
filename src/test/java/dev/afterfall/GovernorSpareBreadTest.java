package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static dev.afterfall.SupplyWarehouse.Good.BREAD;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.SupplyWarehouse.Good;
import dev.afterfall.SupplyWarehouse.Store;
import dev.afterfall.SupplyWarehouse.Trip;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Warehouse accounting only. The hosted integrated world exercises eligibility and travel. */
class GovernorSpareBreadTest {
    private static final UUID HOME = id(1), OWNER = id(2), OFFICER = id(3), COURIER = id(4);
    private static final List<UUID> RESIDENTS = List.of(OFFICER, COURIER);
    private static final int STEP = Ration.INTERVAL;
    private static final Depot DEPOT = new Depot(0, 64, 0, 0, 1, 0, Optional.empty(), false);

    @TempDir Path directory;
    private SettlementData data;
    private Settlement site;
    private Store store;

    private void start(int loaves, Trip trip) throws IOException {
        data = new SettlementData();
        assertTrue(data.found(HOME, Owner.PLAYER, OWNER, 0, 0, Optional.empty()));
        site = data.settlement(HOME);
        for (var id : RESIDENTS) {
            assertTrue(data.register(id, Role.CIVILIAN, Role.CIVILIAN.initial,
                    new Needs(Ration.MEAL, 0, 0), Personality.BOLD));
            assertTrue(data.recruit(id, HOME));
            data.enroll(id, 0);
            data.presence(id, true);
        }
        assertTrue(data.governors.appoint(site, OWNER, OFFICER, 0));
        assertTrue(data.governors.setMode(site, OWNER, Governor.Mode.PAUSED));
        assertTrue(data.update(site, null, DEPOT));
        assertTrue(data.warehouse.mark(site, OWNER, new BlockPos(8, 64, 0)));
        for (int i = 0; i < loaves; i++) {
            assertTrue(data.deposit(site, OWNER, 0));
            assertTrue(data.warehouse.reserve(site, OWNER, BREAD));
        }
        assertTrue(data.governors.setMode(site, OWNER, Governor.Mode.AUTO));
        // Only courier movement is synthetic. Every loaf went through deposit and reserve.
        data.warehouse.get(site).trip = trip;
        reopen("initial");
        balances(loaves, 0, trip);
    }

    private void reopen(String name) throws IOException {
        var file = directory.resolve(name + ".dat");
        NbtIo.writeCompressed(data.save(new CompoundTag(), null), file);
        data = SettlementData.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), null);
        site = data.settlement(HOME);
        assertNotNull(site);
        store = data.warehouse.get(site);
        assertNotNull(store);
        assertFalse(data.isDirty());
    }

    private void balances(int stock, int pantry, Trip trip) {
        assertEquals(stock, store.count(BREAD));
        assertEquals(pantry, data.camps.bread(site));
        assertEquals(trip, store.trip);
        assertEquals(DEPOT, data.depot(site));
        assertEquals(Governor.Mode.AUTO, data.governors.office(site).mode());
        for (var id : RESIDENTS) assertSame(site, data.civilianHome(id));
    }

    // Call the actual two transfer paths without exposing a new production entry point.
    private boolean away(long now) throws ReflectiveOperationException {
        var method = SupplyWarehouse.class.getDeclaredMethod("transfer",
                Settlement.class, Store.class, Good.class, long.class, boolean.class);
        assertTrue(method.trySetAccessible());
        return (boolean) method.invoke(data.warehouse, site, store, BREAD, now, false);
    }

    private boolean drop(long now) throws ReflectiveOperationException {
        var method = SupplyWarehouse.class.getDeclaredMethod("transfer",
                Settlement.class, Store.class, Good.class, long.class);
        assertTrue(method.trySetAccessible());
        return (boolean) method.invoke(data.warehouse, site, store, BREAD, now);
    }

    @Test
    void carryingCourierKeepsOneLoafThroughMealsAndOneDrop() throws Exception {
        var trip = new Trip(COURIER, BREAD, null, true);
        start(3, trip);
        int stock = 3;
        for (var id : RESIDENTS) {
            assertTrue(away(STEP));
            assertTrue(data.isDirty());
            balances(--stock, 1, trip);
            assertTrue(data.simulate(id, STEP, false, false));
            assertFalse(data.simulate(id, STEP, false, false));
            balances(stock, 0, trip);
            assertEquals(new Ration(1, STEP, true), data.ration(id));
        }
        reopen("allocated");
        balances(1, 0, trip);
        for (var id : RESIDENTS) {
            assertEquals(new Ration(1, STEP, true), data.ration(id));
            assertTrue(data.simulate(id, 2L * STEP, false, false));
            assertEquals(new Ration(0, 2L * STEP, true), data.ration(id));
            assertTrue(data.canWorkAway(id));
        }
        // Let both residents get hungry again with only the promised loaf left.
        for (int i = 3; i <= 5; i++) {
            for (var id : RESIDENTS) assertTrue(data.simulate(id, (long) i * STEP, false, false));
        }
        reopen("hungry");
        for (var id : RESIDENTS) {
            assertFalse(data.canWorkAway(id));
            assertFalse(away(6L * STEP));
            assertFalse(data.isDirty());
            balances(1, 0, trip);
        }
        assertTrue(drop(6L * STEP));
        assertTrue(data.isDirty());
        reopen("delivered");
        balances(0, 1, null);
        assertFalse(drop(6L * STEP));
        assertFalse(away(6L * STEP));
        assertFalse(data.isDirty());
        assertTrue(data.simulate(COURIER, 6L * STEP, false, false));
        assertEquals(new Ration(1, 6L * STEP, true), data.ration(COURIER));
        assertTrue(data.simulate(COURIER, 7L * STEP, false, false));
        reopen("consumed");
        balances(0, 0, null);
        for (var id : RESIDENTS) assertEquals(0, data.ration(id).bread());
        assertTrue(data.canWorkAway(COURIER));
        assertFalse(data.simulate(COURIER, 7L * STEP, false, false));
        assertFalse(data.isDirty());
    }

    @Test
    void collectingCourierAlreadyOwnsTheLastLoaf() throws Exception {
        var trip = new Trip(COURIER, BREAD, null, false);
        start(2, trip);
        assertTrue(away(STEP));
        assertTrue(data.simulate(OFFICER, STEP, false, false));
        reopen("collecting");
        balances(1, 0, trip);
        assertEquals(new Ration(1, STEP, true), data.ration(OFFICER));
        assertFalse(away(STEP));
        assertFalse(data.isDirty());
        balances(1, 0, trip);
    }

    @Test
    void noCourierLeavesTheLastLoafAvailable() throws Exception {
        start(1, null);
        assertTrue(away(STEP));
        reopen("unreserved");
        balances(0, 1, null);
        assertFalse(away(STEP));
        assertFalse(data.isDirty());
    }

    @Test
    void refusedDepositPreservesBothStockAndTrip() throws Exception {
        var trip = new Trip(COURIER, BREAD, null, true);
        start(2, trip);
        for (int i = 0; i < 64; i++) assertTrue(data.deposit(site, OWNER, 1));
        reopen("full");
        assertFalse(away(STEP));
        assertFalse(drop(STEP));
        assertFalse(data.isDirty());
        balances(2, 64, trip);
    }
}
