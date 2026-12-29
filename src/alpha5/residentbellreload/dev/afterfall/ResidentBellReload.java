package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * Test only. The course of ResidentBellSupply with the real TaCZ: one collection under Phase 4's real grant, the world left in the middle of
 * TaCZ's own reload, opened again, reloaded, patrolled, and opened once more. TaCZ is reached through the unchanged TaczGuardWeapon.
 *
 * <p>For the test the resident holds a TaCZ gun with two rounds. Its own item is kept in its saved data and comes back with
 * {@link #close}. Nothing fires, and nothing here moves a round.
 *
 * <p>All calls on the server thread and outside of goals, all openings in one launch of the game. The conditions of
 * {@link ResidentBellCheck} apply. Whatever is wrong is logged and thrown.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ResidentBellReload implements AutoCloseable {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final String OWN = "AfterfallBellReloadTestHand";
    /** As in GuardAwayCheck: two stacks of 60, and 1 + 1 rounds in a gun for 30 + 1. */
    private static final int STOCK = 120, LOW = 2, NEEDED = 29, LEFT = STOCK - NEEDED, FULL = LOW + NEEDED;
    /** Ticks inside the reload before it is interrupted, of patrol afterwards, and for one opening. */
    private static final int DEEP = 10, CALM = 200, LIMIT = 1500;

    /** What was there when the server had ticked for the last time, to compare with what comes from the disk. */
    private record Left(ServerLevel level, Responder resident, ResidentGuardDuty.Grant grant, List<GuardDepot.Entry> receipt, Saved saved,
            int hand, boolean setting, Map<EquipmentSlot, ItemStack> worn) {}

    private static ResidentBellReload leaving;
    private static Left left;

    private final ServerLevel level;
    private final Responder resident;
    private final BlockPos depot;
    private final ResidentGuardDuty.Grant grant;
    private boolean setting = AfterfallConfig.ALPHA5_LOGISTICS.get();
    private Map<EquipmentSlot, ItemStack> worn = new EnumMap<>(EquipmentSlot.class);
    private ItemStack round;
    private String caliber;
    private BarrelBlockEntity barrel;
    private BellGuardGoal goal;
    private List<GuardDepot.Entry> receipt;
    private Vec3 from;
    private double walked;
    private int since, calm, deep, reloads;
    private boolean placed, busy, ready, closed;

    private ResidentBellReload(ServerLevel level, Responder resident, BlockPos depot, ResidentGuardDuty.Grant grant) {
        this.level = level;
        this.resident = resident;
        this.depot = depot.immutable();
        this.grant = grant;
    }

    /** First opening, after Phase 4 has cleared the order, assigned the resident and bound the bell. The place as for ResidentBellTrip. */
    static ResidentBellReload begin(ServerLevel level, Responder resident, BlockPos depot) {
        var reload = new ResidentBellReload(level, resident, depot, ResidentBellCheck.live(level, resident).grant());
        try {
            reload.start();
            return reload;
        } catch (RuntimeException failure) {
            reload.close();
            throw failure;
        }
    }

    private void start() {
        var data = resident.getPersistentData();
        require(left == null && leaving == null, "begun twice in one launch");
        require(Responder.enabled(), "responders are switched off, so they do not walk");
        require(!data.contains(GuardGoal.GUARD) && !data.contains(OWN), "the resident has a depot already");
        require(resident.getOffhandItem().isEmpty(), "the second hand is not empty");
        require(resident.getTarget() == null, "the resident has a target");
        require(depot.closerThan(grant.bell().pos(), 12) && !depot.closerToCenterThan(resident.position(), 6), "the depot is too far or too near");
        require(level.hasChunkAt(depot) && level.isEmptyBlock(depot)
                && level.getBlockState(depot.below()).isFaceSturdy(level, depot.below(), Direction.UP), "no free place for the depot");
        ammunition();
        require(round.getMaxStackSize() * 2 == STOCK, "stacks of " + round.getMaxStackSize());
        for (var slot : EquipmentSlot.values()) if (!hand(slot)) worn.put(slot, resident.getItemBySlot(slot).copy());

        placed = true;
        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(STOCK / 2));
        data.put(OWN, resident.getMainHandItem().saveOptional(level.registryAccess()));
        resident.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        var gun = GuardWeapon.of(resident).flatMap(weapon -> weapon.gun(resident)).orElse(null);
        require(gun != null && gun.ammo().equals(caliber) && gun.capacity() - gun.loaded() == NEEDED, "TaCZ counts another gun: " + gun);
        GuardGoal.assign(resident, barrel);
        guard();
        counts(STOCK, 0, LOW);
        log("begun");
    }

    /**
     * Once in every tick after begin, until it says yes. Then the rounds are in the hand and TaCZ has been reloading for some ticks, but has
     * not filled the gun. Phase 4 calls {@link #leave} in this tick.
     */
    boolean reloading() {
        require(left == null && !ready && !closed, "reloading at the wrong time");
        allowed();
        if (receipt == null) {
            if (count(resident.getOffhandItem()) == 0) {
                counts(STOCK, 0, LOW);
                return false;
            }
            receipt = receipts();
        }
        require(rounds() == LOW, "TaCZ filled the gun before the exit, the moment was missed");
        counts(LEFT, NEEDED, LOW);
        receipt();
        if (busy) deep++;
        if (deep < DEEP) return false;
        require(reloads == 1, reloads + " reloads begun");
        ready = true;
        log("reloading");
        return true;
    }

    /**
     * Holds the server until the client leaves, because TaCZ counts real time and would go on. Cleans nothing up.
     *
     * @param gone from Phase 4's client thread, through a volatile field: it has begun to leave and now only waits for the server
     */
    void leave(BooleanSupplier gone) {
        require(ready && !closed, "left at the wrong time");
        closed = true;
        leaving = this;
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!gone.getAsBoolean()) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
    }

    /** After the last tick and before the last save. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        var last = leaving;
        if (last == null || last.level.getServer() != event.getServer()) return;
        leaving = null;
        last.stopped();
    }

    private void stopped() {
        require(resident.isAlive() && !resident.isRemoved(), "the resident is gone");
        int hand = count(resident.getOffhandItem());
        // Before the first reopening it has to be an interrupted reload.
        require(left != null || hand == NEEDED, "TaCZ filled the gun before the exit, the moment was missed");
        counts(LEFT, hand, hand > 0 ? LOW : FULL);
        receipt();
        left = new Left(level, resident, grant, receipt, goal.duty().saved(), hand, setting, worn);
        log("saved");
    }

    /** After each opening, as soon as the resident is loaded and its grant is live again without a new binding. */
    static ResidentBellReload resume(ServerLevel level, Responder resident, BlockPos depot) {
        var reload = new ResidentBellReload(level, resident, depot, ResidentBellCheck.live(level, resident).grant());
        try {
            reload.goOn();
            return reload;
        } catch (RuntimeException failure) {
            reload.close();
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
        ammunition();
        receipt = left.receipt;
        counts(LEFT, left.hand, left.hand > 0 ? LOW : FULL);
        receipt();
        guard();
        require(goal.duty().saved().equals(left.saved), "another request than before leaving");
        log("resumed");
    }

    /**
     * Once in every tick after resume, until it says yes. Then the gun is full, TaCZ has finished, and the guard has patrolled for 200 ticks.
     * After the first time, Phase 4 calls {@link #leave} and opens the world once more. After the second, it calls {@link #close}.
     */
    boolean finished() {
        require(left != null && !ready && !closed, "finished at the wrong time");
        allowed();
        var step = goal.duty().step();
        require(step != Step.WALK && step != Step.COVER, "a second errand");
        int hand = count(resident.getOffhandItem());
        counts(LEFT, hand, hand > 0 ? LOW : FULL);
        require(hand == 0 || hand == NEEDED, "a part of the rounds is loaded");
        receipt();
        int wanted = left.hand > 0 ? 1 : 0;
        require(reloads <= wanted, reloads + " reloads begun");
        if (hand > 0 || busy || step != Step.PATROL) {
            calm = 0;
            return false;
        }
        if (calm++ == 0) {
            from = resident.position();
            walked = 0;
        }
        walked = Math.max(walked, resident.position().distanceTo(from));
        if (calm < CALM || walked < 3) return false;
        require(reloads == wanted, "loaded without a reload by TaCZ");
        ready = true;
        log("PASS after " + (wanted > 0 ? "reload" : "loaded") + " reloads=" + reloads);
        return true;
    }

    /** At the very end, or after a failure in any opening. After leave it does nothing. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        ResidentBellStop.end(resident);
        AfterfallConfig.ALPHA5_LOGISTICS.set(setting);
        // Before this, nothing was written.
        if (!placed) return;
        left = null;
        resident.goalSelector.removeAllGoals(each -> each instanceof GuardGoal);
        var data = resident.getPersistentData();
        data.remove(GuardGoal.GUARD);
        // Not through count, which could end the cleaning halfway. Anything else in that hand is not ours.
        if (round != null && ItemStack.isSameItemSameComponents(resident.getOffhandItem(), round)) resident.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        if (data.contains(OWN)) {
            resident.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.parseOptional(level.registryAccess(), data.getCompound(OWN)));
            data.remove(OWN);
        }
        if (barrel == null || level.getBlockEntity(depot) != barrel) return;
        barrel.clearContent();
        level.setBlockAndUpdate(depot, Blocks.AIR.defaultBlockState());
    }

    private void ammunition() {
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
    }

    private void guard() {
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
        // A few ticks, so that TaCZ has set its own state after loading.
        boolean now = resident.tickCount > 5 && IGunOperator.fromLivingEntity(resident).getSynReloadState().getStateType().isReloading();
        if (now && !busy) reloads++;
        busy = now;
    }

    /** Only this very kind of round counts, on every side. */
    private void counts(int stock, int hand, int gun) {
        int there = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) there += count(barrel.getItem(slot));
        require(there == stock && count(resident.getOffhandItem()) == hand && rounds() == gun, "expected barrel=" + stock + " hand=" + hand
                + " gun=" + gun);
        for (var slot : EquipmentSlot.values()) if (!hand(slot))
            require(ItemStack.matches(worn.get(slot), resident.getItemBySlot(slot)), "another item in " + slot);
    }

    /** The one record of the one collection, the same on both sides, and nothing promised again. */
    private void receipt() {
        var now = receipts();
        require(now.equals(receipt) && now.size() == 1 && now.getFirst().collected() && now.getFirst().count() == NEEDED
                && now.getFirst().ammo().equals(caliber) && now.getFirst().guard().equals(resident.getUUID()),
                "another record in the depot: " + now);
        if (goal != null) require(goal.duty().saved().equals(new Saved(null, now.getFirst().request(), false)),
                "another record in the resident: " + goal.duty().saved());
    }

    private List<GuardDepot.Entry> receipts() {
        return GuardGoal.ledger(barrel).save();
    }

    private int count(ItemStack stack) {
        require(stack.isEmpty() || ItemStack.isSameItemSameComponents(stack, round), "other rounds: " + stack + " " + stack.getComponentsPatch());
        return stack.getCount();
    }

    /** Magazine and chamber of the test's gun, or -1. */
    private int rounds() {
        var stack = resident.getMainHandItem();
        return stack.getItem() instanceof AbstractGunItem type && type.getGunId(stack).equals(GUN)
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static boolean hand(EquipmentSlot slot) {
        return slot == EquipmentSlot.MAINHAND || slot == EquipmentSlot.OFFHAND;
    }

    private String state() {
        int there = 0;
        if (barrel != null) for (int slot = 0; slot < barrel.getContainerSize(); slot++) there += barrel.getItem(slot).getCount();
        return "barrel=" + there + " hand=" + resident.getOffhandItem().getCount() + " gun=" + rounds();
    }

    private void require(boolean holds, String otherwise) {
        if (holds) return;
        var text = "AF5 bell reload FAILED " + otherwise + ", " + state() + ", tick " + since + ", step "
                + (goal == null ? null : goal.duty().step()) + ", reloads " + reloads + ", at " + resident.position();
        // Also in the log, in case the fixture keeps the exception to itself.
        LogUtils.getLogger().error(text);
        throw new IllegalStateException(text);
    }

    private void log(String text) {
        LogUtils.getLogger().info("AF5 bell reload {} {}", text, state());
    }
}
