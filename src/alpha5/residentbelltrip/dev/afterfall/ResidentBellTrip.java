package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.GuardDuty.Place;
import dev.afterfall.GuardDuty.Step;
import dev.afterfall.ResidentBellDuty.Stay;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Test only. One trip to a made-up depot under Phase 4's real grant, revoked on the way, and then Phase 4's own order. Phase 4's fixture
 * recruits, assigns, binds, revokes and orders. This only watches, and brings the depot and the belief in an empty gun. No item of the
 * resident is given, taken or changed, and nothing fires.
 *
 * <p>All calls on the server thread and outside of goals. The conditions of {@link ResidentBellCheck} apply. Whatever is wrong is logged
 * and thrown. {@link #close} belongs into a finally.
 */
final class ResidentBellTrip implements AutoCloseable {
    private static final int STOCK = 64, SETTING_OUT = 400, ORDER = 60, WATCH = 40, LIMIT = 600;
    private static final double STEPS = 3;

    /** Only for this resident, whatever it holds. So its hands stay as they are. */
    private final class EmptyGun implements GuardWeapon {
        private boolean reloaded;

        @Override public Optional<Gun> gun(Responder guard) {
            return guard == resident ? Optional.of(new Gun("test:bell", 0, 30)) : Optional.empty();
        }

        @Override public String ammo(ItemStack stack) {
            return stack.is(Items.PAPER) ? stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("AmmoId") : "";
        }

        @Override public void reload(Responder guard) {
            reloaded = true;
        }
    }

    private final ServerLevel level;
    private final Responder resident;
    private final BlockPos depot;
    private final EmptyGun gun = new EmptyGun();
    private final Map<EquipmentSlot, ItemStack> worn = new EnumMap<>(EquipmentSlot.class);
    private final boolean setting = AfterfallConfig.ALPHA5_LOGISTICS.get();
    private Stay stay;
    private BarrelBlockEntity barrel;
    private BellGuardGoal goal;
    private Vec3 from;
    private List<GuardDepot.Entry> promised;
    private int since;
    private boolean ready, revoked, ordered, far, closed;

    private ResidentBellTrip(ServerLevel level, Responder resident, BlockPos depot) {
        this.level = level;
        this.resident = resident;
        this.depot = depot.immutable();
    }

    /**
     * After Phase 4 has cleared the order, assigned the resident and bound the bell.
     *
     * @param depot a free place on solid ground that the resident can walk to, at most 12 blocks from the bell and at least 6 from the
     *              resident. A barrel stands there until close.
     */
    static ResidentBellTrip begin(ServerLevel level, Responder resident, BlockPos depot) {
        // Checks the fixture, founder and grant, and connects the authority.
        var stay = ResidentBellCheck.live(level, resident);
        var trip = new ResidentBellTrip(level, resident, depot);
        try {
            trip.start(stay);
            return trip;
        } catch (RuntimeException failure) {
            trip.close();
            throw failure;
        }
    }

    private void start(Stay first) {
        var bell = first.grant().bell().pos();
        require(Responder.enabled(), "responders are switched off, so they do not walk");
        require(!resident.getPersistentData().contains(GuardGoal.GUARD), "the resident has a depot already");
        require(resident.getOffhandItem().isEmpty(), "the second hand is not empty");
        require(resident.getTarget() == null, "the resident has a target");
        require(depot.closerThan(bell, 12) && !depot.closerToCenterThan(resident.position(), 6), "the depot is too far or too near");
        require(level.hasChunkAt(depot) && level.isEmptyBlock(depot)
                && level.getBlockState(depot.below()).isFaceSturdy(level, depot.below(), Direction.UP), "no free place for the depot");
        for (var slot : EquipmentSlot.values()) worn.put(slot, resident.getItemBySlot(slot).copy());

        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);
        barrel.setItem(0, rounds());
        GuardWeapon.KNOWN.addFirst(gun);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        GuardGoal.assign(resident, barrel);
        stay = first;
        goal = ResidentBellGuard.begin(resident).orElse(null);
        require(goal != null, "the guard is refused with a grant");
        from = resident.position();
        log("begun");
    }

    /**
     * Once in every tick after begin, until it says yes. Then the resident is on its way with a promise from the depot, and Phase 4
     * revokes the grant in this very tick.
     */
    boolean walking() {
        require(!ready && !closed, "walking after the trip");
        since++;
        untouched();
        require(goal.canUse(), "the guard may not go on: " + BellDuty.look(resident).answer() + ", target " + resident.getTarget());
        require(since < SETTING_OUT, "it did not set out");
        if (goal.duty().step() != Step.WALK || resident.position().distanceTo(from) < 1.5) return false;
        var navigation = resident.getNavigation();
        require(!goal.at(Place.DEPOT) && !navigation.isDone() && navigation.getTargetPos().closerThan(depot, 2), "not on the way to the depot");
        promised = GuardGoal.ledger(barrel).save();
        require(promised.size() == 1 && !promised.getFirst().collected() && promised.getFirst().guard().equals(resident.getUUID())
                && promised.getFirst().count() == 30, "no promise from the depot: " + promised);
        var now = ResidentBellCheck.live(level, resident);
        require(now.grant().equals(stay.grant()), "another grant than at the beginning");
        stay = now;
        ready = true;
        log("on the way");
        return true;
    }

    /** In the same tick, right after Phase 4's revocation and before any new order. Takes the old goal out. */
    void revoked() {
        require(ready && !revoked, "revoked at the wrong time");
        ResidentBellCheck.revoked(level, stay);
        require(!goal.canUse(), "the guard would go on");
        ResidentBellStop.end(resident);
        require(resident.getNavigation().isDone(), "still on the old way");
        revoked = true;
        since = 0;
        idle();
        log("revoked");
    }

    /**
     * Once in every tick after Phase 4 has given its order, until it says yes. The order may start its way in its own time, to a place at
     * least 8 blocks away. That way may be renewed, but not end before the resident has gone 3 blocks.
     */
    boolean followed() {
        require(revoked && !closed, "followed before the revocation");
        since++;
        idle();
        require(since < LIMIT, "the order did not get far");
        var navigation = resident.getNavigation();
        if (!ordered) {
            require(since < ORDER, "the order started no way");
            if (navigation.isDone()) return false;
            require(!navigation.getTargetPos().closerThan(depot, 2), "a way to the depot again");
            ordered = true;
            from = resident.position();
            log("order started in tick " + since);
        }
        double gone = resident.position().distanceTo(from);
        far |= gone >= STEPS;
        require(far || !navigation.isDone(), "the new way ended after " + gone + " blocks");
        if (!far || since < WATCH) return false;
        log("PASS barrel=" + barrel.countItem(Items.PAPER) + " collected=0 ticks=" + since);
        return true;
    }

    /** Removes the depot and everything this has written. The grant, order and hands belong to Phase 4. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        ResidentBellStop.end(resident);
        AfterfallConfig.ALPHA5_LOGISTICS.set(setting);
        GuardWeapon.KNOWN.remove(gun);
        // Nothing was written before the barrel stood.
        if (barrel == null) return;
        resident.goalSelector.removeAllGoals(each -> each instanceof GuardGoal);
        resident.getPersistentData().remove(GuardGoal.GUARD);
        if (level.getBlockEntity(depot) != barrel) return;
        barrel.clearContent();
        level.setBlockAndUpdate(depot, Blocks.AIR.defaultBlockState());
    }

    private void untouched() {
        require(resident.isAlive() && level.getEntity(resident.getUUID()) == resident, "the resident is gone");
        require(level.getBlockEntity(depot) == barrel && barrel.countItem(Items.PAPER) == STOCK, "the depot has changed");
        require(!gun.reloaded, "reloaded without rounds");
        for (var slot : EquipmentSlot.values())
            require(ItemStack.matches(worn.get(slot), resident.getItemBySlot(slot)), "another item in " + slot);
    }

    /** After the revocation: no rounds, no new promise, no guard, and no grant from anywhere. */
    private void idle() {
        untouched();
        require(GuardGoal.ledger(barrel).save().equals(promised), "the depot's record has changed");
        require(resident.goalSelector.getAvailableGoals().stream().noneMatch(each -> each.getGoal() instanceof BellGuardGoal),
                "the old guard is back");
        require(ResidentGuardDuty.liveBell(level, resident.getUUID()).isEmpty(), "a grant after the revocation");
    }

    private void require(boolean holds, String otherwise) {
        if (holds) return;
        var text = "AF5 bell trip FAILED " + otherwise + ", tick " + since + ", step " + (goal == null ? null : goal.duty().step())
                + ", at " + resident.position();
        // Also in the log, in case the fixture keeps the exception to itself.
        LogUtils.getLogger().error(text);
        throw new IllegalStateException(text);
    }

    private static void log(String text) {
        LogUtils.getLogger().info("AF5 bell trip {}", text);
    }

    private static ItemStack rounds() {
        var data = new CompoundTag();
        data.putString("AmmoId", "test:bell");
        var stack = new ItemStack(Items.PAPER, STOCK);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }
}
