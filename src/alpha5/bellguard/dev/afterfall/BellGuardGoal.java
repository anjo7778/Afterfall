package dev.afterfall;

import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Place;
import dev.afterfall.GuardDuty.Saved;
import java.util.EnumSet;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.ai.goal.Goal;

/**
 * Proposal, nothing in play begins it. Patrol and supply of {@link GuardGoal} for a responder without a post, around the bell of its
 * grant. GuardGoal itself never runs without a post, but its gun, depot and saved data work, so this only adds the bell and the grant.
 *
 * <p>Asks for the grant in every tick before it walks, reserves, collects or loads. Without a yes it stands still and leaves everything
 * where it is, also the rounds in the hand. It sets no post, gives no gun and never shoots. With a target it leaves the responder to its
 * other goals.
 */
final class BellGuardGoal extends Goal implements GuardDuty.Body {
    /** From bell to depot, as in GuardTrial. GuardHold relies on it. */
    private static final int REACH = 12;

    private final Responder guard;
    private final BlockPos bell;
    private final BooleanSupplier granted;
    private final GuardGoal body;
    private final GuardDuty duty;
    private boolean returning;
    private int routeAt, patrolAt, corner;

    private BellGuardGoal(Responder guard, BlockPos bell, BooleanSupplier granted, GuardGoal body) {
        this.guard = guard;
        this.bell = bell.immutable();
        this.granted = granted;
        this.body = body;
        duty = new GuardDuty(body.duty().saved(), UUID::randomUUID);
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    /**
     * Not from within a goal. Needs a depot that somebody has assigned already, and never assigns one, because that would also lift a
     * hold. Has to begin again after an unload.
     *
     * @param granted the answer of now, without side effects
     */
    static Optional<BellGuardGoal> begin(Responder guard, BlockPos bell, BooleanSupplier granted) {
        var data = guard.getPersistentData();
        if (guard.onDuty() || !data.contains(GuardGoal.GUARD, Tag.TAG_COMPOUND)
                || !BlockPos.of(data.getCompound(GuardGoal.GUARD).getLong("depot")).closerThan(bell, REACH)
                || !granted.getAsBoolean()) return Optional.empty();
        // Stopped first, for the reason given in GuardGoal.attach.
        for (var old : guard.goalSelector.getAvailableGoals()) if (old.getGoal() instanceof BellGuardGoal) old.stop();
        guard.goalSelector.removeAllGoals(goal -> goal instanceof BellGuardGoal);
        var goal = new BellGuardGoal(guard, bell, granted, GuardGoal.attach(guard));
        guard.goalSelector.addGoal(0, goal);
        return Optional.of(goal);
    }

    GuardDuty duty() {
        return duty;
    }

    // Goal

    @Override public boolean canUse() {
        // With a post, GuardGoal works by itself. After a new assignment or a death, another one is attached and the data here is old.
        return !guard.onDuty() && !body.threatened()
                && guard.goalSelector.getAvailableGoals().stream().anyMatch(goal -> goal.getGoal() == body) && granted.getAsBoolean();
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        // Minecraft asks canUse only every second tick. The way has to end before the navigation moves on in this one.
        if (canUse()) duty.tick(this, guard.level().getGameTime());
        else stay();
    }

    @Override public void stop() { stay(); }

    // Around the bell instead of a post

    @Override public boolean at(Place place) {
        return place == Place.POST ? bell.closerToCenterThan(guard.position(), 3) : body.at(place);
    }

    @Override public boolean walk(Place place) {
        if (place != Place.POST) {
            returning = false;
            return body.walk(place);
        }
        var navigation = guard.getNavigation();
        if (returning && !navigation.isDone()) return true;
        if (guard.tickCount < routeAt) return returning;
        body.stay();
        routeAt = guard.tickCount + 10;
        // Minecraft finds no routes in mid-air. That is not a blocked way.
        if (!guard.onGround() && !guard.isInWater()) return returning = true;
        var path = navigation.createPath(bell, 2);
        returning = path != null && path.canReach();
        if (returning) navigation.moveTo(path, 1.0);
        return returning;
    }

    @Override public void patrol() {
        returning = false;
        if (guard.tickCount < patrolAt || !guard.getNavigation().isDone()) return;
        // Also makes the body forget its last way.
        body.stay();
        patrolAt = guard.tickCount + 100;
        corner = (corner + 1) % 4;
        var pos = bell.offset(corner < 2 ? 3 : -3, 0, corner % 3 == 0 ? 3 : -3);
        guard.getNavigation().moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, .8);
    }

    @Override public void stay() {
        returning = false;
        body.stay();
    }

    // This goal does not run with a target, so there is nothing to hide from.

    @Override public boolean threatened() { return false; }

    @Override public boolean cover() { return false; }

    // Unchanged

    @Override public boolean armed() { return body.armed(); }

    @Override public int loaded() { return body.loaded(); }

    @Override public int capacity() { return body.capacity(); }

    @Override public int spare() { return body.spare(); }

    @Override public void reload() { body.reload(); }

    @Override public Answer reserve(UUID request, UUID last) { return body.reserve(request, last); }

    @Override public Answer collect(UUID request, UUID last) { return body.collect(request, last); }

    @Override public void release(UUID request) { body.release(request); }

    @Override public void save(Saved saved) { body.save(saved); }
}
