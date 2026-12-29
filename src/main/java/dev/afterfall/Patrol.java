package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.phys.Vec3;

/** Four stops around a rally point. Navigation decides which positions are reachable. */
final class Patrol {
    private BlockPos center;
    private int step;
    private int deadline;

    boolean begin(Survivor member, BlockPos destination) {
        if (member.role()!=Survivor.GUARD || destination==null || !member.blockPosition().closerThan(destination,32)
                || !member.level().hasChunkAt(destination) || Infection.offDuty(member)) return false;
        center=destination;
        step=0;
        deadline=member.tickCount+200;
        return true;
    }

    void clear() { center=null; }

    Vec3 next(Survivor member, Vec3 fallback) {
        if (center==null) return fallback;
        while (step<=4) {
            var pos=switch(step) {
                case 0 -> center;
                case 1 -> center.offset(3,0,3);
                case 2 -> center.offset(-3,0,3);
                case 3 -> center.offset(-3,0,-3);
                default -> center.offset(3,0,-3);
            };
            var point=Vec3.atBottomCenterOf(pos);
            if (member.tickCount<deadline && member.distanceToSqr(point)>2.25
                    && member.level().hasChunkAt(pos) && member.level().getBlockState(pos).getCollisionShape(member.level(),pos).isEmpty())
                return point;
            step++;
            deadline=member.tickCount+100;
        }
        clear();
        return fallback;
    }

    static boolean pilot(Survivor guard, Vec3 target) {
        if (guard.getVehicle() instanceof Rover car) {
            car.pilot(guard,target);
            return true;
        }
        if (!(guard.getVehicle() instanceof Boat boat) || boat.getFirstPassenger()!=guard) return false;
        if (!boat.isInWater() || boat.getPassengers().size()!=1 || !boat.level().hasChunkAt(BlockPos.containing(target)))
            return true;
        Vec3 direction=target.subtract(boat.position()).multiply(1,0,1);
        if (direction.lengthSqr()<4) {
            boat.setDeltaMovement(0,boat.getDeltaMovement().y,0);
        } else {
            Vec3 thrust=direction.normalize().scale(.23);
            boat.setYRot((float)Math.toDegrees(Math.atan2(-thrust.x,thrust.z)));
            boat.setDeltaMovement(thrust.x,boat.getDeltaMovement().y,thrust.z);
        }
        return true;
    }
}
