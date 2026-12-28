package dev.afterfall;

import java.util.EnumSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Orders live on the survivor. Never load a chunk or teleport a separated member. */
final class Squad extends Goal {
    enum Order { FOLLOW, HOLD, PATROL }
    private final Survivor member;
    final Patrol sweep=new Patrol();
    private UUID leader;
    private Order order = Order.FOLLOW;
    private BlockPos post;
    private BlockPos end;
    private boolean returning;
    private int nextMove;

    Squad(Survivor member) {
        this.member = member;
        setFlags(EnumSet.of(Flag.MOVE));
    }

    boolean assigned() { return leader != null && AfterfallConfig.ALPHA1_OUTBREAK.get(); }
    boolean belongs(Player player) { return player.getUUID().equals(leader); }
    boolean same(Squad other) { return leader!=null && leader.equals(other.leader); }
    boolean route(BlockPos mark) {
        if (order!=Order.HOLD || post==null || !post.closerThan(mark,48) || post.closerThan(mark,3) || Infection.offDuty(member)) return false;
        order=Order.PATROL; end=mark; returning=false; nextMove=0;
        return true;
    }
    Order order() { return order; }

    String command(Player player, boolean dismiss, BlockPos waypoint) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || player.isSpectator() || !player.isAlive()
                || !member.isAlive() || member.level() != player.level() || member.distanceToSqr(player) > 36)
            return "Out of reach";
        if (leader != null && !belongs(player)) return "Already assigned to another squad";
        if (dismiss) {
            if (leader == null) return "Unassigned";
            sweep.clear();
            leader = null;
            member.getNavigation().stop();
            member.setTarget(null);
            return "Released from squad";
        }
        if (Infection.offDuty(member) || member.hiding || member.isSleeping()) return "Unavailable for duty";
        if (leader == null) {
            leader = player.getUUID();
            order = Order.FOLLOW;
        } else if (order == Order.FOLLOW) {
            order = Order.HOLD;
            post = member.blockPosition();
        } else if (order == Order.HOLD && waypoint != null && post.closerThan(waypoint, 48)
                && !post.closerThan(waypoint, 3)) {
            order = Order.PATROL;
            end = waypoint;
            returning = false;
        } else {
            order = Order.FOLLOW;
        }
        sweep.clear();
        nextMove = 0;
        member.getNavigation().stop();
        return switch (order) {
            case FOLLOW -> "Following you";
            case HOLD -> "Holding position";
            case PATROL -> "Patrolling to marker and back";
        };
    }

    void save(CompoundTag tag) {
        if (leader == null) return;
        tag.putUUID("SquadLeader", leader);
        tag.putString("SquadOrder", order.name());
        if (post != null) tag.putLong("SquadPost", post.asLong());
        if (end != null) tag.putLong("SquadEnd", end.asLong());
        tag.putBoolean("SquadReturn", returning);
    }

    void load(CompoundTag tag) {
        leader = tag.hasUUID("SquadLeader") ? tag.getUUID("SquadLeader") : null;
        post = tag.contains("SquadPost") ? BlockPos.of(tag.getLong("SquadPost")) : null;
        end = tag.contains("SquadEnd") ? BlockPos.of(tag.getLong("SquadEnd")) : null;
        returning = tag.getBoolean("SquadReturn");
        order = Order.FOLLOW;
        if (post != null && "HOLD".equals(tag.getString("SquadOrder"))) order = Order.HOLD;
        if (post != null && end != null && post.closerThan(end,48)
                && "PATROL".equals(tag.getString("SquadOrder"))) order = Order.PATROL;
    }

    @Override public boolean canUse() { return assigned() && !Infection.offDuty(member); }
    @Override public void start() { nextMove = 0; }
    @Override public void stop() { member.getNavigation().stop(); }

    @Override public void tick() {
        if (member.tickCount < nextMove) return;
        nextMove = member.tickCount + 12;
        var level = (ServerLevel)member.level();
        var owner = level.getPlayerByUUID(leader);
        Vec3 point;
        if (order == Order.FOLLOW) {
            if (owner == null || !owner.isAlive() || owner.isSpectator() || member.distanceToSqr(owner) > 64*64) {
                member.getNavigation().stop();
                return;
            }
            double side = member.role() == Survivor.GUARD ? 0 : member.role() == Survivor.MEDIC ? -1.8 : 1.8;
            double offset = member.role() == Survivor.GUARD ? 2 : -2;
            point = owner.position().add(new Vec3(side, 0, offset).yRot(-owner.getYRot() * .017453292F));
        } else {
            BlockPos dest = order == Order.PATROL && !returning ? end : post;
            point = Vec3.atBottomCenterOf(dest);
            if (order == Order.PATROL && member.distanceToSqr(point) < 4) returning = !returning;
        }
        point=sweep.next(member,point);
        if (Patrol.pilot(member,point)) return;
        if (member.role() == Survivor.GUARD && member.getTarget() == null) {
            var threat = level.getNearestEntity(level.getEntitiesOfClass(Infected.class,
                    member.getBoundingBox().inflate(8), z -> z.isAlive() && member.hasLineOfSight(z)),
                    net.minecraft.world.entity.ai.targeting.TargetingConditions.forCombat().range(8),
                    member, member.getX(), member.getY(), member.getZ());
            if (threat != null) {
                member.setTarget(threat);
                return;
            }
        }
        if (member.distanceToSqr(point) < 2.25 || !level.hasChunkAt(BlockPos.containing(point)))
            member.getNavigation().stop();
        else member.getNavigation().moveTo(point.x, point.y, point.z, 1.13);
    }
}
