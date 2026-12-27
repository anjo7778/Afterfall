package dev.afterfall;

import static dev.afterfall.MixedDeliveryTest.*;
import static dev.afterfall.OwnerRecoveryTest.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.nbt.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RefundMigrationTest {
    private static void reject(CompoundTag malformed) {
        var original=malformed.copy();
        var data=SettlementData.load(malformed,null);
        assertEquals(original,malformed);
        assertThrows(IllegalStateException.class,()->snapshot(data),"must not overwrite uncertain balances");
    }

    private static CompoundTag lot(CompoundTag data) {
        var rows=data.getList("RetiredCampLots",Tag.TAG_COMPOUND);
        assertEquals(1,rows.size());
        return rows.getCompound(0);
    }

    private static CompoundTag active(Path dir) throws Exception {
        var d=open(cut(3),dir);
        var order=new Construction.Order(NEW_JOB,Construction.Plan.BARRICADE_V1,2056,70,2048);
        var stock=new Depot(2056,70,2056,3,0,0,Optional.of(FOUNDER),false,0,Optional.of(OWNER));
        assertTrue(d.fundWall(d.memberHome(FOUNDER),order,stock));
        return snapshot(d);
    }

    @Test void oldRecordsDoNotCreateRefunds(@TempDir Path dir) throws Exception {
        for(int i=0;i<=3;i++){
            var raw=cut(i);
            assertFalse(raw.contains("RetiredCampLots"));
            assertFalse(raw.contains("CampSpare"));
            var d=open(raw,dir);
            assertNull(d.pendingReturn(d.memberHome(FOUNDER),OWNER));
            assertEquals(raw,snapshot(d));
        }
        var before=active(dir);
        var d=open(before,dir);
        assertEquals(OWNER,d.depot(d.memberHome(FOUNDER)).sponsor().orElseThrow());
        assertNull(d.pendingReturn(d.memberHome(FOUNDER),OWNER));
        assertEquals(before,snapshot(d));
    }

    @Test void normalClaimDoesNotReturnAfterReload(@TempDir Path dir) throws Exception {
        var raw=available(dir);
        var d=open(raw,dir);
        var h=d.memberHome(FOUNDER);
        var due=d.pendingReturn(h,OWNER);
        assertEquals(NEW_JOB,due.order());
        assertEquals(OWNER,due.donor());
        assertEquals(2,due.stone());
        assertNull(d.depot(h));
        assertTrue(d.reclaimReturn(h,OWNER,due));
        var claimed=snapshot(d);
        assertFalse(lot(claimed).contains("Donor"));
        assertFalse(lot(claimed).contains("Depot"));
        var again=open(claimed,dir);
        assertNull(again.pendingReturn(again.memberHome(FOUNDER),OWNER));
    }

    @Test void malformedPairsAndDuplicateOrder(@TempDir Path dir) throws Exception {
        var raw=available(dir);
        for(String key:new String[]{"Donor","Depot","Through"}){
            var broken=raw.copy();
            lot(broken).remove(key);
            reject(broken);
        }
        var partial=raw.copy();
        partial.remove("CampSpare");
        reject(partial);
        var duplicate=raw.copy();
        duplicate.getList("RetiredCampLots",Tag.TAG_COMPOUND).add(lot(raw).copy());
        reject(duplicate);
    }

    @Test void missingActiveSponsorDepot(@TempDir Path dir) throws Exception {
        var raw=active(dir);
        assertTrue(raw.contains("Depots"));
        raw.remove("Depots");
        reject(raw);
    }

    @Test void noDefaultCompletionCount(@TempDir Path dir) throws Exception {
        var raw=available(dir);
        lot(raw).remove("Completed");
        reject(raw);
    }

    @Test void sponsorCannotAlsoSupplyCampSpare(@TempDir Path dir) throws Exception {
        var raw=available(dir);
        assertEquals(OWNER,lot(raw).getUUID("Donor"));
        var balance=new CompoundTag();
        balance.putUUID("Site",HOME);
        balance.putInt("Stone",2);
        balance.putInt("Boards",0);
        var spares=new ListTag();
        spares.add(balance);
        raw.put("CampSpare",spares);
        reject(raw);
    }
}
