package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import dev.afterfall.GuardDuty.Step;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A guard with a gun that belongs to a player dies or turns into a zombie, during TaCZ's reload or on patrol after it. The gun
 * and every round, in it or loose, have to stay in the world exactly once. The gun is put into the guard's hand and marked
 * directly, as GuardHandover leaves it. The handover itself has its own check.
 *
 * <p>Runs alone, because it leaves the settings on. Needs a server at the normal tick rate, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardLossCheck {
    /** Ticks of patrol after the reload, and ticks afterwards. A dead guard's body and its TaCZ reload last 20 of those. */
    private static final int PATROL = 100, AFTER = 40;

    private enum When {
        DIED_RELOADING, DIED_ON_PATROL, TURNED_RELOADING, TURNED_ON_PATROL;

        boolean turns() { return this == TURNED_RELOADING || this == TURNED_ON_PATROL; }

        boolean reloading() { return this == DIED_RELOADING || this == TURNED_RELOADING; }
    }

    private final GameTestHelper helper;
    private final When when;
    private final ResourceLocation name;
    private final String caliber, label;
    private final BarrelBlockEntity barrel;
    private final Responder guard;
    private final GuardGoal goal;
    private final GuardWeapon weapon;
    private final int stock, needed;
    private boolean collected;
    private Vec3 from;
    private double moved;
    private int patrolled, calm;
    /** Where the guard was lost, or null before that. */
    private AABB place;

    private GuardLossCheck(GameTestHelper helper, When when) {
        this.helper = helper;
        this.when = when;
        name = plainGun(helper);
        label = "AF5 " + when;
        var ammo = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        barrel = scene(helper);
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stock = round.getMaxStackSize();
        barrel.setItem(0, round.copyWithCount(stock));

        guard = soldier(helper);
        var gun = GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build().copy();
        gun.set(DataComponents.CUSTOM_NAME, Component.literal(label));
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        guard.setDropChance(EquipmentSlot.MAINHAND, 2);
        goal = GuardGoal.assign(guard, barrel);
        weapon = GuardWeapon.of(guard).orElse(null);
        helper.assertTrue(weapon != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        var seen = weapon.gun(guard).orElseThrow();
        needed = seen.capacity() - seen.loaded();
        helper.assertTrue(seen.loaded() == 1 && seen.capacity() >= 10 && needed <= stock, name + " does not suit this test: " + seen);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardThatDiesWhileReloadingLeavesGunAndRounds(GameTestHelper helper) {
        helper.onEachTick(new GuardLossCheck(helper, When.DIED_RELOADING)::tick);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardThatDiesOnPatrolLeavesItsRefilledGun(GameTestHelper helper) {
        helper.onEachTick(new GuardLossCheck(helper, When.DIED_ON_PATROL)::tick);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardThatTurnsWhileReloadingLeavesGunAndRounds(GameTestHelper helper) {
        helper.onEachTick(new GuardLossCheck(helper, When.TURNED_RELOADING)::tick);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardThatTurnsOnPatrolLeavesItsRefilledGun(GameTestHelper helper) {
        helper.onEachTick(new GuardLossCheck(helper, When.TURNED_ON_PATROL)::tick);
    }

    /** Otherwise every infected guard would hand out a free sword. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aGuardThatTurnsKeepsNoIssuedSword(GameTestHelper helper) {
        var barrel = scene(helper);
        var guard = soldier(helper);
        GuardGoal.assign(guard, barrel);
        helper.assertTrue(!guard.getMainHandItem().isEmpty(), "no issued weapon");
        var place = guard.getBoundingBox().inflate(3);
        turn(helper, guard, place);
        var items = helper.getLevel().getEntitiesOfClass(ItemEntity.class, place);
        helper.assertTrue(items.isEmpty(), "issued weapon dropped: " + items);
        helper.succeed();
    }

    private void tick() {
        if (place != null) {
            settled();
            if (++calm < AFTER) return;
            System.out.println("AF5 guard loss " + when + " " + name + " guns=" + guns().size() + " loaded=" + loaded(guns().getFirst())
                    + " loose=" + loose() + " barrel=" + stock());
            near(ItemEntity.class).forEach(Entity::discard);
            helper.succeed();
            return;
        }
        int hand = guard.getOffhandItem().getCount();
        helper.assertTrue(guard.isAlive() && stock() + hand + loaded(guard.getMainHandItem()) == stock + 2, "before: " + state());
        if (hand > 0) collected = true;
        if (when.reloading()) {
            helper.assertTrue(!collected || hand > 0, "loaded before it could be lost: " + state());
            if (hand == 0 || !IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()) return;
            helper.assertTrue(hand == needed && loaded(guard.getMainHandItem()) == 2, "wrong collection: " + state());
        } else {
            if (!collected || hand > 0 || goal.duty().step() != Step.PATROL) return;
            if (from == null) from = guard.position();
            moved = Math.max(moved, guard.position().distanceTo(from));
            if (++patrolled < PATROL || moved < 3) return;
            helper.assertTrue(loaded(guard.getMainHandItem()) == needed + 2, "not refilled: " + state());
        }
        lose();
    }

    private void lose() {
        var receipt = GuardGoal.ledger(barrel).save();
        helper.assertTrue(receipt.size() == 1 && receipt.getFirst().collected() && receipt.getFirst().count() == needed,
                "wrong receipt: " + receipt);
        var gun = guard.getMainHandItem().copy();
        place = guard.getBoundingBox().inflate(3);
        if (when.turns()) {
            turn(helper, guard, place);
        } else {
            guard.kill();
            helper.assertTrue(guard.isDeadOrDying(), "not dead");
        }
        settled();
        helper.assertTrue(ItemStack.matches(guns().getFirst(), gun), when + ": gun changed from " + gun + " to " + guns().getFirst());
    }

    /** The guard is gone, so its hands have to be empty. Everything is in the barrel or on the ground, once. */
    private void settled() {
        helper.assertTrue(guns().size() == 1, when + ": guns on the ground: " + guns().size() + ", expected 1");
        int inGun = loaded(guns().getFirst());
        helper.assertTrue(stock() + loose() + inGun == stock + 2, when + ": " + (stock + 2) + " rounds became "
                + (stock() + loose() + inGun));
        helper.assertTrue(stock() == stock - needed && loose() == (when.reloading() ? needed : 0),
                when + ": rounds in the wrong place, " + state());
        helper.assertTrue(guard.getMainHandItem().isEmpty() && guard.getOffhandItem().isEmpty(), when + ": still in its hands");
        helper.assertTrue(GuardGoal.ledger(barrel).save().isEmpty(), when + ": the depot still waits for the guard");
    }

    /** The real infection, but its hour passes in one tick. The zombie goes at once, or it would disturb the other tests. */
    private static void turn(GameTestHelper helper, Responder guard, AABB place) {
        helper.assertTrue(Infection.expose(guard, Exposure.BITE, EquipmentSlot.HEAD, 0), "not infected");
        for (int i = 1; i < Infection.ONSET; i++) Infection.second(guard);
        helper.assertTrue(guard.isAlive() && Infection.remaining(guard) == 1, "wrong infection time");
        Infection.second(guard);
        var zombies = helper.getLevel().getEntitiesOfClass(Zombie.class, place);
        zombies.forEach(Entity::discard);
        helper.assertTrue(guard.isRemoved() && zombies.size() == 1, "did not turn once: " + zombies.size());
        helper.assertTrue(zombies.getFirst().getMainHandItem().isEmpty() && zombies.getFirst().getOffhandItem().isEmpty(),
                "the zombie holds something too");
    }

    private static BarrelBlockEntity scene(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.INFECTION,
                AfterfallConfig.ALPHA5_LOGISTICS)) setting.set(true);
        helper.assertTrue(Infection.enabled(), "another infection mod is loaded");
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.BELL);
        var depot = new BlockPos(7, 1, 7);
        helper.setBlock(depot, Blocks.BARREL);
        return (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(depot));
    }

    private static Responder soldier(GameTestHelper helper) {
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(new BlockPos(2, 1, 2)).getBottomCenter());
        guard.station(helper.absolutePos(new BlockPos(4, 1, 4)));
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        return guard;
    }

    private <T extends Entity> List<T> near(Class<T> type) {
        return helper.getLevel().getEntitiesOfClass(type, place);
    }

    /** By its name, so that no gun of another test counts. */
    private List<ItemStack> guns() {
        return near(ItemEntity.class).stream().map(ItemEntity::getItem)
                .filter(stack -> stack.getItem() instanceof AbstractGunItem && stack.getHoverName().getString().equals(label)).toList();
    }

    private int loose() {
        return near(ItemEntity.class).stream().map(ItemEntity::getItem).mapToInt(this::rounds).sum();
    }

    private int stock() {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += rounds(barrel.getItem(slot));
        return count;
    }

    private int rounds(ItemStack stack) {
        return weapon.ammo(stack).equals(caliber) ? stack.getCount() : 0;
    }

    private static int loaded(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : 0;
    }

    private String state() {
        return when + " " + name + " " + goal.duty().step() + ", barrel " + stock() + ", gun " + loaded(guard.getMainHandItem())
                + ", hand " + guard.getOffhandItem() + ", loose " + (place == null ? 0 : loose()) + ", moved " + moved
                + " at " + guard.position();
    }

    /** The same choice as TaczGuardGameTest: the first plain magazine-fed gun by name. */
    private static ResourceLocation plainGun(GameTestHelper helper) {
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
}
