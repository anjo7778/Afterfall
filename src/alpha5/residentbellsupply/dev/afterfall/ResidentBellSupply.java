package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/**
 * Test only. One complete collection under Phase 4's real grant, with the world left and opened again twice: with the rounds in the hand,
 * and with the gun loaded. Phase 4's fixture recruits, assigns, binds, leaves and opens. Nothing may be collected a second time.
 *
 * <p>The gun is only believed, as in ResidentBellTrip. Its rounds are a number in the resident's own saved data, so they come from the
 * same save as its hand. <b>This says nothing about TaCZ.</b> Marked paper stands for the rounds, and only the empty second hand gets it.
 *
 * <p>All calls on the server thread and outside of goals, all openings in one launch of the game. The conditions of
 * {@link ResidentBellCheck} apply. Whatever is wrong is logged and thrown.
 */
final class ResidentBellSupply implements AutoCloseable {
    private static final String GUN = "AfterfallBellSupplyTestGun";
    private static final int STOCK = 64, CAPACITY = 30, LOW = 5, NEEDED = CAPACITY - LOW, LEFT = STOCK - NEEDED;
    private static final int LIMIT = 900, CALM = 200, LOADING = 20;

    /** Knows exactly the residents that carry the number. Loads after 20 ticks, but not before the first reopening. */
    private static final class CountedGun implements GuardWeapon {
        private boolean loads;
        private int ticks;

        @Override public Optional<Gun> gun(Responder guard) {
            var data = guard.getPersistentData();
            return data.contains(GUN, Tag.TAG_INT) ? Optional.of(new Gun("test:bell", data.getInt(GUN), CAPACITY)) : Optional.empty();
        }

        @Override public String ammo(ItemStack stack) {
            return marked(stack) ? "test:bell" : "";
        }

        @Override public void reload(Responder guard) {
            if (!loads || ++ticks < LOADING) return;
            ticks = 0;
            var data = guard.getPersistentData();
            int moved = Math.min(CAPACITY - data.getInt(GUN), guard.getOffhandItem().getCount());
            guard.getOffhandItem().shrink(moved);
            data.putInt(GUN, data.getInt(GUN) + moved);
        }
    }

    /** What the last opening left behind, to compare with what comes from the disk. */
    private record Left(ServerLevel level, Responder resident, ResidentGuardDuty.Grant grant, List<GuardDepot.Entry> receipt, Saved saved,
            int loaded, int hand, boolean setting, Map<EquipmentSlot, ItemStack> worn) {}

    private static final CountedGun GUN_RULES = new CountedGun();
    private static Left left;

    private final ServerLevel level;
    private final Responder resident;
    private final BlockPos depot;
    private final ResidentGuardDuty.Grant grant;
    private boolean setting;
    private Map<EquipmentSlot, ItemStack> worn = new EnumMap<>(EquipmentSlot.class);
    private BarrelBlockEntity barrel;
    private BellGuardGoal goal;
    private List<GuardDepot.Entry> receipt;
    private int since, calm;
    private boolean placed, walked, ready, closed;

    private ResidentBellSupply(ServerLevel level, Responder resident, BlockPos depot, ResidentGuardDuty.Grant grant) {
        this.level = level;
        this.resident = resident;
        this.depot = depot.immutable();
        this.grant = grant;
        setting = AfterfallConfig.ALPHA5_LOGISTICS.get();
    }

    /** First opening, after Phase 4 has cleared the order, assigned the resident and bound the bell. The place as for ResidentBellTrip. */
    static ResidentBellSupply begin(ServerLevel level, Responder resident, BlockPos depot) {
        var supply = new ResidentBellSupply(level, resident, depot, ResidentBellCheck.live(level, resident).grant());
        try {
            supply.start();
            return supply;
        } catch (RuntimeException failure) {
            supply.close();
            throw failure;
        }
    }

