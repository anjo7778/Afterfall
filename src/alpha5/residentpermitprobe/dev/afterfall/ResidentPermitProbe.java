package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Place;
import dev.afterfall.GuardDuty.Step;
import dev.afterfall.ResidentBellDuty.Stay;
import dev.afterfall.SupplyPermit.Answer;
import dev.afterfall.SupplyPermit.DepotApproval;
import dev.afterfall.SupplyPermit.GunApproval;
import dev.afterfall.SupplyPermit.Permit;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/**
 * Test only. Phase 4's real grant and SupplyPermit together, with the real TaCZ. The approval of the barrel is withdrawn in front of it, so
 * nothing may be taken. Approved anew, the resident collects once. Phase 4 then revokes the grant in the middle of TaCZ's own reload, and
 * this only watches what becomes of that reload.
 *
 * <p>Nobody records approvals yet, so the ones for gun and barrel are made up here, once, for the grant that was live at the beginning. The
 * grant itself is always Phase 4's. For the test the resident holds a TaCZ gun with two rounds. Its own item comes back with {@link #close}.
 * Nothing fires, and nothing here moves a round.
 *
 * <p>All calls on the server thread and outside of goals, once in a launch of the game. The conditions of {@link ResidentBellCheck} apply.
 * Whatever is wrong is logged and thrown. close belongs into a finally.
 */
final class ResidentPermitProbe implements AutoCloseable {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final String OWN = "AfterfallPermitProbeHand";
    /** As in ResidentBellReload: two stacks of 60, and 1 + 1 rounds in a gun for 30 + 1. */
    private static final int STOCK = 120, LOW = 2, NEEDED = 29, LEFT = STOCK - NEEDED, FULL = LOW + NEEDED;
    /** Ticks without an approval, inside the reload before the revocation, after the reload has ended, and for everything. */
    private static final int VETO = 60, DEEP = 10, CALM = 100, LIMIT = 2000;

    private enum Phase { TO_DEPOT, VETOED, APPROVED, REVOKE_NOW, REVOKED, DONE }

    /** The made-up part. Written down once and never derived from an item, a place or an assignment afterwards. */
    private static final class Approvals {
        GunApproval gun;
        DepotApproval depot;
        final Set<UUID> settled = new HashSet<>();
    }

    /** Null outside of a probe, so that nobody has an approval then. */
    private static Approvals approvals;

    private final ServerLevel level;
    private final Responder resident;
    private final BlockPos depot;
    private final Stay stay;
    private final UUID barrelId = UUID.randomUUID();
    private final Map<EquipmentSlot, ItemStack> worn = new EnumMap<>(EquipmentSlot.class);
    private final boolean setting = AfterfallConfig.ALPHA5_LOGISTICS.get();
    private Phase phase = Phase.TO_DEPOT;
    private ItemStack round;
    private String caliber;
    private BarrelBlockEntity barrel;
    private Permit permit;
    private BellGuardGoal goal;
    private Stay last;
    private List<GuardDepot.Entry> promised, receipt;
    private int since, vetoed, deep, calm, reloads;
    private boolean placed, busy, closed;

    private ResidentPermitProbe(ServerLevel level, Responder resident, BlockPos depot, Stay stay) {
        this.level = level;
        this.resident = resident;
        this.depot = depot.immutable();
        this.stay = stay;
    }

    /**
     * After Phase 4 has cleared the order, assigned the resident and bound the bell.
     *
     * @param depot a free place on solid ground that the resident can walk to, at most 12 blocks from the bell and at least 6 from the
     *              resident. A barrel stands there until close.
     */
    static ResidentPermitProbe begin(ServerLevel level, Responder resident, BlockPos depot) {
        var probe = new ResidentPermitProbe(level, resident, depot, ResidentBellCheck.live(level, resident));
        try {
            probe.start();
            return probe;
        } catch (RuntimeException failure) {
            probe.close();
            throw failure;
        }
    }

