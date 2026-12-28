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
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A guard with a real TaCZ gun is disturbed twice on one errand: on the way to the barrel, and while TaCZ is reloading. It
 * has to notice each husk itself, hide, go on with the same request, take one load only, then fight with a full gun and
 * patrol again.
 *
 * <p>The husks have no AI, so nobody hurts the guard. The first disappears once the guard is out of its sight or has hidden
 * for 3 seconds, the second has to be killed by the guard in its ordinary melee. Nobody shoots. Runs alone, because it
 * leaves the settings on. Needs {@link GuardReloadPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardThreatCheck {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_guard_threat", Comparator.comparingLong(ChunkPos::toLong));
    private static final ChunkPos CHUNK = new ChunkPos(420, 400);
    private static final BlockPos BELL = CHUNK.getBlockAt(5, -60, 5), DEPOT = CHUNK.getBlockAt(11, -60, 11);
    /**
     * Seen from the start and the barrel, but not from behind the wall. Inside the guard's area of 5 blocks, or its way back
     * to the post would get in the way of the fight.
     */
    private static final BlockPos THREAT = CHUNK.getBlockAt(9, -60, 4);
    private static final AABB AREA = new AABB(CHUNK.getMinBlockX(), -64, CHUNK.getMinBlockZ(),
            CHUNK.getMaxBlockX() + 1, -40, CHUNK.getMaxBlockZ() + 1);
    /** Ticks for one stage. */
    private static final int PATIENCE = 1200;
    /** Ticks of hiding after which the first husk disappears in any case. The guard itself gives up after 200 in total. */
    private static final int HIDDEN = 60;

    private enum Stage { LOADING, SETTING_OUT, UNNOTICED, HIDING, COLLECTING, RELOADING, UNNOTICED_AGAIN, FIGHTING, PATROLLING }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private Stage stage = Stage.LOADING;
    private int waited, hidden;

    private ResourceLocation name;
    private String caliber;
    private int stock, needed, capacity, total;
    private Responder guard;
    private GuardGoal goal;
    private BarrelBlockEntity barrel;
    private Husk husk;
    private UUID request;
    /** The barrel's record from the moment of collection. It must never change again. */
    private List<GuardDepot.Entry> receipt;
    /** Emptied at the collection, so that a second errand shows. */
    private final List<Step> steps = new ArrayList<>();
    private final Set<Integer> corners = new HashSet<>();

    private GuardThreatCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
    }

    @GameTest(template = "empty", timeoutTicks = 6000)
    @PrefixGameTestTemplate(false)
    public static void aThreatInterruptsTheErrandWithoutCostingRounds(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        var check = new GuardThreatCheck(helper);
        check.level.getChunkSource().addRegionTicket(TICKET, CHUNK, 2, CHUNK);
        helper.onEachTick(check::tick);
    }

    private void enter(Stage next) {
        stage = next;
        waited = 0;
    }

    private void tick() {
        if (++waited >= PATIENCE) helper.fail("stuck while " + stage + ", " + state());
        if (stage == Stage.LOADING) {
            if (!level.areEntitiesLoaded(CHUNK.toLong()) || !level.isPositionEntityTicking(BELL)) return;
            build();
            enter(Stage.SETTING_OUT);
            return;
        }
        var step = goal.duty().step();
        if (steps.isEmpty() || steps.getLast() != step) steps.add(step);
        conserved();
        if (receipt != null) once();

        switch (stage) {
            case SETTING_OUT -> {
                if (step != Step.WALK) return;
                spawn();
                enter(Stage.UNNOTICED);
            }
            case UNNOTICED -> {
                helper.assertTrue(hand() == 0, "collected before it noticed the threat, timing of this test: " + state());
                if (guard.getTarget() != husk) return;
                request = goal.duty().saved().request();
                helper.assertTrue(request != null && step == Step.WALK, "not on its way: " + state());
                reserved();
                enter(Stage.HIDING);
            }
            case HIDING -> {
                reserved();
                if (step != Step.COVER) return;
                // The guard stops at the edge of its hiding place and may still see the husk from there.
                if (++hidden < HIDDEN && guard.hasLineOfSight(husk)) return;
                husk.discard();
                enter(Stage.COLLECTING);
            }
            case COLLECTING -> {
                if (hand() == 0) {
                    reserved();
                    return;
                }
                receipt = GuardGoal.ledger(barrel).save();
                helper.assertTrue(receipt.size() == 1 && receipt.getFirst().collected()
                        && receipt.getFirst().request().equals(request) && receipt.getFirst().guard().equals(guard.getUUID())
                        && receipt.getFirst().count() == needed && hand() == needed, "wrong collection: " + receipt + ", " + state());
                helper.assertTrue(steps.contains(Step.COVER) && step == Step.RELOAD, "wrong way there: " + state());
                once();
                steps.clear();
                enter(Stage.RELOADING);
            }
            case RELOADING -> {
                helper.assertTrue(hand() == needed, "loaded before TaCZ reported a reload: " + state());
                if (!reloading()) return;
                spawn();
                enter(Stage.UNNOTICED_AGAIN);
            }
            case UNNOTICED_AGAIN -> {
                helper.assertTrue(hand() == needed && rounds(guard.getMainHandItem()) == 2 && reloading(),
                        "loaded before it noticed the threat, timing of this test: " + state());
                if (guard.getTarget() == husk) enter(Stage.FIGHTING);
            }
            case FIGHTING -> {
                // Only a full gun may end the hiding, so no blow falls before that.
                helper.assertTrue(husk.getHealth() == husk.getMaxHealth() || full(), "fought before it was loaded: " + state());
                if (husk.isAlive()) return;
                helper.assertTrue(husk.getLastHurtByMob() == guard, "somebody else killed the husk: " + state());
                helper.assertTrue(steps.contains(Step.COVER), "did not hide with rounds in its hand: " + state());
                enter(Stage.PATROLLING);
            }
            case PATROLLING -> patrolling(step);
            default -> throw new IllegalStateException(stage.toString());
        }
    }

    private void build() {
        name = plainGun();
        var ammo = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        level.setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(DEPOT, Blocks.BARREL.defaultBlockState());
        // The only cover. Its west side is out of the husk's sight and inside the guard's area.
        for (int z = 7; z <= 10; z++) for (int y = -60; y <= -59; y++)
            level.setBlockAndUpdate(CHUNK.getBlockAt(7, y, z), Blocks.STONE.defaultBlockState());
        barrel = (BarrelBlockEntity) level.getBlockEntity(DEPOT);
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        // Two full stacks, so that a second collection would find enough.
        int stack = round.getMaxStackSize();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stack));
        stock = 2 * stack;

        guard = Responder.Role.SOLDIER.type.get().create(level);
        // Far enough from the barrel for the guard's own search, which runs once a second.
        guard.moveTo(CHUNK.getBlockAt(3, -60, 3).getBottomCenter());
        guard.station(BELL);
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build());
        helper.assertTrue(level.addFreshEntity(guard), "no guard");
        goal = GuardGoal.assign(guard, barrel);
        helper.assertTrue(guard.onDuty(), "not on duty");

        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        helper.assertTrue(gun != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        capacity = gun.capacity();
        needed = capacity - gun.loaded();
        helper.assertTrue(gun.loaded() == 1 && capacity >= 10 && needed <= stack, name + " does not suit this test: " + gun);
        total = stock + rounds(guard.getMainHandItem());
    }

    /** Never given to the guard as a target. Husks do not burn in daylight. */
    private void spawn() {
        husk = EntityType.HUSK.create(level);
        husk.setNoAi(true);
        husk.setPersistenceRequired();
        husk.moveTo(THREAT.getBottomCenter());
        helper.assertTrue(level.addFreshEntity(husk), "no husk");
        helper.assertTrue(guard.hasLineOfSight(husk), "the husk is out of sight, fault of this test: " + state());
    }

    private void conserved() {
        int now = stock() + rounds(guard.getMainHandItem()) + hand();
        helper.assertTrue(now == total, total + " rounds became " + now + ": " + state());
        helper.assertTrue(guard.isAlive() && guard.getHealth() == guard.getMaxHealth() && !goal.duty().saved().held(),
                "guard lost, hurt or held: " + state());
        // A dead husk may leave its own drops.
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, AREA, item -> matches(item.getItem())).isEmpty(),
                "rounds on the ground: " + state());
    }

    /** Before the collection: nothing has moved, and it is still the first request. */
    private void reserved() {
        var entries = GuardGoal.ledger(barrel).save();
        helper.assertTrue(hand() == 0 && stock() == stock, "collected under threat: " + state());
        helper.assertTrue(entries.size() == 1 && !entries.getFirst().collected() && entries.getFirst().count() == needed
                && entries.getFirst().request().equals(request) && goal.duty().saved().equals(new Saved(request, null, false)),
                "another request or reservation: " + entries + ", " + goal.duty().saved() + ", " + state());
    }

    /** After the collection: one receipt, one debit, no second way to the barrel. */
    private void once() {
        helper.assertTrue(stock() == stock - needed && GuardGoal.ledger(barrel).save().equals(receipt),
                "barrel changed after the collection: " + GuardGoal.ledger(barrel).save() + ", " + state());
        helper.assertTrue(goal.duty().saved().equals(new Saved(null, request, false)), "another request: " + goal.duty().saved());
        helper.assertTrue(stage == Stage.COLLECTING || !steps.contains(Step.WALK), "second errand: " + state());
    }

    private void patrolling(Step step) {
        helper.assertTrue(full(), "left without a full gun: " + state());
        if (step != Step.PATROL) return;
        for (int corner = 0; corner < 4; corner++)
            if (BELL.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3).closerToCenterThan(guard.position(), 2)) corners.add(corner);
        if (corners.size() < 4) return;
        helper.assertTrue(guard.assignedTo(BELL) && guard.getRestrictCenter().equals(BELL), "lost its post: " + state());
        System.out.println("AF5 guard TaCZ threat " + name + " threats=2 collected=" + needed + " total=" + total + " corners=4");
        guard.discard();
        level.getChunkSource().removeRegionTicket(TICKET, CHUNK, 2, CHUNK);
        helper.succeed();
    }

    private boolean full() {
        return hand() == 0 && rounds(guard.getMainHandItem()) == capacity + 1;
    }

    private boolean reloading() {
        return IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading();
    }

    private int hand() {
        return guard.getOffhandItem().getCount();
    }

    private boolean matches(ItemStack stack) {
        return GuardWeapon.of(guard).filter(weapon -> weapon.ammo(stack).equals(caliber)).isPresent();
    }

    private int stock() {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            if (matches(barrel.getItem(slot))) count += barrel.getItem(slot).getCount();
        return count;
    }

    private String state() {
        return guard == null ? "no guard yet" : name + " " + stage + " " + steps + ", gun " + rounds(guard.getMainHandItem())
                + ", hand " + guard.getOffhandItem() + ", target " + guard.getTarget() + ", husk health "
                + (husk == null ? null : husk.getHealth()) + ", corners " + corners + " at " + guard.position();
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
