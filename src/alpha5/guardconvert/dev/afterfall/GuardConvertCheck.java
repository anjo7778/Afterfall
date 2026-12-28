package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * A guard walks to its barrel, collects rounds for its real TaCZ gun by itself, and turns into a zombie before they are in
 * the gun. The rounds have to stay in the world exactly once. The infection is the real one, but its hour passes in one tick.
 *
 * <p>Runs alone, because it leaves the settings on. Needs a server at the normal tick rate, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardConvertCheck {
    /** Ticks in which the rounds must neither vanish nor appear again. */
    private static final int AFTER = 40;
    /** The guard whose zombie another mod refuses. That mod is imitated here. */
    private static Responder refused;
    private static int refusals;

    private enum When { COLLECTED, RELOADING, REFUSED }

    private final GameTestHelper helper;
    private final When when;
    private final ResourceLocation name;
    private final String caliber;
    private final BarrelBlockEntity barrel;
    private final Responder guard;
    private final GuardGoal goal;
    private final GuardWeapon weapon;
    private final int stock, needed;
    private List<GuardDepot.Entry> receipt;
    /** Where the guard turned, or null before that. */
    private AABB place;
    private int calm;

    private GuardConvertCheck(GameTestHelper helper, When when) {
        this.helper = helper;
        this.when = when;
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.INFECTION,
                AfterfallConfig.ALPHA5_LOGISTICS)) setting.set(true);
        helper.assertTrue(Infection.enabled(), "another infection mod is loaded");

        name = plainGun();
        var ammo = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        var bell = new BlockPos(4, 1, 4);
        var depot = new BlockPos(7, 1, 7);
        helper.setBlock(bell, Blocks.BELL);
        helper.setBlock(depot, Blocks.BARREL);
        barrel = (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(depot));
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stock = round.getMaxStackSize();
        barrel.setItem(0, round.copyWithCount(stock));

        guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(new BlockPos(2, 1, 2)).getBottomCenter());
        guard.station(helper.absolutePos(bell));
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build());
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        goal = GuardGoal.assign(guard, barrel);
        weapon = GuardWeapon.of(guard).orElse(null);
        helper.assertTrue(weapon != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        var gun = weapon.gun(guard).orElseThrow();
        needed = gun.capacity() - gun.loaded();
        helper.assertTrue(gun.loaded() == 1 && gun.capacity() >= 10 && needed <= stock, name + " does not suit this test: " + gun);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardThatTurnsAfterCollectingLeavesItsRounds(GameTestHelper helper) {
        helper.onEachTick(new GuardConvertCheck(helper, When.COLLECTED)::tick);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardThatTurnsWhileReloadingLeavesItsRounds(GameTestHelper helper) {
        helper.onEachTick(new GuardConvertCheck(helper, When.RELOADING)::tick);
    }

    /**
     * Another mod refuses the zombie. Today the guard is removed all the same, so its rounds have to drop. If a later change
     * keeps the guard instead, it has to keep its rounds and its receipt. Both are right, anything between is not.
     */
    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aRefusedZombieNeverCostsOrDoublesRounds(GameTestHelper helper) {
        helper.onEachTick(new GuardConvertCheck(helper, When.REFUSED)::tick);
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (refused == null || event.getEntity().getType() != EntityType.ZOMBIE
                || !event.getEntity().position().equals(refused.position())) return;
        refusals++;
        event.setCanceled(true);
    }

    private void tick() {
        if (place != null) {
            settled();
            if (++calm < AFTER) return;
            System.out.println("AF5 guard TaCZ turned " + when + " " + name + " dropped=" + dropped() + " barrel=" + stock()
                    + " guard=" + (guard.isRemoved() ? "removed" : "kept"));
            if (when == When.REFUSED) refused = null;
            guard.discard();
            near(ItemEntity.class).forEach(Entity::discard);
            helper.succeed();
            return;
        }
        int hand = guard.getOffhandItem().getCount();
        helper.assertTrue(guard.isAlive() && stock() + hand + gun() == stock + 2, "before turning: " + state());
        if (hand == 0) {
            helper.assertTrue(goal.duty().step() != Step.RETURN, "loaded before it could turn: " + state());
            return;
        }
        if (when == When.RELOADING
                && !IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()) return;
        turn();
    }

    private void turn() {
        receipt = GuardGoal.ledger(barrel).save();
        helper.assertTrue(guard.getOffhandItem().getCount() == needed && gun() == 2 && receipt.size() == 1
                && receipt.getFirst().collected() && receipt.getFirst().count() == needed, "wrong collection: " + receipt + ", " + state());
        helper.assertTrue(Infection.expose(guard, Exposure.BITE, EquipmentSlot.HEAD, 0), "not infected");
        for (int i = 1; i < Infection.ONSET; i++) Infection.second(guard);
        helper.assertTrue(guard.isAlive() && Infection.remaining(guard) == 1, "wrong infection time");
        place = guard.getBoundingBox().inflate(3);
        if (when == When.REFUSED) refused = guard;
        Infection.second(guard);

        // Out of the way before any check can fail, or the zombie would disturb the other tests.
        var zombies = near(Zombie.class);
        zombies.forEach(Entity::discard);
        if (when == When.REFUSED) {
            helper.assertTrue(refusals == 1 && zombies.isEmpty(), "zombie not refused once: " + refusals + ", " + zombies.size());
        } else {
            helper.assertTrue(guard.isRemoved() && zombies.size() == 1, "did not turn once: " + zombies.size() + ", " + state());
            helper.assertTrue(zombies.getFirst().getOffhandItem().isEmpty(), "the zombie has rounds too");
        }
        settled();
    }

    /** The two rounds in the gun are lost with it, as after a death. Everything else has to be somewhere exactly once. */
    private void settled() {
        if (guard.isRemoved()) {
            // The removed object's hand does not count, because nobody can get at it.
            helper.assertTrue(stock() + dropped() == stock, "turned: " + stock + " rounds became " + (stock() + dropped()));
            helper.assertTrue(dropped() == needed && guard.getOffhandItem().isEmpty(), "turned: " + state());
            helper.assertTrue(GuardGoal.ledger(barrel).save().isEmpty(), "the depot still waits for the guard");
            return;
        }
        helper.assertTrue(when == When.REFUSED && guard.isAlive(), "neither turned nor alive: " + state());
        helper.assertTrue(dropped() == 0 && stock() + guard.getOffhandItem().getCount() + gun() == stock + 2, "kept: " + state());
        helper.assertTrue(GuardGoal.ledger(barrel).save().equals(receipt)
                && goal.duty().saved().equals(new Saved(null, receipt.getFirst().request(), false)), "kept, but its receipt changed");
    }

    private <T extends Entity> List<T> near(Class<T> type) {
        return helper.getLevel().getEntitiesOfClass(type, place);
    }

    private int dropped() {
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

    private int gun() {
        var stack = guard.getMainHandItem();
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private String state() {
        return when + " " + name + " " + goal.duty().step() + ", barrel " + stock() + ", hand " + guard.getOffhandItem()
                + ", dropped " + (place == null ? 0 : dropped()) + " at " + guard.position();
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
}
