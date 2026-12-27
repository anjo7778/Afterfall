package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;
import static dev.afterfall.MixedDeliveryTest.*;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OwnerRecoveryTest {
    static final UUID OWNER=new UUID(591,1), OTHER=new UUID(591,2);
    static final UUID NEW_JOB=new UUID(591,3);

    static CompoundTag available(Path dir) throws Exception {
        var d=open(cut(3),dir);
        var site=d.memberHome(FOUNDER);
        var order=new Construction.Order(NEW_JOB,Construction.Plan.BARRICADE_V1,2056,70,2048);
        var stock=new Depot(2056,70,2056,3,0,0,Optional.of(FOUNDER),false,0,Optional.of(OWNER));
        assertTrue(d.fundWall(site,order,stock));
        var active=d.memberHome(FOUNDER);
        assertTrue(d.update(active,stock,stock.pickup(Construction.Material.COBBLESTONE)));
        assertThrows(IllegalStateException.class,()->d.deliver(active,d.depot(active),
            ()->{throw new IllegalStateException("uncertain");}));
        var disputed=snapshot(d);
        var reopened=open(disputed,dir);
        var home=reopened.memberHome(FOUNDER);
        assertTrue(reopened.disputed(home));
        assertFalse(reopened.reclaim(home,OWNER,reopened.depot(home)));
        int stone=reopened.camps.get(home).stone();
        assertTrue(reopened.simulate(FOUNDER,reopened.ration(FOUNDER).lastTick()+Ration.INTERVAL,true,true,false,true,0));
        var idle=reopened.memberHome(FOUNDER);
        assertNull(reopened.depot(idle));
        assertEquals(stone,reopened.camps.get(idle).stone());
        assertEquals(2,reopened.pendingReturn(idle,OWNER).stone());
        return snapshot(reopened);
    }

    @Test void onlyOriginalOwnerOnceAcrossNormalRejoin(@TempDir Path dir) throws Exception {
        var pre=available(dir);
        var first=open(pre,dir);
        var stale=first.pendingReturn(first.memberHome(FOUNDER),OWNER);
        var current=open(pre,dir);
        var home=current.memberHome(FOUNDER);
        var due=current.pendingReturn(home,OWNER);
        assertNull(current.pendingReturn(home,OTHER));
        assertFalse(current.reclaimReturn(home,OTHER,due));
        assertFalse(current.reclaimReturn(home,OWNER,stale));
        assertEquals(pre,snapshot(current));
        assertTrue(current.reclaimReturn(home,OWNER,due));
        assertFalse(current.reclaimReturn(home,OWNER,due));
        var clean=open(snapshot(current),dir);
        assertNull(clean.pendingReturn(clean.memberHome(FOUNDER),OWNER));
    }

    // Separate negative regression. Model successful handoff and an older settlement save.
    @Test void staleLedgerMustNotPayOwnerTwice(@TempDir Path dir) throws Exception {
        var pre=available(dir);
        var first=open(pre,dir);
        var site=first.memberHome(FOUNDER);
        var due=first.pendingReturn(site,OWNER);
        assertTrue(first.reclaimReturn(site,OWNER,due));
        int savedInventory=due.stone();
        var old=open(pre,dir);
        var reloaded=old.memberHome(FOUNDER);
        var duplicate=old.pendingReturn(reloaded,OWNER);
        if(duplicate!=null && old.reclaimReturn(reloaded,OWNER,duplicate)) savedInventory+=duplicate.stone();
        assertEquals(2,savedInventory,"stale ledger issued the sponsor return again");
    }
}
