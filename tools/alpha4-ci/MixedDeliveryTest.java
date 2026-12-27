package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MixedDeliveryTest {
    // Build four independent snapshots without exporting a world or player file.
    static final UUID FOUNDER = new UUID(475, 2);
    private static final List<CompoundTag> CUTS = checkpoints();
    static final UUID HOME = SettlementData.load(cut(0), null).memberHome(FOUNDER).id();

    private static List<CompoundTag> checkpoints() {
        var d = new SettlementData();
        assertTrue(d.foundIndependent(FOUNDER, 2056, 2056, 0));
        var site = d.memberHome(FOUNDER);
        d.camps.put(site, new CampStock(8, 3, 0, 0, false, 0, 24000, 0));
        var wall = new Construction.Order(new UUID(475, 3), Construction.Plan.BARRICADE_V1, 2064, 70, 2056);
        assertTrue(d.expand(site, wall, 70, 0));
        site = d.memberHome(FOUNDER);
        for (int i = 0; i < 3; i++) {
            var stock = d.depot(site);
            assertTrue(d.update(site, stock, stock.prepare(site)));
        }
        var cuts = new ArrayList<CompoundTag>();
        cuts.add(snapshot(d));
        for (int i = 0; i < 3; i++) {
            site = d.memberHome(FOUNDER);
            assertTrue(d.deliver(site, d.depot(site), () -> true));
            cuts.add(snapshot(d));
        }
        return cuts;
    }

    static CompoundTag cut(int n) { return CUTS.get(n).copy(); }

    static CompoundTag snapshot(SettlementData data) { return data.save(new CompoundTag(),null); }

    static SettlementData open(CompoundTag tag,Path dir) throws Exception {
        var file=dir.resolve("reload.dat");
        NbtIo.writeCompressed(tag,file);
        var d=SettlementData.load(NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()),null);
        assertEquals(tag,snapshot(d));
        d.openReceipts(dir.resolve("receipts"));
        assertEquals(1,d.survivors().size());
        assertEquals(1,d.settlements().size());
        assertEquals(FOUNDER,d.memberHome(FOUNDER).owner());
        assertEquals(HOME,d.memberHome(FOUNDER).id());
        return d;
    }

    // These synthetic snapshots have no receipts. Generate matching evidence via actual billing with simulated placement.
    static SettlementData journal(Path dir,int n) throws Exception {
        var d=open(cut(0),dir);
        for(int i=0;i<n;i++){
            var site=d.memberHome(FOUNDER);
            assertEquals(i,Construction.completed(site));
            assertEquals(3-i,d.depot(site).stone());
            assertTrue(d.deliver(site,d.depot(site),()->true));
        }
        return d;
    }

    @Test void replayAllConfirmedAgainstBothStoppedTerrains(@TempDir Path dir) throws Exception {
        journal(dir,3);
        int ahead=0,behind=0,aligned=0;
        for(int n=1;n<=2;n++){
            var terrain=dir.resolve("terrain"+n+".txt");
            Files.write(terrain, Collections.nCopies(3,n==1?"minecraft:air":"minecraft:cobblestone"));
            var cells=Files.readAllLines(terrain);
            assertEquals(Collections.nCopies(3,n==1?"minecraft:air":"minecraft:cobblestone"),cells);
            int placed=Collections.frequency(cells,"minecraft:cobblestone");
            for(int i=0;i<=3;i++){
                if(placed>i)ahead++;else if(placed<i)behind++;else aligned++;
                var original=cut(i);
                var recovered=open(original,dir);
                var site=recovered.memberHome(FOUNDER);
                assertFalse(recovered.disputed(site));
                assertTrue(site.queue().isEmpty());
                assertNull(recovered.depot(site));
                assertEquals(1,recovered.camps.get(site).built());
                assertFalse(recovered.deliver(site,null,()->fail("replaced removed block")));
                var expected=snapshot(recovered);
                assertEquals(expected,snapshot(open(original,dir)));
                assertEquals(expected,snapshot(open(expected,dir)));
                assertEquals(cells,Files.readAllLines(terrain));
            }
        }
        assertEquals(3,ahead);assertEquals(3,behind);assertEquals(2,aligned);
    }

    @Test void noProofNoGuess(@TempDir Path dir) throws Exception {
        for(int i=0;i<4;i++){
            var original=cut(i);
            assertEquals(original,snapshot(open(original,dir)));
        }
    }

    @Test void uncertainSecondCellReleasesOnlyThirdOnce(@TempDir Path dir) throws Exception {
        var live=journal(dir,1);
        var home=live.memberHome(FOUNDER);
        assertThrows(IllegalStateException.class,()->live.deliver(home,live.depot(home),
            ()->{throw new IllegalStateException("pending");}));
        for(int cutIndex=0;cutIndex<2;cutIndex++){
            var d=open(cut(cutIndex),dir);
            var site=d.memberHome(FOUNDER);
            assertTrue(d.disputed(site));
            assertEquals(1,Construction.completed(site));
            assertEquals(2,d.depot(site).stone());
            int before=d.camps.get(site).stone();
            long now=d.ration(FOUNDER).lastTick()+Ration.INTERVAL;
            assertTrue(d.simulate(FOUNDER,now,true,true,false,true,0));
            site=d.memberHome(FOUNDER);
            assertFalse(d.disputed(site));
            assertEquals(before+1,d.camps.get(site).stone());
            assertEquals(0,d.camps.get(site).built());
            assertNull(d.depot(site));
            var settled=snapshot(d);
            var restored=open(settled,dir);
            assertFalse(restored.simulate(FOUNDER,now,true,true,false,true,0));
            assertEquals(settled,snapshot(restored));
        }
    }
}
