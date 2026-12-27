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

class DeliveryReceiptTest {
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

    private CompoundTag snap() { return data.save(new CompoundTag(),null); }

    private void open(Path dir, CompoundTag tag) throws IOException {
        var file=dir.resolve("checkpoint.dat");
        NbtIo.writeCompressed(tag,file);
        data=SettlementData.load(NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()),null);
        data.openReceipts(dir.resolve("journal"));
        gov=data.governors;
        site=data.settlement(id(1));
        assertNotNull(site);
        assertEquals(3,data.survivors().size());
        assertEquals(id(2),site.owner());
        assertEquals(id(3),gov.office(site).citizen());
    }

    private void placeOne() {
        var trip=data.depot(site);
        assertTrue(data.deliver(site,trip,()->true));
        site=data.settlement(id(1));
    }

    private Path file(Path dir,int cell,String suffix) {
        return dir.resolve("journal").resolve(id(1).toString()).resolve(id(7).toString()).resolve(cell+suffix);
    }

    @Test void everyPaidCutSurvivesOldLedgerTwice(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        data.openReceipts(dir.resolve("journal"));
        var cuts=new java.util.ArrayList<CompoundTag>();
        cuts.add(snap());
        for(int paid=1;paid<=6;paid++){
            placeOne();
            var target=snap();
            for(var prior:cuts){
                open(dir,prior);
                assertFalse(data.disputed(site));
                assertEquals(target,snap());
                open(dir,target);
                assertEquals(target,snap());
                assertEquals(6-paid,data.depot(site)==null?0:data.depot(site).stone());
            }
            cuts.add(target);
        }
        assertTrue(site.queue().isEmpty());
        assertNull(data.depot(site));
    }

    @Test void removedBlockIsNeverReplacedDuringReplay(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        data.openReceipts(dir.resolve("journal"));
        placeOne();
        placeOne();
        var prior=snap();
        var oldSite=site;
        var oldTrip=data.depot(site);
        var block=new java.util.concurrent.atomic.AtomicBoolean();
        assertTrue(data.deliver(site,oldTrip,()->block.compareAndSet(false,true)));
        block.set(false); // player removed the last cell
        open(dir,prior);
        assertFalse(block.get());
        assertFalse(data.deliver(oldSite,oldTrip,()->fail("replayed old block")));
        assertEquals(id(14),site.queue().getFirst().id());
        assertEquals(3,data.depot(site).stone());
        assertEquals(3,data.depot(site).prepared());
        assertTrue(data.cancel(site,0));
        site=data.settlement(id(1));
        var depot=data.depot(site);
        assertEquals(3,depot.stone());
        assertTrue(data.update(site,depot,depot.withdraw(Material.COBBLESTONE)));
        open(dir,snap());
        assertNull(data.depot(site));
        assertTrue(site.queue().isEmpty());
    }

    @Test void ambiguousIntentLocksOnlyAffectedSite(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        data.openReceipts(dir.resolve("journal"));
        var prior=snap();
        assertThrows(IllegalStateException.class,()->data.deliver(site,data.depot(site),
            ()->{throw new IllegalStateException("interrupted callback");}));
        assertTrue(java.nio.file.Files.exists(file(dir,0,".pending")));
        open(dir,prior);
        assertTrue(data.disputed(site));
        assertFalse(data.cancel(site,0));
        var depot=data.depot(site);
        assertFalse(data.update(site,depot,depot.assign(Optional.empty())));
        assertFalse(data.deliver(site,depot,()->fail("uncertain debit")));
        assertEquals(prior,snap());
        assertTrue(data.found(id(21),Owner.PLAYER,id(22),120,120,Optional.empty()));
        assertFalse(data.disputed(data.settlement(id(21))));
    }

    @Test void rejectedPlacementHasNoDebit(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        data.openReceipts(dir.resolve("journal"));
        var prior=snap();
        assertFalse(data.deliver(site,data.depot(site),()->false));
        open(dir,prior);
        assertFalse(data.disputed(site));
        assertEquals(prior,snap());
        placeOne();
        assertEquals(5,data.depot(site).stone());
    }

    @Test void wrongReceiptCannotAdvanceOrReleaseStock(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        data.openReceipts(dir.resolve("journal"));
        var prior=snap();
        placeOne();
        java.nio.file.Files.writeString(file(dir,0,".paid"),"unrelated");
        open(dir,prior);
        assertTrue(data.disputed(site));
        assertFalse(data.cancel(site,0));
        assertEquals(prior,snap());
    }

    @Test void pauseAndMembershipRemainAuthoritative(@TempDir Path dir) throws IOException {
        away(6,6,dir);
        data.openReceipts(dir.resolve("journal"));
        assertTrue(gov.setMode(site,id(2),Mode.PAUSED));
        var paused=snap();
        assertTrue(gov.setMode(site,id(2),Mode.AUTO));
        placeOne();
        placeOne();
        placeOne();
        open(dir,paused);
        assertEquals(Mode.PAUSED,gov.office(site).mode());
        assertEquals(3,data.depot(site).prepared());
        assertFalse(data.deliver(site,data.depot(site),()->fail("ignored pause")));
        assertFalse(gov.dispatch(site,HERE));
        assertEquals(3,data.depot(site).stone());
        assertEquals(id(14),site.queue().getFirst().id());
    }
}
