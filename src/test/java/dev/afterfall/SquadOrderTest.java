package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class SquadOrderTest {
    private final UUID owner = new UUID(1, 1);
    private final UUID rival = new UUID(1, 2);

    @Test
    void authorizationRequiresMatchingMemberRoleAndPlayerOwner() {
        var roster = new SettlementRoster();
        for (Owner kind : Owner.values()) {
            var home = new UUID(2, kind.ordinal());
            assertTrue(roster.found(new Settlement(home, kind, owner, 0, 0, Optional.empty())));
            for (Role role : Role.values()) {
                var id = new UUID(3 + kind.ordinal(), role.ordinal());
                assertFalse(roster.canCommand(owner, id, role));
                assertTrue(roster.register(new Survivor(id, role, role.initial, new Needs(1, 2, 3),
                        Personality.BOLD, Optional.empty())));
                assertFalse(roster.canCommand(owner, id, role));
                assertTrue(roster.recruit(id, home));
                for (Role requested : Role.values()) {
                    assertFalse(roster.canCommand(rival, id, requested));
                    assertEquals(kind == Owner.PLAYER && role != Role.CIVILIAN && requested == role,
                            roster.canCommand(owner, id, requested));
                }
            }
        }
    }

    @Test
    void allOrdersKeepIssuerAndPosition() {
        for (var mode : SquadOrder.Mode.values()) {
            var order = new SquadOrder(mode, owner, new BlockPos(-951, -60, 110));
            var tag = new CompoundTag();
            order.save(tag);
            assertEquals(order, SquadOrder.load(tag));
        }
    }

    @Test
    void oldOrMalformedOrdersStayIdle() {
        var tag = new CompoundTag();
        assertNull(SquadOrder.load(tag));
        new SquadOrder(SquadOrder.Mode.DEFEND, owner, BlockPos.ZERO).save(tag);
        var data = tag.getCompound("AfterfallSquadV1");
        data.putString("Mode", "UNKNOWN");
        assertNull(SquadOrder.load(tag));
        data.putString("Mode", "HOLD");
        data.remove("Issuer");
        assertNull(SquadOrder.load(tag));
        data.putUUID("Issuer", owner);
        data.remove("Anchor");
        assertNull(SquadOrder.load(tag));
    }
}
