package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A guard on its own errand with a real TaCZ gun, in one chunk that really unloads and loads again: once right after the
 * guard has collected its rounds, once while TaCZ is reloading. Guard and barrel come back from saved data. The guard then
 * has to use the rounds in its hand, take nothing more, walk back and patrol all four corners.
 *
 * <p>The barrel is far enough from the bell that a guard which stays there cannot pass. Runs alone, because it leaves the
 * settings on. Needs {@link GuardReloadPace}, because TaCZ counts milliseconds and an unload needs spare time in a tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardReloadCheck {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_reload", Comparator.comparingLong(ChunkPos::toLong));
    /** Far from the spawn point. Not a forced chunk, because TestBatchChunks would keep its surroundings loaded. */
    private static final ChunkPos CHUNK = new ChunkPos(400, 400);
    private static final BlockPos BELL = CHUNK.getBlockAt(5, -60, 5), DEPOT = CHUNK.getBlockAt(11, -60, 11);
    private static final AABB AREA = new AABB(CHUNK.getMinBlockX(), -64, CHUNK.getMinBlockZ(),
            CHUNK.getMaxBlockX() + 1, -40, CHUNK.getMaxBlockZ() + 1);
    /** Ticks for one stage. Four corners take the longest. */
    private static final int PATIENCE = 1200;
    private static final int LOADS = 2;

    private enum Stage { LOADING, ACTING, UNLOADING, RETURNING }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private Stage stage = Stage.LOADING;
    private int waited, loads;

    private ResourceLocation name;
    private String caliber;
    private int stock, needed, capacity, total;
    private UUID id;
    private Responder guard;
    private GuardGoal goal;
    private BarrelBlockEntity barrel;
    /** The barrel's record from the moment of collection. It must never change again. */
    private List<GuardDepot.Entry> receipt;
    private final List<Step> steps = new ArrayList<>();
    private final Set<Integer> corners = new HashSet<>();

    private GuardReloadCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
    }

    @GameTest(template = "empty", timeoutTicks = 3600)
    @PrefixGameTestTemplate(false)
    public static void aGuardFinishesItsErrandAfterUnloading(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        var check = new GuardReloadCheck(helper);
        check.hold();
        helper.onEachTick(check::tick);
    }

    private void hold() {
        level.getChunkSource().addRegionTicket(TICKET, CHUNK, 2, CHUNK);
    }

    private void enter(Stage next) {
        if (next == Stage.UNLOADING) level.getChunkSource().removeRegionTicket(TICKET, CHUNK, 2, CHUNK);
        stage = next;
        waited = 0;
    }

    private void tick() {
        if (++waited >= PATIENCE) helper.fail("stuck while " + stage + ", " + chunk() + ", " + state());
        switch (stage) {
            case LOADING -> {
                if (!level.areEntitiesLoaded(CHUNK.toLong()) || !level.isPositionEntityTicking(BELL)) return;
                build();
                enter(Stage.ACTING);
            }
            case ACTING -> act();
            case UNLOADING -> {
                if (!unloaded()) return;
                // Otherwise the save would not show an interrupted reload.
                helper.assertTrue(guard.getOffhandItem().getCount() == needed && rounds(guard.getMainHandItem()) == 2,
                        "saved too late: " + state());
                hold();
                level.getChunk(CHUNK.x, CHUNK.z);
                enter(Stage.RETURNING);
            }
            case RETURNING -> {
                // The barrel is back with its chunk, the guard follows some ticks later.
                if (!(level.getEntity(id) instanceof Responder back)) return;
                returned(back);
                enter(Stage.ACTING);
            }
        }
    }

    private void build() {
        name = plainGun();
        var ammo = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        level.setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(DEPOT, Blocks.BARREL.defaultBlockState());
        barrel = barrel();
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        // Two full stacks, so that a second collection would find enough.
        int stack = round.getMaxStackSize();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stack));
        stock = 2 * stack;

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(BELL.offset(0, 0, 2).getBottomCenter());
        guard.station(BELL);
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build());
        id = guard.getUUID();
        helper.assertTrue(level.addFreshEntity(guard), "no guard");
        goal = GuardGoal.assign(guard, barrel);
        helper.assertTrue(guard.onDuty(), "not on duty");

        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        helper.assertTrue(gun != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        capacity = gun.capacity();
        needed = capacity - gun.loaded();
        helper.assertTrue(gun.loaded() == 1 && capacity >= 10 && needed <= stack, name + " does not suit this test: " + gun);
        total = stock + rounds(guard.getMainHandItem());
        steps.add(Step.PATROL);
    }

    private void act() {
        var step = goal.duty().step();
        if (steps.getLast() != step) steps.add(step);
        int hand = guard.getOffhandItem().getCount();
        int now = stock() + rounds(guard.getMainHandItem()) + hand;
        helper.assertTrue(now == total, total + " rounds became " + now + ": " + state());
        helper.assertTrue(guard.isAlive() && !goal.duty().saved().held(), "guard lost or held: " + state());
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, AREA).isEmpty(), "items on the ground: " + state());

        if (receipt == null) {
            if (hand == 0) return;
            receipt = GuardGoal.ledger(barrel).save();
            helper.assertTrue(receipt.size() == 1 && receipt.getFirst().collected() && receipt.getFirst().guard().equals(id)
                    && receipt.getFirst().count() == needed && hand == needed, "wrong collection: " + receipt + ", " + state());
            helper.assertTrue(steps.equals(List.of(Step.PATROL, Step.WALK, Step.RELOAD)), "wrong way there: " + state());
            // Return has to be a real walk. Otherwise the end of this test would prove nothing.
            helper.assertTrue(!near(BELL, 6), "collected too close to the bell: " + state());
            once();
            enter(Stage.UNLOADING);
            return;
        }
        once();

        if (loads < LOADS) {
            helper.assertTrue(hand == needed, "loaded before TaCZ reported a reload: " + state());
            // A few ticks, so that TaCZ has replaced any state from before the save.
            if (guard.tickCount > 5
                    && IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()) enter(Stage.UNLOADING);
            return;
        }
        if (step == Step.RETURN || steps.size() > 2 && step == Step.PATROL) finished();
    }

    /** After the collection: one receipt, one debit, no second way to the barrel. */
    private void once() {
        helper.assertTrue(stock() == stock - needed && GuardGoal.ledger(barrel).save().equals(receipt),
                "barrel changed after the collection: " + GuardGoal.ledger(barrel).save() + ", " + state());
        helper.assertTrue(goal.duty().saved().equals(new Saved(null, receipt.getFirst().request(), false)),
                "another request: " + goal.duty().saved());
        helper.assertTrue(loads == 0 || !steps.contains(Step.WALK) && !steps.contains(Step.COVER), "second errand: " + state());
    }

    /** The old objects are gone for good, so whatever comes back was read from saved data. */
    private boolean unloaded() {
        return level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) == null && barrel.isRemoved()
                && guard.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK;
    }

    /** Each condition of an unload by itself, and how late the server is. A late server never finishes an unload. */
    private String chunk() {
        return "chunk loaded " + (level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) != null)
                + ", barrel removed " + (barrel != null && barrel.isRemoved())
                + ", guard removed " + (guard == null ? null : guard.getRemovalReason())
                + ", ms to the next tick " + (level.getServer().getNextTickTime() - Util.getNanos()) / 1_000_000;
    }

    private void returned(Responder back) {
        var oldGuard = guard;
        var oldBarrel = barrel;
        loads++;
        guard = back;
        barrel = barrel();
        // GuardTrial has to restore the assignment itself. The test does not attach it.
        var goals = guard.goalSelector.getAvailableGoals().stream().map(wrapped -> wrapped.getGoal())
                .filter(found -> found instanceof GuardGoal).toList();
        helper.assertTrue(goals.size() == 1, "load " + loads + ": " + goals.size() + " assignments");
        goal = (GuardGoal) goals.getFirst();
        steps.clear();
        steps.add(Step.PATROL);

        helper.assertTrue(guard != oldGuard && barrel != oldBarrel, "load " + loads + ": the same objects");
        helper.assertTrue(level.getEntitiesOfClass(Responder.class, AREA).size() == 1, "load " + loads + ": extra guards");
        helper.assertTrue(ItemStack.matches(guard.getOffhandItem(), oldGuard.getOffhandItem())
                && rounds(guard.getMainHandItem()) == rounds(oldGuard.getMainHandItem()), "load " + loads + ": " + state());
        helper.assertTrue(guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL), "load " + loads + ": lost its post");
        once();
    }

    /** From the way back on. The step alone would not show an arrival, because a guard also gives up on a blocked way. */
    private void finished() {
        helper.assertTrue(guard.getOffhandItem().isEmpty() && rounds(guard.getMainHandItem()) == capacity + 1,
                "left without a full gun: " + state());
        if (goal.duty().step() == Step.RETURN) return;
        helper.assertTrue(steps.equals(List.of(Step.PATROL, Step.RELOAD, Step.RETURN, Step.PATROL)), "wrong errand: " + state());
        if (corners.isEmpty()) {
            helper.assertTrue(near(BELL, 3.5), "gave up on the way back: " + state());
            corners.add(-1);
            waited = 0;
        }
        for (int corner = 0; corner < 4; corner++)
            if (near(BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3), 2)) corners.add(corner);
        if (corners.size() < 5) return;
        System.out.println("AF5 guard TaCZ unload " + name + " loads=" + loads + " collected=" + needed + " total=" + total
                + " corners=4");
        guard.discard();
        level.getChunkSource().removeRegionTicket(TICKET, CHUNK, 2, CHUNK);
        helper.succeed();
    }

    private boolean near(BlockPos pos, double distance) {
        return pos.closerToCenterThan(guard.position(), distance);
    }

    private BarrelBlockEntity barrel() {
        if (level.getBlockEntity(DEPOT) instanceof BarrelBlockEntity found) return found;
        throw new IllegalStateException("no barrel");
    }

    private int stock() {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) {
            var stack = barrel.getItem(slot);
            if (GuardWeapon.of(guard).filter(weapon -> weapon.ammo(stack).equals(caliber)).isPresent()) count += stack.getCount();
        }
        return count;
    }

    private String state() {
        return guard == null ? "no guard yet" : name + " load " + loads + " " + steps + ", gun " + rounds(guard.getMainHandItem())
                + ", hand " + guard.getOffhandItem() + ", corners " + corners + " at " + guard.position();
    }

    /** The same choice as TaczGuardGameTest: the first plain magazine-fed gun by name. */
    private ResourceLocation plainGun() {
        ResourceLocation found = null;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var data = entry.getValue().getGunData();
            var stack = GunItemBuilder.create().setId(entry.getKey()).build();
            if (unscripted(entry.getValue()) && data.getBolt() == Bolt.CLOSED_BOLT && data.getAmmoAmount() >= 10
                    && stack.getItem() instanceof AbstractGunItem type && !type.useInventoryAmmo(stack)
                    && (found == null || entry.getKey().compareTo(found) < 0)) found = entry.getKey();
        }
        helper.assertTrue(found != null, "no plain gun");
        return found;
    }

    /** By name, because the compiler does not see the library class it returns. A failed call fails the test. */
    private static boolean unscripted(Object index) {
        try {
            return index.getClass().getMethod("getScript").invoke(index) == null;
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IllegalStateException("cannot tell whether this gun has a script", failure);
        }
    }

    private static int rounds(ItemStack stack) {
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }
}