    private void start() {
        var data = resident.getPersistentData();
        require(Responder.enabled(), "responders are switched off, so they do not walk");
        require(!data.contains(GuardGoal.GUARD) && !data.contains(OWN), "the resident has a depot already");
        require(resident.getOffhandItem().isEmpty(), "the second hand is not empty");
        require(resident.getTarget() == null, "the resident has a target");
        require(depot.closerThan(stay.grant().bell().pos(), 12) && !depot.closerToCenterThan(resident.position(), 6),
                "the depot is too far or too near");
        require(level.hasChunkAt(depot) && level.isEmptyBlock(depot)
                && level.getBlockState(depot.below()).isFaceSturdy(level, depot.below(), Direction.UP), "no free place for the depot");
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        require(round.getMaxStackSize() * 2 == STOCK, "stacks of " + round.getMaxStackSize());
        for (var slot : EquipmentSlot.values()) if (!hand(slot)) worn.put(slot, resident.getItemBySlot(slot).copy());
        // Refuses a second authority, so a second probe or another one in this launch ends here.
        SupplyPermit.connect(new Authority());

        placed = true;
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);
        barrel.getPersistentData().putUUID(SupplyPermit.STORE_ID, barrelId);
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(STOCK / 2));
        data.put(OWN, resident.getMainHandItem().saveOptional(level.registryAccess()));
        var gun = GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build();
        var gunId = GunId.mark(gun);
        resident.setItemSlot(EquipmentSlot.MAINHAND, gun);
        var known = GuardWeapon.of(resident).flatMap(weapon -> weapon.gun(resident)).orElse(null);
        require(known != null && known.ammo().equals(caliber) && known.capacity() - known.loaded() == NEEDED, "TaCZ counts another gun: " + known);
        GuardGoal.assign(resident, barrel);

        // Grant, gun, barrel and assignment are there. Each approval that is still missing has to be missed.
        var granted = granted(stay.grant());
        approvals = new Approvals();
        answers(Answer.NO_GUN_APPROVAL, "without approvals");
        approvals.gun = new GunApproval(UUID.randomUUID(), new SupplyPermit.Grant(UUID.randomUUID(), granted.home(), granted.founder(),
                granted.resident(), granted.bell()), gunId);
        answers(Answer.STALE_GUN_APPROVAL, "with a gun approved under another grant");
        approvals.gun = new GunApproval(UUID.randomUUID(), granted, gunId);
        answers(Answer.NO_DEPOT_APPROVAL, "without an approved barrel");
        approvals.depot = new DepotApproval(UUID.randomUUID(), granted, barrelId, level.dimension(), depot);
        answers(Answer.UNSETTLED, "without a word about transfers");
        approvals.settled.addAll(List.of(gunId, barrelId));
        guard();
        counts(STOCK, 0, LOW);
        log("begun");
    }

    /**
     * Once in every tick after begin, until it says yes. Then the rounds have left the barrel, TaCZ is reloading by itself and has not filled
     * the gun. Phase 4 revokes the grant in this very tick and calls {@link #revoked}.
     */
    boolean reloading() {
        tick();
        switch (phase) {
            case TO_DEPOT -> {
                allowed();
                counts(STOCK, 0, LOW);
                // It has arrived with the last step of this tick and would collect at the start of the next one.
                if (goal.duty().step() != Step.WALK || !goal.at(Place.DEPOT)) return false;
                promised = receipts();
                require(promised.size() == 1 && !promised.getFirst().collected() && promised.getFirst().count() == NEEDED
                        && promised.getFirst().guard().equals(resident.getUUID()), "no promise from the depot: " + promised);
                approvals.depot = null;
                phase = Phase.VETOED;
                vetoed();
            }
            case VETOED -> {
                vetoed();
                if (++vetoed < VETO) return false;
                log("vetoed at the depot");
                approvals.depot = new DepotApproval(UUID.randomUUID(), granted(stay.grant()), barrelId, level.dimension(), depot);
                require(SupplyPermit.check(permit) == Answer.CHANGED && !goal.canUse(), "the old permit lives on with a new approval");
                guard();
                require(promised.getFirst().request().equals(goal.duty().saved().request()), "another request after the new approval");
                phase = Phase.APPROVED;
                log("approved anew");
            }
            case APPROVED -> {
                allowed();
                if (receipt == null) {
                    if (count(resident.getOffhandItem()) == 0) {
                        counts(STOCK, 0, LOW);
                        return false;
                    }
                    receipt = receipts();
                }
                require(rounds() == LOW, "TaCZ filled the gun before the revocation, the moment was missed");
                counts(LEFT, NEEDED, LOW);
                receipt();
                if (busy) deep++;
                if (deep < DEEP) return false;
                require(busy && reloads == 1, "not in the one reload");
                last = ResidentBellCheck.live(level, resident);
                require(last.grant().equals(stay.grant()), "another grant than at the beginning");
                phase = Phase.REVOKE_NOW;
                log("reloading");
                return true;
            }
            default -> require(false, "reloading at the wrong time");
        }
        return false;
    }

    /** In the same tick, right after Phase 4's own revocation. The approvals stay, so only the grant can be the reason for every no. */
    void revoked() {
        require(phase == Phase.REVOKE_NOW && !closed, "revoked at the wrong time");
        ResidentBellCheck.revoked(level, last);
        require(SupplyPermit.check(permit) == Answer.NOT_GRANTED, "the permit outlives the grant: " + SupplyPermit.check(permit));
        require(!goal.canUse(), "the guard would go on");
        ResidentBellStop.end(resident);
        phase = Phase.REVOKED;
        over();
        // Nothing but the grant was ended. What TaCZ makes of its reload is watched and not decided here.
        require(reloadsNow(), "the revocation itself ended TaCZ's reload");
        counts(LEFT, NEEDED, LOW);
        log("revoked");
    }

    /**
     * Once in every tick after revoked, until it says yes. Then TaCZ's reload has ended by itself, finished or stopped, and nothing has
     * followed for 100 ticks. Phase 4 gives no order meanwhile.
     */
    boolean observed() {
        require(phase == Phase.REVOKED, "observed at the wrong time");
        tick();
        over();
        int hand = count(resident.getOffhandItem());
        require(hand == 0 || hand == NEEDED, "a part of the rounds is loaded");
        counts(LEFT, hand, hand > 0 ? LOW : FULL);
        require(reloads == 1, "another reload after the revocation");
        calm = busy ? 0 : calm + 1;
        if (calm < CALM) return false;
        phase = Phase.DONE;
        log("PASS reload=" + (hand == 0 ? "finished" : "stopped") + " reloads=" + reloads);
        return true;
    }

    /** At the end, or after any failure. Takes back the approvals and everything this has written. Grant and orders belong to Phase 4. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        ResidentBellStop.end(resident);
        AfterfallConfig.ALPHA5_LOGISTICS.set(setting);
        // Before this, nothing was written.
        if (!placed) return;
        approvals = null;
        resident.goalSelector.removeAllGoals(each -> each instanceof GuardGoal);
        var data = resident.getPersistentData();
        data.remove(GuardGoal.GUARD);
        // Anything else in that hand is not ours.
        if (ItemStack.isSameItemSameComponents(resident.getOffhandItem(), round)) resident.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        if (data.contains(OWN)) {
            resident.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.parseOptional(level.registryAccess(), data.getCompound(OWN)));
            data.remove(OWN);
        }
        if (barrel == null || level.getBlockEntity(depot) != barrel) return;
        barrel.clearContent();
        level.setBlockAndUpdate(depot, Blocks.AIR.defaultBlockState());
    }

    /** The grant from Phase 4 at every question, the rest from the made-up approvals. */
    private static final class Authority implements SupplyPermit.Authority {
        @Override public Optional<SupplyPermit.Grant> grant(ServerLevel level, Responder resident) {
            return ResidentBellDuty.begin(resident).map(now -> granted(now.grant()));
        }

        @Override public Optional<GunApproval> gun(ServerLevel level, SupplyPermit.Grant grant) {
            return approvals == null ? Optional.empty() : Optional.ofNullable(approvals.gun);
        }

        @Override public Optional<DepotApproval> depot(ServerLevel level, SupplyPermit.Grant grant) {
            return approvals == null ? Optional.empty() : Optional.ofNullable(approvals.depot);
        }

        @Override public boolean settled(ServerLevel level, UUID gunOrBarrel) {
            return approvals != null && approvals.settled.contains(gunOrBarrel);
        }
    }

    /** As in ResidentSupplyPermit. */
    private static SupplyPermit.Grant granted(ResidentGuardDuty.Grant grant) {
        return new SupplyPermit.Grant(grant.id(), grant.home(), grant.founder(), grant.member(), grant.bell().identity());
    }

    /** Both have to say yes before every step. BellGuardGoal is used as it is. */
    private void guard() {
        permit = SupplyPermit.begin(resident).orElse(null);
        require(permit != null, "no permit with all approvals: " + SupplyPermit.look(resident).answer());
        var asked = permit;
        goal = BellGuardGoal.begin(resident, stay.grant().bell().pos(), () -> ResidentBellDuty.check(stay) == BellDuty.Answer.ON_DUTY
                && SupplyPermit.check(asked) == Answer.ALLOWED).orElse(null);
        require(goal != null, "the guard is refused with grant and permit");
    }

    private void tick() {
        require(!closed, "called after close");
        since++;
        require(since < LIMIT, "stuck in " + phase);
        require(resident.isAlive() && level.getEntity(resident.getUUID()) == resident, "the resident is gone");
        require(level.getBlockEntity(depot) == barrel, "the depot has changed");
        boolean now = reloadsNow();
        if (now && !busy) reloads++;
        busy = now;
    }

    private void allowed() {
        require(goal.canUse(), "the guard may not go on: " + BellDuty.look(resident).answer() + ", " + SupplyPermit.look(resident).answer()
                + ", target " + resident.getTarget());
        require(!goal.duty().saved().held(), "guard and depot do not match");
    }

    /** The grant is live, and still nothing moves and nothing new is promised. */
    private void vetoed() {
        require(ResidentBellDuty.check(stay) == BellDuty.Answer.ON_DUTY, "the grant ended with the approval");
        require(SupplyPermit.check(permit) == Answer.NO_DEPOT_APPROVAL && !goal.canUse(), "goes on without an approved barrel");
        require(receipts().equals(promised), "the depot's record has changed");
        counts(STOCK, 0, LOW);
    }

    /** After the revocation: no grant, permit or guard from anywhere, and the original receipt on both sides. */
    private void over() {
        require(ResidentGuardDuty.liveBell(level, resident.getUUID()).isEmpty(), "a grant after the revocation");
        answers(Answer.NOT_GRANTED, "after the revocation");
        require(resident.goalSelector.getAvailableGoals().stream().noneMatch(each -> each.getGoal() instanceof BellGuardGoal),
                "the old guard is back");
        receipt();
    }

    private void answers(Answer wanted, String when) {
        var got = SupplyPermit.look(resident).answer();
        require(got == wanted && SupplyPermit.begin(resident).isEmpty(), when + ": expected " + wanted + " but got " + got);
    }

    private boolean reloadsNow() {
        return IGunOperator.fromLivingEntity(resident).getSynReloadState().getStateType().isReloading();
    }

    /** Only this very kind of round counts, on every side. The three numbers always add up to 122. */
    private void counts(int stock, int hand, int gun) {
        int there = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) there += count(barrel.getItem(slot));
        require(there == stock && count(resident.getOffhandItem()) == hand && rounds() == gun, "expected barrel=" + stock + " hand=" + hand
                + " gun=" + gun);
        for (var slot : EquipmentSlot.values()) if (!hand(slot))
            require(ItemStack.matches(worn.get(slot), resident.getItemBySlot(slot)), "another item in " + slot);
    }

    /** The one collection, under the request that was promised before the veto, and the same on both sides. */
    private void receipt() {
        var now = receipts();
        require(now.equals(receipt) && now.size() == 1 && now.getFirst().collected() && now.getFirst().count() == NEEDED
                && now.getFirst().ammo().equals(caliber) && now.getFirst().guard().equals(resident.getUUID())
                && now.getFirst().request().equals(promised.getFirst().request()), "another record in the depot: " + now);
        var saved = resident.getPersistentData().getCompound(GuardGoal.GUARD);
        require(saved.hasUUID("last") && saved.getUUID("last").equals(now.getFirst().request()) && !saved.contains("request")
                && !saved.getBoolean("held"), "another record in the resident: " + saved);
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
        var text = "AF5 bell permit FAILED " + otherwise + ", " + state() + ", tick " + since + ", " + phase + ", step "
                + (goal == null ? null : goal.duty().step()) + ", reloads " + reloads + ", at " + resident.position();
        // Also in the log, in case the fixture keeps the exception to itself.
        LogUtils.getLogger().error(text);
        throw new IllegalStateException(text);
    }

    private void log(String text) {
        LogUtils.getLogger().info("AF5 bell permit {} {}", text, state());
    }
}
