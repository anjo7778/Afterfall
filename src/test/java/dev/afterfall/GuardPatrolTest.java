package dev.afterfall;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class GuardPatrolTest {
    private static final BlockPos POST = new BlockPos(-31, 70, 16);
    private static final UUID GUARD = new UUID(42, 11);

    @Test
    void bothRolesStayWithinTheirDefenseRadiusAndReturnToStart() {
        for (int range : new int[]{4, 9}) {
            var points = new HashSet<BlockPos>();
            for (int i = 0; i < 4; i++) {
                long tick = (long) i * GuardPatrol.LEG_TICKS;
                var point = GuardPatrol.waypoint(POST, GUARD, range, tick);
                assertTrue(points.add(point));
                assertEquals(POST.getY(), point.getY());
                assertTrue(point.distSqr(POST) < range * range);
                assertEquals(point, GuardPatrol.waypoint(POST, GUARD, range, tick + GuardPatrol.LEG_TICKS - 1));
                assertEquals(point, GuardPatrol.waypoint(POST, GUARD, range, tick + 4L * GuardPatrol.LEG_TICKS));
            }
        }
        assertTrue(POST.distSqr(GuardPatrol.waypoint(POST, GUARD, 4, 0))
                < POST.distSqr(GuardPatrol.waypoint(POST, GUARD, 9, 0)));
        assertThrows(IllegalArgumentException.class, () -> GuardPatrol.waypoint(POST, GUARD, 0, 0));
    }

    @Test
    void restoredOrderUsesCurrentWorldTimeWithoutAccumulatingMovement() {
        var order = new SquadOrder(SquadOrder.Mode.PATROL, new UUID(9, 11), POST);
        var tag = new CompoundTag();
        order.save(tag);
        var restored = SquadOrder.load(tag);
        assertEquals(order, restored);
        long later = 10001L * GuardPatrol.LEG_TICKS;
        assertEquals(GuardPatrol.waypoint(POST, GUARD, 9, GuardPatrol.LEG_TICKS),
                GuardPatrol.waypoint(restored.anchor(), GUARD, 9, later));
    }
}