    private void start() {
        var data = resident.getPersistentData();
        require(left == null, "begun twice in one launch");
        require(Responder.enabled(), "responders are switched off, so they do not walk");
        require(!data.contains(GuardGoal.GUARD) && !data.contains(GUN), "the resident has a depot already");
        require(resident.getOffhandItem().isEmpty(), "the second hand is not empty");
        require(resident.getTarget() == null, "the resident has a target");
        require(depot.closerThan(grant.bell().pos(), 12) && !depot.closerToCenterThan(resident.position(), 6), "the depot is too far or too near");
        require(level.hasChunkAt(depot) && level.isEmptyBlock(depot)
                && level.getBlockState(depot.below()).isFaceSturdy(level, depot.below(), Direction.UP), "no free place for the depot");
        for (var slot : EquipmentSlot.values()) worn.put(slot, resident.getItemBySlot(slot).copy());

        placed = true;
        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);
        barrel.setItem(0, rounds());
        data.putInt(GUN, LOW);
        GUN_RULES.loads = false;
        GuardGoal.assign(resident, barrel);
        guard();
        log("begun");
    }

    /**
     * Once in every tick after begin, until it says yes. Then the rounds are in the hand and the reload has been asked for, but nothing is
     * loaded. Phase 4 calls {@link #leave} in this tick and leaves the world.
     */
    boolean collected() {
        require(receipt == null && !ready && !closed, "collected at the wrong time");
        allowed();
        walked |= goal.duty().step() == Step.WALK;
        if (hand() == 0) {
            counts(STOCK, 0, LOW);
            return false;
        }
        counts(LEFT, NEEDED, LOW);
        require(walked && goal.duty().step() == Step.RELOAD, "not collected on an errand");
        receipt = GuardGoal.ledger(barrel).save();
        receipt();
        ready = true;
        log("collected barrel=" + LEFT + " hand=" + NEEDED + " gun=" + LOW);
        return true;
    }

    /** Right before Phase 4 leaves the world in the ordinary way. Cleans nothing up, because all of it has to be saved. */
    void leave() {
        require(ready && !closed, "left at the wrong time");
        left = new Left(level, resident, grant, receipt, goal.duty().saved(), loaded(), hand(), setting, worn);
        closed = true;
        log("left hand=" + hand() + " gun=" + loaded());
    }

    /** After each opening, as soon as the resident is loaded and its grant is live again without a new binding. */
    static ResidentBellSupply resume(ServerLevel level, Responder resident, BlockPos depot) {
        var supply = new ResidentBellSupply(level, resident, depot, ResidentBellCheck.live(level, resident).grant());
        try {
            supply.goOn();
            return supply;
        } catch (RuntimeException failure) {
            supply.close();
            throw failure;
        }
    }

    private void goOn() {
        require(left != null, "opened again in another launch, or without leave");
        setting = left.setting;
        worn = left.worn;
        placed = true;
        require(resident.getUUID().equals(left.resident.getUUID()) && resident != left.resident && level != left.level,
                "not the same resident from the disk");
        require(grant.equals(left.grant), "another grant than before leaving");
        require(resident.goalSelector.getAvailableGoals().stream().noneMatch(each -> each.getGoal() instanceof BellGuardGoal),
                "a guard before anybody began one");
        barrel = level.getBlockEntity(depot) instanceof BarrelBlockEntity found ? found : null;
        require(barrel != null, "no depot any more");
        receipt = left.receipt;
        counts(LEFT, left.hand, left.loaded);
        receipt();
        GUN_RULES.loads = true;
        GUN_RULES.ticks = 0;
        guard();
        require(goal.duty().saved().equals(left.saved), "another request than before leaving");
        log("resumed hand=" + hand() + " gun=" + loaded());
    }

    /**
     * Once in every tick after resume, until it says yes. Then the gun is full, the hand empty and the guard has patrolled for 200 ticks.
     * After the first time, Phase 4 calls {@link #leave} and opens the world once more. After the second, it calls {@link #close}.
     */
    boolean finished() {
        require(receipt != null && !ready && !closed, "finished at the wrong time");
        allowed();
        var step = goal.duty().step();
        require(step != Step.WALK && step != Step.COVER, "a second errand");
        if (hand() > 0) counts(LEFT, NEEDED, LOW);
        else counts(LEFT, 0, CAPACITY);
        receipt();
        calm = hand() == 0 && step == Step.PATROL ? calm + 1 : 0;
        if (calm < CALM) return false;
        ready = true;
        log("PASS after " + (left.hand > 0 ? "hand" : "loaded") + " barrel=" + LEFT + " gun=" + CAPACITY + " collected=1");
        return true;
    }

    /** At the very end, or after a failure in any opening. After leave it does nothing. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        ResidentBellStop.end(resident);
        AfterfallConfig.ALPHA5_LOGISTICS.set(setting);
        GuardWeapon.KNOWN.remove(GUN_RULES);
        // Before this, nothing was written.
        if (!placed) return;
        left = null;
        resident.goalSelector.removeAllGoals(each -> each instanceof GuardGoal);
        resident.getPersistentData().remove(GuardGoal.GUARD);
        resident.getPersistentData().remove(GUN);
        if (marked(resident.getOffhandItem())) resident.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        if (barrel == null || level.getBlockEntity(depot) != barrel) return;
        barrel.clearContent();
        level.setBlockAndUpdate(depot, Blocks.AIR.defaultBlockState());
    }

    private void guard() {
        if (!GuardWeapon.KNOWN.contains(GUN_RULES)) GuardWeapon.KNOWN.addFirst(GUN_RULES);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        goal = ResidentBellGuard.begin(resident).orElse(null);
        require(goal != null, "the guard is refused with a grant");
    }

    private void allowed() {
        since++;
        require(since < LIMIT, "stuck");
        require(resident.isAlive() && level.getEntity(resident.getUUID()) == resident, "the resident is gone");
        require(level.getBlockEntity(depot) == barrel, "the depot has changed");
        require(goal.canUse(), "the guard may not go on: " + BellDuty.look(resident).answer() + ", target " + resident.getTarget());
        require(!goal.duty().saved().held(), "guard and depot do not match");
    }

    private void counts(int stock, int hand, int loaded) {
        require(barrel.countItem(Items.PAPER) == stock && hand() == hand && loaded() == loaded, "expected barrel=" + stock + " hand=" + hand
                + " gun=" + loaded);
        for (var slot : EquipmentSlot.values()) if (slot != EquipmentSlot.OFFHAND)
            require(ItemStack.matches(worn.get(slot), resident.getItemBySlot(slot)), "another item in " + slot);
    }

    /** The one record of the one collection, the same on both sides, and nothing promised again. */
    private void receipt() {
        var now = GuardGoal.ledger(barrel).save();
        require(now.equals(receipt) && now.size() == 1 && now.getFirst().collected() && now.getFirst().count() == NEEDED
                && now.getFirst().guard().equals(resident.getUUID()), "another record in the depot: " + now);
        if (goal != null) require(goal.duty().saved().equals(new Saved(null, now.getFirst().request(), false)),
                "another record in the resident: " + goal.duty().saved());
    }

    private int hand() {
        var stack = resident.getOffhandItem();
        require(stack.isEmpty() || marked(stack), "something else in the second hand: " + stack);
        return stack.getCount();
    }

    private int loaded() {
        return resident.getPersistentData().getInt(GUN);
    }

    private void require(boolean holds, String otherwise) {
        if (holds) return;
        var text = "AF5 bell supply FAILED " + otherwise + ", tick " + since + ", step " + (goal == null ? null : goal.duty().step()) + ", barrel "
                + (barrel == null ? null : barrel.countItem(Items.PAPER)) + ", hand " + resident.getOffhandItem() + ", gun " + loaded() + ", at "
                + resident.position();
        // Also in the log, in case the fixture keeps the exception to itself.
        LogUtils.getLogger().error(text);
        throw new IllegalStateException(text);
    }

    private static void log(String text) {
        LogUtils.getLogger().info("AF5 bell supply {}", text);
    }

    private static boolean marked(ItemStack stack) {
        return stack.is(Items.PAPER)
                && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("AmmoId").equals("test:bell");
    }

    private static ItemStack rounds() {
        var data = new CompoundTag();
        data.putString("AmmoId", "test:bell");
        var stack = new ItemStack(Items.PAPER, STOCK);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }
}
