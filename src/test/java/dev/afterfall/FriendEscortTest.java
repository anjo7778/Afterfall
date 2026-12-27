package dev.afterfall;

import static dev.afterfall.FriendEscort.Action.*;
import static dev.afterfall.SettlementRosterTest.id;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class FriendEscortTest {
    @Test
    void unrecruitedFriendFollowsAndInterceptsWithoutCreatingASettlement() {
        var data = new SettlementData();
        assertFalse(FriendEscort.onDuty(data, id(1), id(2)));
        assertEquals(FOLLOW, FriendEscort.decide(25, false, false, 0, 0));
        assertEquals(FREE, FriendEscort.decide(9, false, false, 0, 0));
        assertEquals(INTERCEPT, FriendEscort.decide(9, true, false, 0, 0));
        assertEquals(HIT, FriendEscort.decide(9, true, true, 0, 0));
        assertTrue(data.survivors().isEmpty());
        assertTrue(data.settlements().isEmpty());
    }

    @Test
    void cooldownAndRegroupOutrankStriking() {
        assertEquals(GUARD, FriendEscort.decide(4, true, true, 119, 120));
        assertEquals(HIT, FriendEscort.decide(4, true, true, 120, 120));
        assertEquals(FOLLOW, FriendEscort.decide(81, true, true, 120, 120));
        assertEquals(FREE, FriendEscort.decide(4, false, true, 120, 120));
        assertEquals(INTERCEPT, FriendEscort.decide(4, true, false, 120, 120));
    }

    @Test
    void appointmentAndDeliveryTakePriorityUntilReleasedEvenAfterReload() {
        var data = new SettlementData();
        var role = SettlementRoster.Role.CIVILIAN;
        assertTrue(data.found(id(3), SettlementRoster.Owner.PLAYER, id(2), 0, 0, Optional.empty()));
        assertTrue(data.register(id(1), role, role.initial, new SettlementRoster.Needs(0, 0, 0),
                SettlementRoster.Personality.BOLD));
        assertTrue(data.recruit(id(1), id(3)));
        assertTrue(FriendEscort.onDuty(data, id(1), id(7)));
        assertFalse(FriendEscort.onDuty(data, id(1), id(2)));
        var site = data.settlement(id(3));
        assertTrue(data.governors.appoint(site, id(2), id(1), 0));
        assertTrue(FriendEscort.onDuty(data, id(1), id(2)));
        data = SettlementData.load(data.save(new CompoundTag(), null), null);
        assertTrue(FriendEscort.onDuty(data, id(1), id(2)));
        site = data.settlement(id(3));
        assertTrue(data.governors.dismiss(site, id(2)));
        assertFalse(FriendEscort.onDuty(data, id(1), id(2)));
        assertTrue(data.enqueue(site, new Construction.Order(id(4), Construction.Plan.BARRICADE_V1, 4, 64, 0)));
        site = data.settlement(id(3));
        var depot = new Depot(0, 64, 0, 3, 0, 0, Optional.of(id(1)), false);
        assertTrue(data.update(site, null, depot));
        assertTrue(FriendEscort.onDuty(data, id(1), id(2)));
        assertTrue(data.update(site, depot, depot.assign(Optional.empty())));
        assertFalse(FriendEscort.onDuty(data, id(1), id(2)));
        assertEquals(3, data.depot(site).stone());
    }
}
