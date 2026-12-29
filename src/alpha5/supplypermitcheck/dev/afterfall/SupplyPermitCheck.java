package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.SupplyPermit.Answer;
import dev.afterfall.SupplyPermit.DepotApproval;
import dev.afterfall.SupplyPermit.Grant;
import dev.afterfall.SupplyPermit.GunApproval;
import dev.afterfall.SupplyPermit.Permit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * SupplyPermit with a made-up authority, a soldier without a post, a crossbow as the gun and real barrels. Both are compared
 * right before and after every question, so whatever differs was changed by it. The waits run in real ticks, all the rest in one. No weapon
 * mod and no Phase 4 code.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class SupplyPermitCheck {
    private static final BlockPos DEPOT = new BlockPos(3, 1, 1), NEIGHBOR = new BlockPos(3, 1, 3), START = new BlockPos(1, 1, 1);
    private static final TicketType<ChunkPos> TICKET = TicketType.create("afterfall_supply_permit", Comparator.comparingLong(ChunkPos::toLong));
    /** In ticks, as GuardHold's. */
    private static final int WAIT = 40;

    private enum Stage { LOADING, WAITING, RENEWING, RENEWED, PERMANENT }

    /** Stands in for the settlement's own records. */
    private static final class MadeUp implements SupplyPermit.Authority {
        Grant grant;
        GunApproval gun;
        DepotApproval depot;
        final Set<UUID> settled = new HashSet<>();
        /** Instead of the grant, for a broken authority. */
        Supplier<Optional<Grant>> broken;

        @Override public Optional<Grant> grant(ServerLevel level, Responder resident) {
            return broken != null ? broken.get() : Optional.ofNullable(grant);
        }

        @Override public Optional<GunApproval> gun(ServerLevel level, Grant grant) { return Optional.ofNullable(gun); }

        @Override public Optional<DepotApproval> depot(ServerLevel level, Grant grant) { return Optional.ofNullable(depot); }

        @Override public boolean settled(ServerLevel level, UUID gunOrBarrel) { return settled.contains(gunOrBarrel); }
    }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final BlockPos place, neighbor;
    private final MadeUp founder = new MadeUp();
    private final UUID barrelId = UUID.randomUUID();
    private Responder resident;
    private BarrelBlockEntity barrel;
    private ItemStack gun;
    private UUID gunId;
    private int cases;
    private Stage stage = Stage.LOADING;
    private Permit waiting;
    private long until, replaced;

    private SupplyPermitCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
        place = helper.absolutePos(DEPOT);
        neighbor = helper.absolutePos(NEIGHBOR);
    }

    @GameTest(template = "dispatch", timeoutTicks = 3000)
    @PrefixGameTestTemplate(false)
    public static void onlyThreeApprovalsAllowAGunAndABarrel(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        // Nothing else runs in this build, so they stay on.
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        var check = new SupplyPermitCheck(helper);
        // A wait only ends with its surroundings loaded. The check loads them, SupplyPermit never does.
        var chunk = new ChunkPos(check.place);
        check.level.getChunkSource().addRegionTicket(TICKET, chunk, 4, chunk);
        helper.onEachTick(check::tick);
    }

    private void build() {
        barrel = place(place, barrelId);
        place(neighbor, UUID.randomUUID());
        resident = helper.spawn(Responder.Role.SOLDIER.type.get(), START);
        gun = new ItemStack(Items.CROSSBOW);
        gunId = GunId.mark(gun);
        hold(gun);
        resident.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        // Beside the barrel, with a gun and an assignment. None of that may count.
        assign(place, null, false);
    }

    /** One approval after the other. */
    private void missing() {
        look(Answer.NOT_CONNECTED, "without an authority");
        SupplyPermit.connect(founder);
        boolean second = true;
        try {
            SupplyPermit.connect(new MadeUp());
        } catch (IllegalStateException expected) {
            second = false;
        }
        helper.assertTrue(!second, "two authorities");
        look(Answer.NOT_GRANTED, "without a grant");
        founder.grant = grant();
        look(Answer.NO_GUN_APPROVAL, "with a grant only");
        founder.gun = new GunApproval(UUID.randomUUID(), founder.grant, gunId);
        look(Answer.NO_DEPOT_APPROVAL, "without an approved barrel");
        founder.depot = depot(founder.grant, barrelId, Level.OVERWORLD, place);
        look(Answer.UNSETTLED, "nobody knows of transfers");
        founder.settled.add(gunId);
        look(Answer.UNSETTLED, "nobody knows about the barrel");
        founder.settled.add(barrelId);
        look(Answer.ALLOWED, "all approved");
        founder.settled.remove(gunId);
        look(Answer.UNSETTLED, "nobody knows about the gun");
        founder.settled.add(gunId);
        founder.gun = null;
        look(Answer.NO_GUN_APPROVAL, "without an approved gun");
        founder.gun = new GunApproval(UUID.randomUUID(), founder.grant, gunId);

        founder.broken = () -> { throw new IllegalStateException("made-up failure"); };
        look(Answer.UNREADABLE, "the authority fails");
        founder.broken = () -> null;
        look(Answer.UNREADABLE, "no answer at all");
        founder.broken = () -> Optional.of(new Grant(UUID.randomUUID(), null, UUID.randomUUID(), resident.getUUID(), UUID.randomUUID()));
        look(Answer.UNREADABLE, "a grant without a home");
        founder.broken = () -> Optional.of(new Grant(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
        look(Answer.UNREADABLE, "a grant for somebody else");
        founder.broken = null;
        look(Answer.ALLOWED, "the authority works again");
    }

    /** Approvals of another grant, home, founder or bell do not carry over. */
    private void stale() {
        var permit = begin();
        var old = founder.grant;
        var gunBefore = founder.gun;
        var depotBefore = founder.depot;
        var other = UUID.randomUUID();
        for (var changed : List.of(new Grant(other, old.home(), old.founder(), old.resident(), old.bell()),
                new Grant(old.id(), other, old.founder(), old.resident(), old.bell()),
                new Grant(old.id(), old.home(), other, old.resident(), old.bell()),
                new Grant(old.id(), old.home(), old.founder(), old.resident(), other))) {
            founder.grant = changed;
            check(Answer.STALE_GUN_APPROVAL, permit, "both approvals from before, " + changed);
            founder.gun = new GunApproval(UUID.randomUUID(), changed, gunId);
            check(Answer.STALE_DEPOT_APPROVAL, permit, "the barrel's approval from before, " + changed);
            founder.gun = gunBefore;
        }
        founder.gun = new GunApproval(UUID.randomUUID(), founder.grant, gunId);
        founder.depot = depot(founder.grant, barrelId, Level.OVERWORLD, place);
        check(Answer.CHANGED, permit, "all approved anew");
        founder.grant = null;
        check(Answer.NOT_GRANTED, permit, "revoked");

        founder.grant = old;
        founder.gun = gunBefore;
        founder.depot = depotBefore;
        check(Answer.ALLOWED, permit, "the same approvals again");
        founder.gun = new GunApproval(UUID.randomUUID(), old, gunId);
        check(Answer.CHANGED, permit, "the same gun approved anew");
        founder.gun = gunBefore;
        founder.depot = depot(old, barrelId, Level.OVERWORLD, place);
        check(Answer.CHANGED, permit, "the same barrel approved anew");
        founder.depot = depotBefore;
    }

    private void guns() {
        var permit = begin();
        hold(new ItemStack(Items.CROSSBOW));
        check(Answer.OTHER_GUN, permit, "an equal gun without an ID");
        var second = new ItemStack(Items.CROSSBOW);
        GunId.mark(second);
        hold(second);
        check(Answer.OTHER_GUN, permit, "an equal gun with another ID");
        hold(ItemStack.EMPTY);
        check(Answer.OTHER_GUN, permit, "an empty hand");
        var used = gun.copy();
        used.setDamageValue(5);
        hold(used);
        check(Answer.ALLOWED, permit, "the same gun, used");
        hold(gun);
        resident.setItemSlot(EquipmentSlot.OFFHAND, gun.copy());
        check(Answer.UNSETTLED, permit, "the same gun twice");
        resident.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        check(Answer.ALLOWED, permit, "the approved gun again");
    }

    private void barrels() {
        var approved = founder.depot;
        founder.depot = depot(founder.grant, barrelId, Level.NETHER, place);
        look(Answer.DEPOT_NOT_LOADED, "a barrel in another dimension");
        var far = place.offset(4000, 0, 0);
        founder.depot = depot(founder.grant, barrelId, Level.OVERWORLD, far);
        look(Answer.DEPOT_NOT_LOADED, "a barrel in an unloaded chunk");
        helper.assertTrue(level.getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4) == null, "a question loaded a chunk");
        founder.depot = depot(founder.grant, barrelId, Level.OVERWORLD, neighbor);
        look(Answer.OTHER_BARREL, "the barrel next to it");
        // Everything else fits: the barrel really has this identity, and it counts as settled.
        barrel.getPersistentData().putUUID(SupplyPermit.STORE_ID, gunId);
        founder.depot = depot(founder.grant, gunId, Level.OVERWORLD, place);
        look(Answer.UNREADABLE, "one ID for gun and barrel");
        barrel.getPersistentData().putUUID(SupplyPermit.STORE_ID, barrelId);
        founder.depot = approved;

        var permit = begin();
        var saved = barrel.saveWithFullMetadata(level.registryAccess());
        barrel = place(place, null);
        check(Answer.OTHER_BARREL, permit, "replaced by a new barrel");
        barrel = place(place, UUID.randomUUID());
        check(Answer.OTHER_BARREL, permit, "replaced by a barrel with its own identity");
        level.setBlockEntity(BlockEntity.loadStatic(place, level.getBlockState(place), saved, level.registryAccess()));
        barrel = (BarrelBlockEntity) level.getBlockEntity(place);
        check(Answer.ALLOWED, permit, "the approved barrel, loaded from its saved data");
    }

    /** Receipts can only take a permit away. */
    private void transfers() {
        var permit = begin();
        var receipt = UUID.randomUUID();
        ledger(new GuardDepot.Entry(receipt, resident.getUUID(), "test:9mm", 25, true, 0));
        check(Answer.UNSETTLED, permit, "a receipt that only the barrel knows");
        assign(place, UUID.randomUUID(), false);
        check(Answer.UNSETTLED, permit, "two different receipts");
        assign(place, receipt, false);
        check(Answer.ALLOWED, permit, "the same receipt on both sides");
        founder.depot = null;
        look(Answer.NO_DEPOT_APPROVAL, "a matching receipt without an approval");
        founder.depot = permit.depot();
        assign(place, receipt, true);
        check(Answer.UNSETTLED, permit, "held");
        assign(neighbor, receipt, false);
        check(Answer.UNSETTLED, permit, "assigned to another barrel");
        ledger();
        assign(place, receipt, false);
        check(Answer.UNSETTLED, permit, "a receipt that only the resident knows");
        assign(place, null, false);
        block(Long.MAX_VALUE);
        check(Answer.UNSETTLED, permit, "blocked by GuardHold");
        raw(new CompoundTag());
        check(Answer.UNREADABLE, permit, "an empty entry");
        ledger();
        check(Answer.ALLOWED, permit, "an empty ledger again");
    }

    /** What GuardGoal reads as a default is no evidence here. */
    private void assignment() {
        var permit = begin();
        resident.getPersistentData().remove(GuardGoal.GUARD);
        check(Answer.NOT_ASSIGNED, permit, "without an assignment");
        resident.getPersistentData().putString(GuardGoal.GUARD, "text");
        check(Answer.UNREADABLE, permit, "an assignment that is a text");
        resident.getPersistentData().put(GuardGoal.GUARD, new CompoundTag());
        check(Answer.UNREADABLE, permit, "an empty assignment");
        badAssignment(permit, "no depot", tag -> tag.remove("depot"));
        badAssignment(permit, "a depot of another type", tag -> tag.putInt("depot", 1));
        badAssignment(permit, "no hold flag", tag -> tag.remove("held"));
        badAssignment(permit, "a hold flag of another type", tag -> tag.putInt("held", 0));
        badAssignment(permit, "a hold flag that is neither yes nor no", tag -> tag.putByte("held", (byte) 2));
        badAssignment(permit, "a receipt that is a text", tag -> tag.putString("last", UUID.randomUUID().toString()));
        badAssignment(permit, "a receipt that is too short", tag -> tag.putIntArray("last", new int[3]));
        badAssignment(permit, "a request that is a text", tag -> tag.putString("request", UUID.randomUUID().toString()));
        badAssignment(permit, "a request that is too short", tag -> tag.putIntArray("request", new int[3]));
        assign(place, null, false);
        check(Answer.ALLOWED, permit, "a complete assignment again");
    }

    private void badAssignment(Permit permit, String when, Consumer<CompoundTag> damage) {
        assign(place, null, false);
        damage.accept(resident.getPersistentData().getCompound(GuardGoal.GUARD));
        check(Answer.UNREADABLE, permit, when);
    }

    /** A guard on an ordinary errand must keep its permit. */
    private void requests() {
        var permit = begin();
        long now = level.getGameTime(), later = now + GuardDepot.RESERVED;
        UUID own = resident.getUUID(), other = UUID.randomUUID(), request = UUID.randomUUID(), receipt = UUID.randomUUID();
        assign(place, request, null, false);
        check(Answer.ALLOWED, permit, "a request that is not reserved yet");
        raw(entry(request, own, false, later));
        check(Answer.ALLOWED, permit, "the matching reservation");
        raw(entry(request, own, false, now));
        check(Answer.ALLOWED, permit, "the matching reservation, to be renewed");
        assign(place, request, receipt, false);
        raw(entry(receipt, own, true, 0), entry(request, own, false, later));
        check(Answer.ALLOWED, permit, "the matching reservation after an earlier collection");
        raw(entry(receipt, own, true, 0), entry(request, own, false, later), entry(UUID.randomUUID(), other, true, 0),
                entry(UUID.randomUUID(), other, false, later));
        check(Answer.ALLOWED, permit, "another guard at the same barrel");

        assign(place, request, null, false);
        raw(entry(request, other, false, later));
        check(Answer.UNSETTLED, permit, "a request that belongs to another guard");
        raw(entry(request, own, true, 0));
        check(Answer.UNSETTLED, permit, "a request that is collected already");
        assign(place, request, request, false);
        check(Answer.UNSETTLED, permit, "a request that is also the receipt");
        assign(place, request, null, false);
        raw(entry(UUID.randomUUID(), own, false, later));
        check(Answer.UNSETTLED, permit, "two different requests");
        assign(place, null, false);
        raw(entry(request, own, false, later));
        check(Answer.UNSETTLED, permit, "a reservation that the resident does not know");
        raw(entry(request, own, false, now));
        check(Answer.ALLOWED, permit, "the same, run out");
        assign(place, request, null, false);
        raw(entry(request, own, false, Long.MAX_VALUE));
        check(Answer.UNSETTLED, permit, "the matching request without an end");
        raw(entry(UUID.randomUUID(), other, false, Long.MAX_VALUE));
        check(Answer.UNSETTLED, permit, "another guard's reservation without an end");
        assign(place, null, false);
        ledger();
    }

    /** The saved list itself, before GuardDepot reads it. */
    private void damagedLedger() {
        var permit = begin();
        UUID own = resident.getUUID(), other = UUID.randomUUID(), request = UUID.randomUUID();
        long later = level.getGameTime() + GuardDepot.RESERVED;
        barrel.getPersistentData().putString(SupplyPermit.LEDGER, "text");
        check(Answer.UNREADABLE, permit, "a ledger that is a text");
        var texts = new ListTag();
        texts.add(StringTag.valueOf("text"));
        barrel.getPersistentData().put(SupplyPermit.LEDGER, texts);
        check(Answer.UNREADABLE, permit, "a ledger of texts");
        for (var key : List.of("request", "guard", "ammo", "count", "collected", "until")) {
            badEntry(permit, "no " + key, tag -> tag.remove(key));
            badEntry(permit, key + " of another type", tag -> tag.putDouble(key, 1));
        }
        badEntry(permit, "no rounds", tag -> tag.putInt("count", 0));
        badEntry(permit, "no caliber", tag -> tag.putString("ammo", ""));
        badEntry(permit, "a reservation without a time", tag -> tag.putLong("until", 0));
        badEntry(permit, "a receipt that runs out", tag -> tag.putBoolean("collected", true));
        raw(sized(entry(request, SupplyPermit.NOBODY, true, 0), 1 << 30));
        check(Answer.UNREADABLE, permit, "a receipt of nobody");

        // GuardDepot would keep the last of the first two, and the first receipt of the third.
        raw(entry(request, other, true, 0), entry(request, other, false, later));
        check(Answer.UNREADABLE, permit, "the same request twice");
        raw(entry(request, other, true, 0), entry(request, own, false, later));
        check(Answer.UNREADABLE, permit, "the same request for two guards");
        assign(place, request, false);
        raw(entry(request, own, true, 0), entry(UUID.randomUUID(), own, true, 0));
        check(Answer.UNREADABLE, permit, "two receipts, the first one matches");
        assign(place, request, null, false);
        raw(entry(request, own, false, later), entry(UUID.randomUUID(), own, false, later));
        check(Answer.UNREADABLE, permit, "two reservations, the first one matches");
        assign(place, null, false);
        raw(entry(request, other, true, 0), entry(UUID.randomUUID(), other, true, 0));
        check(Answer.UNREADABLE, permit, "two receipts of another guard");
        ledger();
        check(Answer.ALLOWED, permit, "a readable ledger again");
    }

    /** One stack for a guard, one fixed number for GuardHold. The smallest and largest valid counts are the controls. */
    private void counts() {
        var permit = begin();
        UUID own = resident.getUUID(), nobody = SupplyPermit.NOBODY, request = UUID.randomUUID();
        long now = level.getGameTime(), later = now + GuardDepot.RESERVED;
        badEntry(permit, "a negative count", tag -> tag.putInt("count", -1));
        badEntry(permit, "more than one stack", tag -> tag.putInt("count", 100));
        badEntry(permit, "a guard's reservation as large as a hold", tag -> tag.putInt("count", 1 << 30));
        assign(place, request, false);
        raw(sized(entry(request, own, true, 0), 100));
        check(Answer.UNREADABLE, permit, "a matching receipt for more than one stack");
        raw(sized(entry(request, own, true, 0), 99));
        check(Answer.ALLOWED, permit, "a matching receipt for the largest stack");
        assign(place, request, null, false);
        raw(sized(entry(request, own, false, later), 1));
        check(Answer.ALLOWED, permit, "a matching reservation for one round");
        raw(sized(entry(request, own, false, later), 99));
        check(Answer.ALLOWED, permit, "a matching reservation for the largest stack");

        assign(place, null, false);
        raw(sized(entry(request, nobody, false, later), 1));
        check(Answer.UNREADABLE, permit, "a running hold for one round");
        raw(sized(entry(request, nobody, false, now), 1));
        check(Answer.UNREADABLE, permit, "a hold for one round, run out");
        raw(sized(entry(request, nobody, false, Long.MAX_VALUE), 1));
        check(Answer.UNREADABLE, permit, "a hold for one round without an end");
        raw(sized(entry(request, nobody, false, now), (1 << 30) - 1));
        check(Answer.UNREADABLE, permit, "a hold just too small, run out");
        raw(sized(entry(request, nobody, false, now), (1 << 30) + 1));
        check(Answer.UNREADABLE, permit, "a hold just too large, run out");
        raw(sized(entry(request, nobody, false, now), 1 << 30));
        check(Answer.ALLOWED, permit, "a proper hold, run out");
        ledger();
    }

    private void badEntry(Permit permit, String when, Consumer<CompoundTag> damage) {
        // Another guard's, so that nothing but the damage can be the reason.
        var entry = entry(UUID.randomUUID(), UUID.randomUUID(), false, level.getGameTime() + GuardDepot.RESERVED);
        damage.accept(entry);
        raw(entry);
        check(Answer.UNREADABLE, permit, when);
    }

    /** A wait that ran out while nothing around was loaded. A second barrel with its own ID and evidence, in a chunk loaded alone. */
    private void unloadedSurroundings() {
        var permit = begin();
        var near = barrel;
        var farId = UUID.randomUUID();
        var pos = place.offset(0, 0, 4000);
        var chunk = new ChunkPos(pos);
        level.getChunkSource().addRegionTicket(TICKET, chunk, 0, chunk);
        try {
            level.getChunk(chunk.x, chunk.z);
            helper.assertTrue(!SupplyPermit.surroundingsLoaded(level, pos), "fixture: everything around is loaded");
            barrel = place(pos, farId);
            assign(pos, null, false);
            founder.depot = depot(founder.grant, barrelId, Level.OVERWORLD, pos);
            look(Answer.OTHER_BARREL, "the near barrel's ID at the far place");
            founder.depot = depot(founder.grant, farId, Level.OVERWORLD, pos);
            look(Answer.UNSETTLED, "the near barrel's evidence does not count for the far one");
            founder.settled.add(farId);
            look(Answer.ALLOWED, "a barrel in a chunk loaded alone");
            block(level.getGameTime());
            look(Answer.UNSETTLED, "a wait that ran out without its surroundings");
        } finally {
            // Also after a failure, and the ticket even if the barrel cannot be removed.
            barrel = near;
            founder.settled.remove(farId);
            founder.depot = permit.depot();
            assign(place, null, false);
            try {
                level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
            } finally {
                level.getChunkSource().removeRegionTicket(TICKET, chunk, 0, chunk);
            }
        }
        check(Answer.ALLOWED, permit, "the near barrel again");
    }

    /** One question for the count at every turning point. The ticks between are asked as well. */
    private void tick() {
        long now = level.getGameTime();
        if (stage != Stage.LOADING) {
            helper.assertTrue(now <= until, "fixture: a tick was missed in " + stage);
            helper.assertTrue(SupplyPermit.surroundingsLoaded(level, place), "fixture: surroundings lost in " + stage);
        }
        switch (stage) {
            case LOADING -> {
                if (!SupplyPermit.surroundingsLoaded(level, place)) return;
                build();
                missing();
                stale();
                guns();
                barrels();
                transfers();
                assignment();
                requests();
                damagedLedger();
                counts();
                unloadedSurroundings();
                waiting = begin();
                block(until = now + WAIT);
                stage = Stage.WAITING;
            }
            case WAITING -> {
                if (now < until) {
                    refused(now == until - 1, "one tick before the wait ends");
                    return;
                }
                check(Answer.ALLOWED, waiting, "in the tick in which the wait ends");
                block(until = now + WAIT);
                stage = Stage.RENEWING;
            }
            case RENEWING -> {
                refused(now == until - 1, "a second wait, one tick before it ends");
                if (now < until - 1) return;
                replaced = until;
                // As GuardHold does it.
                block(until = now + WAIT);
                stage = Stage.RENEWED;
            }
            case RENEWED -> {
                if (now < until) {
                    refused(now == replaced, "renewed, when the old wait would have ended");
                    return;
                }
                check(Answer.ALLOWED, waiting, "the renewed wait ends too");
                block(Long.MAX_VALUE);
                until = now + 2 * WAIT;
                stage = Stage.PERMANENT;
            }
            case PERMANENT -> {
                refused(now == until, "a dispute without an end");
                if (now < until) return;
                var entries = GuardGoal.ledger(barrel).save();
                helper.assertTrue(entries.size() == 1 && entries.getFirst().until() == Long.MAX_VALUE, "the dispute is gone, " + entries);
                ledger();
                end();
                LogUtils.getLogger().info("AF5 supply permit PASS cases={}", cases);
                level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(place), 4, new ChunkPos(place));
                helper.succeed();
            }
        }
    }

    private void refused(boolean counts, String when) {
        check(Answer.UNSETTLED, waiting, when);
        if (!counts) cases--;
    }

    private void end() {
        var permit = begin();
        AfterfallConfig.ALPHA5_LOGISTICS.set(false);
        try {
            check(Answer.SWITCHED_OFF, permit, "the setting off");
        } finally {
            AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        }
        resident.discard();
        check(Answer.NOT_HERE, permit, "gone");
    }

    private Permit begin() {
        var begun = SupplyPermit.begin(resident);
        helper.assertTrue(begun.isPresent(), "refused although all is approved, " + SupplyPermit.look(resident).answer());
        return begun.orElseThrow();
    }

    private void look(Answer wanted, String when) {
        ask(wanted, () -> SupplyPermit.look(resident).answer(), when);
        helper.assertTrue(SupplyPermit.begin(resident).isPresent() == (wanted == Answer.ALLOWED), when + ": wrong permit");
    }

    private void check(Answer wanted, Permit permit, String when) {
        ask(wanted, () -> SupplyPermit.check(permit), when);
    }

    private void ask(Answer wanted, Supplier<Answer> question, String when) {
        var before = saved();
        var got = question.get();
        helper.assertTrue(got == wanted, when + ": expected " + wanted + " but got " + got);
        helper.assertTrue(saved().equals(before), when + ": asking changed something");
        cases++;
    }

    private List<CompoundTag> saved() {
        // Minecraft creates this data on the first look at it, which would count as a change.
        resident.getPersistentData();
        barrel.getPersistentData();
        return List.of(resident.saveWithoutId(new CompoundTag()), barrel.saveWithFullMetadata(level.registryAccess()));
    }

    private void hold(ItemStack stack) {
        resident.setItemSlot(EquipmentSlot.MAINHAND, stack);
    }

    /** As GuardGoal saves it. */
    private void assign(BlockPos depot, UUID last, boolean held) {
        assign(depot, null, last, held);
    }

    private void assign(BlockPos depot, UUID request, UUID last, boolean held) {
        var tag = new CompoundTag();
        tag.putLong("depot", depot.asLong());
        if (request != null) tag.putUUID("request", request);
        if (last != null) tag.putUUID("last", last);
        tag.putBoolean("held", held);
        resident.getPersistentData().put(GuardGoal.GUARD, tag);
    }

    private void ledger(GuardDepot.Entry... entries) {
        GuardGoal.write(barrel, new GuardDepot(place.toShortString(), List.of(entries)));
    }

    /** As GuardHold blocks a barrel. */
    private void block(long until) {
        ledger(new GuardDepot.Entry(UUID.randomUUID(), SupplyPermit.NOBODY, "", 1 << 30, false, until));
    }

    /** Past GuardDepot, which would drop duplicates. */
    private void raw(CompoundTag... entries) {
        var list = new ListTag();
        list.addAll(List.of(entries));
        barrel.getPersistentData().put(SupplyPermit.LEDGER, list);
    }

    private static CompoundTag entry(UUID request, UUID guard, boolean collected, long until) {
        var tag = new CompoundTag();
        tag.putUUID("request", request);
        tag.putUUID("guard", guard);
        tag.putString("ammo", "test:9mm");
        tag.putInt("count", 25);
        tag.putBoolean("collected", collected);
        tag.putLong("until", until);
        return tag;
    }

    private static CompoundTag sized(CompoundTag entry, int count) {
        entry.putInt("count", count);
        return entry;
    }

    /** A new barrel, without an identity for null. */
    private BarrelBlockEntity place(BlockPos pos, UUID id) {
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        var placed = (BarrelBlockEntity) level.getBlockEntity(pos);
        if (id != null) placed.getPersistentData().putUUID(SupplyPermit.STORE_ID, id);
        return placed;
    }

    private Grant grant() {
        return new Grant(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), resident.getUUID(), UUID.randomUUID());
    }

    private static DepotApproval depot(Grant grant, UUID barrel, ResourceKey<Level> dimension, BlockPos pos) {
        return new DepotApproval(UUID.randomUUID(), grant, barrel, dimension, pos);
    }
}
