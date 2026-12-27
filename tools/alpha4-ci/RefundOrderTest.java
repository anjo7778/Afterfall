package dev.afterfall;

import static dev.afterfall.MixedDeliveryTest.*;
import static dev.afterfall.OwnerRecoveryTest.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.nbt.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Native claim methods, independent synthetic inventory file. No player entity or client. */
class RefundOrderTest {
    private static CompoundTag round(Path path, CompoundTag tag) throws Exception {
        NbtIo.writeCompressed(tag,path);
        var result=NbtIo.readCompressed(path,NbtAccounter.unlimitedHeap());
        assertEquals(tag,result);
        return result;
    }

    private static CompoundTag funded(Path dir) throws Exception {
        var data=open(cut(3),dir);
        var site=data.memberHome(FOUNDER);
        var order=new Construction.Order(NEW_JOB,Construction.Plan.BARRICADE_V1,2056,70,2048);
        var stock=new Depot(2056,70,2056,3,0,0,Optional.of(FOUNDER),false,0,Optional.of(OWNER));
        assertTrue(data.fundWall(site,order,stock));
        return snapshot(data);
    }

    // Pass the actual surviving inventory snapshot to the same redemption gate as the command.
    // The settlement alone cannot distinguish the two opposite split saves.
    private static void claim(SettlementData data,boolean retired,CompoundTag inventory) {
        var site=data.memberHome(FOUNDER);
        assertEquals(0,inventory.getInt("Hand"));
        int released=release(data,retired);
        int received=data.refunds.redeem(site,inventory.getUUID("Player"),inventory,c->true,count->{
            inventory.putInt("Hand",count);
            return true;
        });
        if(released>0) assertEquals(released,received);
        assertEquals(inventory.getInt("Hand"),received);
    }

    private static int release(SettlementData data,boolean retired) {
        var home=data.memberHome(FOUNDER);
        if(retired){
            var due=data.pendingReturn(home,OWNER);
            if(due==null) return 0;
            var unchanged=snapshot(data);
            assertFalse(data.reclaimReturn(home,OTHER,due));
            assertEquals(unchanged,snapshot(data));
            assertTrue(data.reclaimReturn(home,OWNER,due));
            assertFalse(data.reclaimReturn(home,OWNER,due));
            return due.stone();
        }
        var due=data.depot(home);
        if(due==null) return 0;
        var unchanged=snapshot(data);
        assertFalse(data.reclaim(home,OTHER,due));
        assertEquals(unchanged,snapshot(data));
        assertTrue(data.reclaim(home,OWNER,due));
        assertFalse(data.reclaim(home,OWNER,due));
        return due.stone();
    }

    private static void exercise(Path dir,boolean retired,boolean ledgerSaved,boolean inventorySaved) throws Exception {
        var before=retired?available(dir):funded(dir);
        var source=open(before,dir);
        int campStone=source.camps.get(source.memberHome(FOUNDER)).stone();
        int expected=retired?2:3;
        var empty=new CompoundTag();
        empty.putUUID("Player",OWNER);
        empty.putInt("CobbleInPack",11);
        empty.putInt("Hand",0);
        var paid=empty.copy();
        claim(source,retired,paid);
        assertEquals(expected,paid.getInt("Hand"));
        var after=snapshot(source);
        assertNotEquals(before,after);
        var ledger=round(dir.resolve("ledger-cut.dat"),ledgerSaved?after:before);
        var inventory=round(dir.resolve("player-cut.dat"),inventorySaved?paid:empty);
        for(int restart=1;restart<=2;restart++){
            var current=open(ledger,dir);
            assertEquals(OWNER,inventory.getUUID("Player"));
            // Moving stone to another slot empties the hand, so an occupied hand cannot hide a replay.
            inventory.putInt("CobbleInPack",inventory.getInt("CobbleInPack")+inventory.getInt("Hand"));
            inventory.putInt("Hand",0);
            claim(current,retired,inventory);
            assertEquals(campStone,current.camps.get(current.memberHome(FOUNDER)).stone());
            ledger=round(dir.resolve("ledger-"+restart+".dat"),snapshot(current));
            inventory=round(dir.resolve("player-"+restart+".dat"),inventory);
        }
        int received=inventory.getInt("CobbleInPack")+inventory.getInt("Hand")-11;
        assertEquals(expected,received,"Net owner stone after two rejoins, settlement saved="+ledgerSaved+
                " inventory saved="+inventorySaved+" retired="+retired);
    }

    @Test void retiredBeforeBoth(@TempDir Path d)throws Exception{exercise(d,true,false,false);}
    @Test void retiredAfterBoth(@TempDir Path d)throws Exception{exercise(d,true,true,true);}
    @Test void retiredClaimFirst(@TempDir Path d)throws Exception{exercise(d,true,true,false);}
    @Test void retiredInventoryFirst(@TempDir Path d)throws Exception{exercise(d,true,false,true);}
    @Test void activeBeforeBoth(@TempDir Path d)throws Exception{exercise(d,false,false,false);}
    @Test void activeAfterBoth(@TempDir Path d)throws Exception{exercise(d,false,true,true);}
    @Test void activeClaimFirst(@TempDir Path d)throws Exception{exercise(d,false,true,false);}
    @Test void activeInventoryFirst(@TempDir Path d)throws Exception{exercise(d,false,false,true);}
}
