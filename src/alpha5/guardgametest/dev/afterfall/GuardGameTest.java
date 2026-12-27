package dev.afterfall;

import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Real soldiers, real routes and a real barrel, but a made-up gun: a crossbow that counts rounds and loads paper after 20
 * ticks. Nothing here shows how TaCZ behaves.
 */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardGameTest {
    private static final Set<Responder> GUARDS = Collections.newSetFromMap(new WeakHashMap<>());
    private static final int CAPACITY = 30;
    private static boolean outbreak, personnel, logistics;

    static {
        GuardWeapon.KNOWN.add(new TestGun());
    }

    private GuardGameTest() {}

    private static final class TestGun implements GuardWeapon {
        private final Map<Responder, Integer> ticks = new WeakHashMap<>();

        @Override public Optional<Gun> gun(Responder guard) {
            var stack = guard.getMainHandItem();
            return stack.is(Items.CROSSBOW) && data(stack).contains("TestLoaded")
                    ? Optional.of(new Gun("test:9mm", loaded(guard), CAPACITY)) : Optional.empty();
        }

        @Override public String ammo(ItemStack stack) {
            return stack.is(Items.PAPER) ? data(stack).getString("AmmoId") : "";
        }

        @Override public void reload(Responder guard) {
            if (ticks.merge(guard, 1, Integer::sum) < 20) return;
            ticks.remove(guard);
            int moved = Math.min(CAPACITY - loaded(guard), guard.getOffhandItem().getCount());
            guard.getOffhandItem().shrink(moved);
            guard.setItemSlot(EquipmentSlot.MAINHAND, crossbow(loaded(guard) + moved));
        }
    }

    // The settings are shared with tests that run at the same time, so they are on only while one of these guards ticks.

    @SubscribeEvent
    public static void before(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Responder guard) || !GUARDS.contains(guard)) return;
        outbreak = AfterfallConfig.ALPHA1_OUTBREAK.get();
        personnel = AfterfallConfig.PERSONNEL.get();
        logistics = AfterfallConfig.ALPHA5_LOGISTICS.get();
        settings(true, true, true);
    }

    @SubscribeEvent
    public static void after(EntityTickEvent.Post event) {
        if (event.getEntity() instanceof Responder guard && GUARDS.contains(guard)) settings(outbreak, personnel, logistics);
    }

    private static void settings(boolean alpha1, boolean staff, boolean alpha5) {
        AfterfallConfig.ALPHA1_OUTBREAK.set(alpha1);
        AfterfallConfig.PERSONNEL.set(staff);
        AfterfallConfig.ALPHA5_LOGISTICS.set(alpha5);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void aLowGuardIsSuppliedOnce(GameTestHelper helper) {
        var barrel = depot(helper, new BlockPos(4, 1, 4), rounds("test:9mm", 64));
        var guard = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 2), crossbow(5), barrel);
        total(helper, barrel, 69, guard);
        helper.succeedWhen(() -> {
            helper.assertTrue(loaded(guard.guard()) == CAPACITY && step(guard) == Step.PATROL, "still " + state(guard));
            helper.assertTrue(count(barrel) == 39 && guard.guard().getOffhandItem().isEmpty(), "wrong stock " + count(barrel));
            helper.assertTrue(guard.guard().getRestrictCenter().closerToCenterThan(guard.guard().position(), 6), "not at its post");
            guard.guard().discard();
        });
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void competingGuardsNeverShareRounds(GameTestHelper helper) {
        var barrel = depot(helper, new BlockPos(4, 1, 4), rounds("test:9mm", 25));
        var first = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 2), crossbow(5), barrel);
        var second = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 6), crossbow(5), barrel);
        total(helper, barrel, 35, first, second);
        later(helper, 400, () -> {
            int most = Math.max(loaded(first.guard()), loaded(second.guard()));
            helper.assertTrue(most == CAPACITY && loaded(first.guard()) + loaded(second.guard()) == 35 && count(barrel) == 0,
                    "first " + state(first) + ", second " + state(second));
        }, first, second);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void wrongAmmunitionStaysInTheDepot(GameTestHelper helper) {
        var barrel = depot(helper, new BlockPos(4, 1, 4), rounds("test:556", 64), new ItemStack(Items.PAPER, 64));
        var guard = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 2), crossbow(5), barrel);
        later(helper, 200, () -> untouched(helper, barrel, guard, 128, 5), guard);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void aWalledInDepotIsLeftAlone(GameTestHelper helper) {
        var barrel = depot(helper, new BlockPos(2, 1, 2), rounds("test:9mm", 64));
        for (int x = 6; x <= 8; x++) for (int z = 6; z <= 8; z++) for (int y = 1; y <= 2; y++)
            if (x != 7 || z != 7 || y != 1) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
        var guard = guard(helper, new BlockPos(2, 1, 2), new BlockPos(3, 1, 3), crossbow(5), barrel);
        later(helper, 200, () -> {
            untouched(helper, barrel, guard, 64, 5);
            helper.assertTrue(guard.goal().duty().saved().request() != null, "never tried");
            helper.assertTrue(GuardGoal.ledger(barrel).save().isEmpty(), "reservation kept");
        }, guard);
    }

    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void withoutAUsableGunTheGuardOnlyPatrols(GameTestHelper helper) {
        var barrel = depot(helper, new BlockPos(4, 1, 4), rounds("test:9mm", 64));
        var guard = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 2), new ItemStack(Items.IRON_SWORD), barrel);
        later(helper, 200, () -> {
            untouched(helper, barrel, guard, 64, 0);
            helper.assertTrue(guard.goal().duty().saved().equals(Saved.NEW) && step(guard) == Step.PATROL, "asked without a gun");
        }, guard);
    }

    /** The target is a pig without AI. It only has to be seen. */
    @GameTest(template = "dispatch", timeoutTicks = 600)
    @PrefixGameTestTemplate(false)
    public static void aThreatenedGuardHidesBeforeItCollects(GameTestHelper helper) {
        var bell = new BlockPos(3, 1, 1);
        var barrel = depot(helper, bell, rounds("test:9mm", 64));
        for (int z = 3; z <= 5; z++) for (int y = 1; y <= 2; y++) helper.setBlock(new BlockPos(5, y, z), Blocks.STONE);
        var threat = helper.spawnWithNoFreeWill(EntityType.PIG, 1, 1, 4);
        var guard = guard(helper, bell, new BlockPos(3, 1, 4), crossbow(5), barrel);
        guard.guard().setTarget(threat);
        total(helper, barrel, 69, guard);
        boolean[] hid = {false};
        helper.onEachTick(() -> {
            if (step(guard) != Step.COVER) return;
            helper.assertTrue(count(barrel) == 64, "collected before hiding");
            hid[0] = true;
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(hid[0] && loaded(guard.guard()) == CAPACITY, "hid=" + hid[0] + ", " + state(guard));
            guard.guard().discard();
            threat.discard();
        });
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void everyInterruptedWriteIsUndone(GameTestHelper helper) {
        var barrel = depot(helper, new BlockPos(4, 1, 4), rounds("test:9mm", 10), rounds("test:9mm", 54));
        var guard = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 2), crossbow(5), barrel);
        var goal = guard.goal();
        var request = UUID.randomUUID();
        helper.assertTrue(goal.reserve(request, null) == Answer.READY, "not reserved");
        var promised = GuardGoal.ledger(barrel).save();
        // Two stacks, the ledger and the hand.
        for (int write = 1; write <= 4; write++) {
            int[] left = {write};
            boolean interrupted = false;
            GuardGoal.afterWrite = () -> { if (--left[0] == 0) throw new IllegalStateException("interrupted"); };
            try {
                goal.collect(request, null);
            } catch (IllegalStateException expected) {
                interrupted = true;
            } finally {
                GuardGoal.afterWrite = () -> {};
            }
            helper.assertTrue(interrupted, "missed write " + write);
            helper.assertTrue(barrel.getItem(0).getCount() == 10 && barrel.getItem(1).getCount() == 54
                    && guard.guard().getOffhandItem().isEmpty(), "rounds moved at write " + write);
            helper.assertTrue(GuardGoal.ledger(barrel).save().equals(promised), "ledger changed at write " + write);
        }
        helper.assertTrue(goal.collect(request, null) == Answer.READY && count(barrel) == 39
                && guard.guard().getOffhandItem().getCount() == 25, "retry");
        helper.assertTrue(goal.collect(request, null) == Answer.HANDS_FULL, "hand filled twice");
        guard.guard().setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        helper.assertTrue(goal.collect(request, null) != Answer.READY && goal.reserve(request, null) == Answer.HELD
                && count(barrel) == 39, "served twice");
        guard.guard().discard();
        helper.succeed();
    }

    /** Real save data of the soldier and the barrel, each once older than the other. No process is stopped. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void anOlderSaveOfEitherSideIsHeld(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var barrel = depot(helper, new BlockPos(4, 1, 4), rounds("test:9mm", 64));
        var guard = guard(helper, new BlockPos(4, 1, 4), new BlockPos(2, 1, 2), crossbow(5), barrel);
        var goal = guard.goal();
        var request = UUID.randomUUID();
        goal.save(new Saved(request, null, false));
        helper.assertTrue(goal.reserve(request, null) == Answer.READY, "not reserved");
        var olderGuard = guard.guard().saveWithoutId(new CompoundTag()).copy();
        var olderBarrel = barrel.saveWithFullMetadata(registries).copy();
        helper.assertTrue(goal.collect(request, null) == Answer.READY, "not collected");
        goal.save(new Saved(null, request, false));
        var newerGuard = guard.guard().saveWithoutId(new CompoundTag()).copy();
        var newerBarrel = barrel.saveWithFullMetadata(registries).copy();
        guard.guard().discard();

        var before = loaded(helper, olderGuard);
        helper.assertTrue(before.goal().duty().saved().request().equals(request) && before.guard().getOffhandItem().isEmpty(),
                "older guard not restored");
        helper.assertTrue(before.goal().reserve(request, null) == Answer.HELD && count(barrel) == 39, "older guard served");

        var same = loaded(helper, newerGuard);
        helper.assertTrue(same.goal().duty().saved().equals(new Saved(null, request, false))
                && same.guard().getOffhandItem().getCount() == 25, "guard not restored");
        same.guard().setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        barrel.loadWithComponents(olderBarrel, registries);
        helper.assertTrue(count(barrel) == 64 && same.goal().reserve(UUID.randomUUID(), request) == Answer.HELD,
                "older depot served");
        barrel.loadWithComponents(newerBarrel, registries);
        helper.assertTrue(count(barrel) == 39 && same.goal().reserve(UUID.randomUUID(), request) == Answer.READY,
                "matching saves refused");
        helper.succeed();
    }

    private record Post(Responder guard, GuardGoal goal) {}

    /** Floor, bell, and the depot in the far corner. */
    private static BarrelBlockEntity depot(GameTestHelper helper, BlockPos bell, ItemStack... stock) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(bell, Blocks.BELL);
        var pos = new BlockPos(7, 1, 7);
        helper.setBlock(pos, Blocks.BARREL);
        var barrel = (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(pos));
        for (int slot = 0; slot < stock.length; slot++) barrel.setItem(slot, stock[slot]);
        return barrel;
    }

    private static Post guard(GameTestHelper helper, BlockPos bell, BlockPos pos, ItemStack gun, BarrelBlockEntity barrel) {
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(pos).getBottomCenter());
        guard.station(helper.absolutePos(bell));
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        GUARDS.add(guard);
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        return new Post(guard, GuardGoal.assign(guard, barrel));
    }

    private static Post loaded(GameTestHelper helper, CompoundTag tag) {
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.load(tag);
        return new Post(guard, GuardGoal.attach(guard));
    }

    private static void later(GameTestHelper helper, int ticks, Runnable check, Post... guards) {
        helper.runAfterDelay(ticks, () -> {
            check.run();
            for (var guard : List.of(guards)) guard.guard().discard();
            helper.succeed();
        });
    }

    private static void total(GameTestHelper helper, BarrelBlockEntity barrel, int expected, Post... guards) {
        helper.onEachTick(() -> {
            int sum = count(barrel);
            for (var guard : guards) {
                if (guard.guard().isRemoved()) return;
                sum += loaded(guard.guard()) + guard.guard().getOffhandItem().getCount();
            }
            helper.assertTrue(sum == expected, expected + " rounds became " + sum);
        });
    }

    private static void untouched(GameTestHelper helper, BarrelBlockEntity barrel, Post guard, int stock, int loaded) {
        helper.assertTrue(guard.guard().isAlive() && count(barrel) == stock && guard.guard().getOffhandItem().isEmpty()
                && loaded(guard.guard()) == loaded && !guard.goal().duty().saved().held(),
                "stock " + count(barrel) + ", " + state(guard));
    }

    private static Step step(Post guard) {
        return guard.goal().duty().step();
    }

    private static String state(Post guard) {
        return step(guard) + " loaded=" + loaded(guard.guard()) + " hand=" + guard.guard().getOffhandItem()
                + " at " + guard.guard().position();
    }

    private static int count(BarrelBlockEntity barrel) {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += barrel.getItem(slot).getCount();
        return count;
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    private static int loaded(Responder guard) {
        return data(guard.getMainHandItem()).getInt("TestLoaded");
    }

    private static ItemStack crossbow(int loaded) {
        var data = new CompoundTag();
        data.putInt("TestLoaded", loaded);
        var stack = new ItemStack(Items.CROSSBOW);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }

    private static ItemStack rounds(String caliber, int count) {
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        var stack = new ItemStack(Items.PAPER, count);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }
}
