package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Opt-in trial for pressure from another ordinary zombie at the lip of a dry drop. */
public final class CrowdEdge {
    // This switch and the measurement counter belong only to the isolated GameTest.
    static boolean enabled;
    static int limited;
    private CrowdEdge() {}

    public static boolean active(Entity a, Entity b) {
        return enabled && a.getType() == EntityType.ZOMBIE && b.getType() == EntityType.ZOMBIE
                && a.level() instanceof ServerLevel && b.level() == a.level() && a != b
                && a.isAlive() && b.isAlive() && !a.isPassenger() && !b.isPassenger()
                && !a.isVehicle() && !b.isVehicle();
    }

    public static void filter(Entity actor, Vec3 before) {
        var after = actor.getDeltaMovement();
        // Only consider newly added horizontal separation. Never reduce an existing velocity.
        boolean pushX = (after.x - before.x) * after.x > 0;
        boolean pushZ = (after.z - before.z) * after.z > 0;
        if ((!pushX && !pushZ) || !actor.onGround() || actor.isNoGravity() || actor.isInWaterOrBubble()
                || actor.isInLava() || !(actor.level() instanceof ServerLevel level)) return;
        var box = actor.getBoundingBox();
        // Include the collision iterator's margin. Unknown terrain never triggers protection.
        if (!level.hasChunksAt(BlockPos.containing(box.minX - 2, box.minY - 4, box.minZ - 2),
                BlockPos.containing(box.maxX + 2, box.minY + 1, box.maxZ + 2))) return;
        boolean limitX = pushX && deep(level, actor, box, after.x, true);
        boolean limitZ = pushZ && deep(level, actor, box, after.z, false);
        if (!limitX && !limitZ) return;
        var feet = new AABB(box.minX, box.minY - 0.001, box.minZ, box.maxX, box.minY, box.maxZ);
        if (!level.getBlockCollisions(actor, feet).iterator().hasNext()) return;
        actor.setDeltaMovement(limitX ? before.x : after.x, after.y, limitZ ? before.z : after.z);
        limited++;
    }

    private static boolean deep(ServerLevel level, Entity actor, AABB box, double velocity, boolean xAxis) {
        double low = xAxis ? box.minX : box.minZ;
        double high = xAxis ? box.maxX : box.maxZ;
        // Look a short way ahead for residual motion between contacts. Span the entire
        // perpendicular footprint so a safe push along a ledge still separates peers.
        double reach = Math.min(0.5, Math.abs(velocity) * 2);
        double edge = velocity > 0 ? high + reach : low - reach;
        double bottom = box.minY - 3.001;
        var strip = xAxis
                ? new AABB(edge - 0.01, bottom, box.minZ, edge + 0.01, box.minY, box.maxZ)
                : new AABB(box.minX, bottom, edge - 0.01, box.maxX, box.minY, edge + 0.01);
        return !level.getBlockCollisions(actor, strip).iterator().hasNext() && !level.containsAnyLiquid(strip);
    }
}
