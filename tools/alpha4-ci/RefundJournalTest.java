package dev.afterfall;

import static dev.afterfall.MixedDeliveryTest.*;
import static dev.afterfall.OwnerRecoveryTest.*;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RefundJournalTest {
    @Test void failedHandoffAndWrongOwnerLeaveCreditAvailable(@TempDir Path dir) throws Exception {
        var d = open(available(dir),dir);
        var home = d.memberHome(FOUNDER);
        assertTrue(d.reclaimReturn(home,OWNER,d.pendingReturn(home,OWNER)));
        var player = new CompoundTag();
        assertEquals(0,d.refunds.redeem(home,OTHER,player,c->true,n->fail()));
        assertEquals(0,d.refunds.redeem(home,OWNER,player,c->false,n->fail()));
        assertEquals(-1,d.refunds.redeem(home,OWNER,player,c->true,n->false));
        assertTrue(player.isEmpty());
        var restored = open(snapshot(d),dir);
        var site = restored.memberHome(FOUNDER);
        assertEquals(2,restored.refunds.redeem(site,OWNER,player,c->true,n->n==2));
        assertEquals(0,restored.refunds.redeem(site,OWNER,player.copy(),c->true,n->fail()));
    }

    @Test void unavailableJournalDoesNotCancelWork(@TempDir Path dir) throws Exception {
        var d = open(cut(3),dir);
        var order = new Construction.Order(NEW_JOB,Construction.Plan.BARRICADE_V1,2056,70,2048);
        var stock = new Depot(2056,70,2056,3,0,0,Optional.of(FOUNDER),false,0,Optional.of(OWNER));
        assertTrue(d.fundWall(d.memberHome(FOUNDER),order,stock));
        var site = d.memberHome(FOUNDER);
        var before = snapshot(d);
        Files.createDirectories(dir.resolve("receipts"));
        Files.writeString(dir.resolve("receipts/refunds"),"unavailable");
        assertFalse(d.reclaim(site,OWNER,stock));
        assertEquals(before,snapshot(d));
        assertTrue(d.disputed(site));
    }

    @Test void olderActiveCutOfRetiredJobCannotReturnTwice(@TempDir Path dir) throws Exception {
        var d = open(cut(3),dir);
        var order = new Construction.Order(NEW_JOB,Construction.Plan.BARRICADE_V1,2056,70,2048);
        var stock = new Depot(2056,70,2056,3,0,0,Optional.of(FOUNDER),false,0,Optional.of(OWNER));
        assertTrue(d.fundWall(d.memberHome(FOUNDER),order,stock));
        var old = snapshot(d);
        var recovered = open(available(dir),dir);
        var home = recovered.memberHome(FOUNDER);
        assertTrue(recovered.reclaimReturn(home,OWNER,recovered.pendingReturn(home,OWNER)));
        var player = new CompoundTag();
        assertEquals(2,recovered.refunds.redeem(home,OWNER,player,c->true,n->true));
        var replay = open(old,dir);
        var site = replay.memberHome(FOUNDER);
        assertFalse(replay.disputed(site));
        assertNull(replay.pendingReturn(site,OWNER));
        assertNull(replay.depot(site));
        assertEquals(0,replay.refunds.redeem(site,OWNER,player,c->true,n->fail()));
    }

    @Test void staleReturnCannotCancelReplacementOrder(@TempDir Path dir) throws Exception {
        var d = open(available(dir),dir);
        var site = d.memberHome(FOUNDER);
        assertTrue(d.reclaimReturn(site,OWNER,d.pendingReturn(site,OWNER)));
        var next = new Construction.Order(new java.util.UUID(591,4),Construction.Plan.BARRICADE_V1,2048,70,2056);
        var stock = new Depot(2056,70,2056,3,0,0,Optional.of(FOUNDER),false,0,Optional.of(OWNER));
        assertTrue(d.fundWall(site,next,stock));
        var before = snapshot(d);
        var later = open(before,dir);
        assertEquals(before,snapshot(later));
        assertEquals(2,later.refunds.redeem(later.memberHome(FOUNDER),OWNER,new CompoundTag(),c->true,n->true));
        assertEquals(before,snapshot(later));
    }
}
