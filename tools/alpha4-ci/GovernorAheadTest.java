package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import dev.afterfall.Construction.Material;
import dev.afterfall.Construction.Plan;
import dev.afterfall.Governor.Mode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GovernorAheadTest {
    private static final Predicate<UUID> HERE = who -> true;
    private SettlementData data;
    private Settlement site;
    private Governor gov;

    @BeforeEach
    void start() {
        data = new SettlementData();
        gov = data.governors;
        assertTrue(data.found(id(1), Owner.PLAYER, id(2), 0, 0, Optional.empty()));
        site = data.settlement(id(1));
        for (int i = 3; i <= 5; i++) {
            assertTrue(data.register(id(i), i == 5 ? Role.MILITARY : Role.CIVILIAN,
                    new Skills(i, 1, 1), new Needs(0, 0, 0), Personality.BOLD));
            assertTrue(data.recruit(id(i), site.id()));
            data.enroll(id(i), 0);
        }
    }

    private void add(int key, Plan plan) {
        assertTrue(data.enqueue(site, new Construction.Order(id(key), plan, key, 64, 0)));
        site = data.settlement(id(1));
    }

    private void supply(Material type, int count) {
        var depot = data.depot(site);
        var empty = new Depot(0, 64, 0, 0, 0, 0, Optional.empty(), false);
        assertTrue(data.update(site, depot, (depot == null ? empty : depot).supply(site, type, count)));
    }

    private void automatic() {
        assertTrue(gov.appoint(site, id(2), id(3), 0));
        assertTrue(gov.setMode(site, id(2), Mode.AUTO));
    }

    private void reload(Path file) throws IOException {
        var tag = data.save(new CompoundTag(), null);
        NbtIo.writeCompressed(tag, file);
        data = SettlementData.load(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), null);
        assertEquals(tag, data.save(new CompoundTag(), null));
        gov = data.governors;
        site = data.settlement(id(1));
    }

    private void away(int stock, int ticks, Path dir) throws IOException {
        add(7, Plan.BARRICADE_V1);
        add(14, Plan.BARRICADE_V1);
        supply(Material.COBBLESTONE, stock);
        automatic();
        assertTrue(gov.dispatch(site,HERE));
        for (int i=3;i<=4;i++) {
            assertTrue(data.supply(id(2),id(i),0));
            data.presence(id(i),true);
        }
        for (int t=1;t<=ticks;t++) {
            for (int i=3;i<=4;i++) {
                assertTrue(data.simulate(id(i),t*200L,false,false,true));
                assertFalse(data.simulate(id(i),t*200L,false,false,true));
            }
            reload(dir.resolve("away.dat"));
            assertEquals(0,Construction.completed(site));
            assertEquals(2,site.queue().size());
            assertEquals(stock,data.depot(site).stone());
            assertEquals(Math.min(t,3),data.depot(site).prepared());
        }
    }

    private void commit(Path dir) throws IOException {
        var trip=data.depot(site);
        assertFalse(data.deliver(site,trip,()->false));
        assertSame(trip,data.depot(site));
        assertTrue(data.deliver(site,trip,()->true));
        site=data.settlement(id(1));
        assertFalse(data.deliver(site,trip,()->fail("duplicate")));
        reload(dir.resolve("placed.dat"));
    }

    @Test void twoBillsExactlyOnce(@TempDir Path dir) throws IOException {
        away(6,7,dir);
        for(int i=1;i<=6;i++){
            commit(dir);
            if(i==3){
                assertEquals(id(14),gov.office(site).order());
                assertEquals(3,data.depot(site).prepared());
                assertFalse(gov.dispatch(site,HERE));
            }
            assertEquals(6-i,data.depot(site)==null ? 0 : data.depot(site).stone());
        }
        assertNull(data.depot(site));
        assertTrue(site.queue().isEmpty());
        assertEquals(3,data.survivors().size());
    }

    @Test void pauseFreezesPartialCredit(@TempDir Path dir) throws IOException {
        away(6,4,dir);
        assertTrue(gov.setMode(site,id(2),Mode.PAUSED));
        assertTrue(data.simulate(id(4),1000,false,false,true));
        reload(dir.resolve("pause.dat"));
        assertFalse(data.deliver(site,data.depot(site),()->fail("paused")));
        assertTrue(gov.setMode(site,id(2),Mode.AUTO));
        for(int i=0;i<3;i++) commit(dir);
        assertEquals(1,data.depot(site).prepared());
        assertEquals(3,data.depot(site).stone());
    }

    @Test void sameStoneCannotFundBoth(@TempDir Path dir) throws IOException {
        away(5,6,dir);
        for(int i=0;i<3;i++) commit(dir);
        assertFalse(data.assigned(site));
        assertFalse(gov.dispatch(site,HERE));
        assertEquals(2,data.depot(site).stone());
        assertEquals(0,data.depot(site).prepared());
    }

    @Test void cancellationRevokesCredit(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        assertTrue(data.cancel(site,0));
        reload(dir.resolve("cancel.dat"));
        assertEquals(Mode.PAUSED,gov.office(site).mode());
        assertFalse(gov.dispatch(site,HERE));
        assertEquals(6,data.depot(site).stone());
        assertTrue(gov.setMode(site,id(2),Mode.AUTO));
        assertTrue(gov.dispatch(site,HERE));
        assertEquals(0,data.depot(site).prepared());
    }
}
