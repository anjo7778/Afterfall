package dev.afterfall;

import static dev.afterfall.SettlementRosterTest.id;
import static dev.afterfall.Construction.Plan.BARRICADE_V1;
import static dev.afterfall.Construction.Material.COBBLESTONE;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtAccounter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CampSalvageTest {
    private SettlementData data = new SettlementData();
    private SettlementRoster.Settlement home() { return data.memberHome(id(901)); }
    private CampStock stock() { return data.camps.get(home()); }
    private Construction.Order wall(int key,int x) {
        return new Construction.Order(id(key),BARRICADE_V1,x,64,0);
    }
    private void reopen(Path dir) throws IOException {
        var file=dir.resolve("ledger.dat");
        var before=data.save(new CompoundTag(),null);
        NbtIo.writeCompressed(before,file);
        data=SettlementData.load(NbtIo.readCompressed(file,NbtAccounter.unlimitedHeap()),null);
        data.openReceipts(dir.resolve("receipts"));
        assertEquals(before,data.save(new CompoundTag(),null));
        assertEquals(id(901),home().owner());
    }

    private void interrupt(Path dir,int done,int initialStone) throws IOException {
        assertTrue(data.foundIndependent(id(901),0,0,0));
        data.camps.put(home(),new CampStock(8,initialStone,0,0,false,0,24000,0));
        data.openReceipts(dir.resolve("receipts"));
        assertTrue(data.expand(home(),wall(902,8),64,0));
        for(int n=0;n<=done;n++){
            var d=data.depot(home());
            assertTrue(data.update(home(),d,d.pickup(COBBLESTONE)));
            if(n<done) assertTrue(data.deliver(home(),data.depot(home()),()->true));
        }
        assertThrows(IllegalStateException.class,()->data.deliver(home(),data.depot(home()),
                ()->{throw new IllegalStateException("interrupted");}));
        reopen(dir);
        assertTrue(data.disputed(home()));
    }

    @Test void salvageOnlyUnusedThenScavengeAndBuildElsewhere(@TempDir Path dir) throws IOException {
        interrupt(dir,1,3);
        assertTrue(data.simulate(id(901),200,true,true,false,true,0));
        assertFalse(data.disputed(home()));
        assertEquals(1,stock().stone());
        assertEquals(0,stock().built());
        assertFalse(stock().building());
        assertNull(data.depot(home()));
        assertTrue(home().queue().isEmpty());
        reopen(dir);
        assertFalse(data.simulate(id(901),200,true,true,false,true,0));
        assertEquals(1,stock().stone());
        for(int now=400;now<=600;now+=200)
            assertTrue(data.simulate(id(901),now,true,true,false,true,CampStock.Good.STONE.bit));
        assertEquals(3,stock().stone());
        assertFalse(data.expand(home(),wall(904,8),64,600));
        assertTrue(data.expand(home(),wall(905,-8),64,600));
        assertEquals(0,stock().stone());
        assertEquals(3,data.depot(home()).stone());
        reopen(dir);
        assertEquals(1,data.survivors().size());
    }

    @Test void unsafeCampTradesForReplacement(@TempDir Path dir) throws IOException {
        interrupt(dir,0,3);
        assertTrue(data.foundIndependent(id(911),64,0,0));
        var partner=data.memberHome(id(911));
        data.camps.put(partner,new CampStock(3,6,0,0,false,0,24000,0));
        assertTrue(data.simulate(id(901),200,true,false,false,true,CampStock.UNSAFE));
        assertEquals(1,stock().trades());
        assertEquals(3,stock().stone());
        assertEquals(5,data.camps.get(partner).stone());
        assertFalse(data.expand(home(),wall(920,-8),64,200));
        reopen(dir);
        assertFalse(data.disputed(home()));
        assertEquals(2,data.survivors().size());
        assertEquals(3,stock().stone());
    }

    @Test void finalUncertainCellNeverCreatesCompletedBuilding(@TempDir Path dir) throws IOException {
        interrupt(dir,2,3);
        data.presence(id(901),true);
        assertTrue(data.simulate(id(901),200,false,false,true,true,null));
        assertFalse(data.disputed(home()));
        assertEquals(0,stock().stone());
        assertEquals(0,stock().built());
        assertFalse(stock().building());
        reopen(dir);
        assertEquals(0,stock().stone());
    }

    @Test void overflowSurvivesReloadAndCollectsOnlyOnce(@TempDir Path dir) throws IOException {
        interrupt(dir,0,3);
        data.camps.put(home(),new CampStock(8,32,0,0,true,0,24000,0));
        assertTrue(data.simulate(id(901),200,true,true,false,true,0));
        assertEquals(32,stock().stone());
        reopen(dir);
        assertTrue(data.expand(home(),wall(912,-8),64,200));
        assertEquals(29,stock().stone());
        assertTrue(data.simulate(id(901),400,true,true,false,true,0));
        assertEquals(31,stock().stone());
        reopen(dir);
        assertTrue(data.simulate(id(901),600,true,true,false,true,0));
        assertEquals(31,stock().stone());
    }
    @Test void sponsorCreditCannotBlockIndependentGrowth(@TempDir Path dir) throws IOException {
        assertTrue(data.sponsor(id(901),0,0,0));
        data.camps.put(home(),new CampStock(8,3,0,0,false,0,24000,0));
        data.openReceipts(dir.resolve("receipts"));
        var original=new Depot(1,64,0,3,0,0,java.util.Optional.of(id(901)),false,0,java.util.Optional.of(id(955)));
        assertTrue(data.fundWall(home(),wall(902,8),original));
        assertTrue(data.update(home(),original,original.pickup(COBBLESTONE)));
        assertThrows(IllegalStateException.class,()->data.deliver(home(),data.depot(home()),
                ()->{throw new IllegalStateException("interrupted");}));
        reopen(dir);
        assertTrue(data.simulate(id(901),200,true,true,false,true,0));
        assertFalse(data.disputed(home()));
        assertEquals(3,stock().stone());
        assertTrue(data.expand(home(),wall(956,-8),64,200));
        reopen(dir);
        var held=data.pendingReturn(home(),id(955));
        assertNotNull(held);
        assertEquals(2,held.stone());
        assertNull(data.pendingReturn(home(),id(999)));
        assertFalse(data.reclaimReturn(home(),id(999),held));
        assertTrue(data.reclaimReturn(home(),id(955),held));
        assertFalse(data.reclaimReturn(home(),id(955),held));
        reopen(dir);
        assertNull(data.pendingReturn(home(),id(955)));
        assertEquals(3,data.depot(home()).stone());
        assertEquals(0,stock().stone());
    }
}
