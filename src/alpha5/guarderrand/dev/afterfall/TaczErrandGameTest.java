package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * One whole errand with a real TaCZ gun: patrol, walk to the barrel, collect once, TaCZ's own reload, back to the post.
 * The guard decides and walks by itself. Needs a server at the normal tick rate, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class TaczErrandGameTest {
    /** Ticks on patrol afterwards, in which a second errand would show. */
    private static final int CALM = 100;
    private static Responder active;
    private static boolean outbreak, personnel, logistics;

    private TaczErrandGameTest() {}

    // The settings are shared with tests that run at the same time, so they are on only while this guard ticks.

    @SubscribeEvent
    public static void before(EntityTickEvent.Pre event) {
        if (active == null || event.getEntity() != active) return;
        outbreak = AfterfallConfig.ALPHA1_OUTBREAK.get();
        personnel = AfterfallConfig.PERSONNEL.get();
        logistics = AfterfallConfig.ALPHA5_LOGISTICS.get();
        settings(true, true, true);
    }

    @SubscribeEvent
    public static void after(EntityTickEvent.Post event) {
        if (active != null && event.getEntity() == active) settings(outbreak, personnel, logistics);
    }

    private static void settings(boolean alpha1, boolean staff, boolean alpha5) {
        AfterfallConfig.ALPHA1_OUTBREAK.set(alpha1);
        AfterfallConfig.PERSONNEL.set(staff);
        AfterfallConfig.ALPHA5_LOGISTICS.set(alpha5);
    }

    /** What the guard did, noted once per tick. */
    private static final class Log {
        final List<Step> steps = new ArrayList<>(List.of(Step.PATROL));
        int collections, held, calm;
    }

    @GameTest(template = "dispatch", timeoutTicks = 1200)
    @PrefixGameTestTemplate(false)
    public static void aGuardSuppliesItsTaczGunOnce(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var name = plainGun(helper);
        var caliber = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();
        ResourceLocation other = null;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var ammo = entry.getValue().getGunData().getAmmoId();
            if (!ammo.equals(caliber) && TimelessAPI.getCommonAmmoIndex(ammo).isPresent()) other = ammo;
        }
        helper.assertTrue(other != null, "needs a second caliber");

        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        var bell = new BlockPos(4, 1, 4);
        var depot = new BlockPos(7, 1, 7);
        helper.setBlock(bell, Blocks.BELL);
        helper.setBlock(depot, Blocks.BARREL);
        var barrel = (BarrelBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(depot));
        // The wrong caliber comes first, so a guard that takes any TaCZ round would take this one.
        var wrong = AmmoItemBuilder.create().setId(other).setCount(5).build().copy();
        var round = AmmoItemBuilder.create().setId(caliber).setCount(1).build().copy();
        int stock = round.getMaxStackSize();
        barrel.setItem(0, wrong.copy());
        barrel.setItem(1, round.copyWithCount(stock));

        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(new BlockPos(2, 1, 2)).getBottomCenter());
        guard.station(helper.absolutePos(bell));
        guard.setItemSlot(EquipmentSlot.MAINHAND,
                GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build());
        active = guard;
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");
        var goal = GuardGoal.assign(guard, barrel);

        var weapon = GuardWeapon.of(guard).orElse(null);
        helper.assertTrue(weapon != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        var gun = weapon.gun(guard).orElseThrow();
        int needed = gun.capacity() - gun.loaded();
        helper.assertTrue(gun.loaded() == 1 && gun.capacity() >= 10 && needed <= stock && weapon.ammo(wrong).equals(other.toString()),
                name + " does not suit this test: " + gun + ", stack of " + stock);
        int total = stock + rounds(guard.getMainHandItem());

        var log = new Log();
        helper.onEachTick(() -> {
            if (guard.isRemoved()) return;
            int hand = guard.getOffhandItem().getCount();
            int now = count(weapon, barrel, caliber) + rounds(guard.getMainHandItem()) + hand;
            helper.assertTrue(now == total, name + ": " + total + " rounds became " + now);
            helper.assertTrue(ItemStack.matches(barrel.getItem(0), wrong), "wrong caliber touched: " + barrel.getItem(0));
            helper.assertTrue(guard.isAlive() && !goal.duty().saved().held(), "guard lost or held");
            if (hand > 0 && log.held == 0) log.collections++;
            log.held = hand;
            var step = goal.duty().step();
            if (log.steps.getLast() != step) log.steps.add(step);
            boolean done = step == Step.PATROL && log.collections > 0 && hand == 0;
            log.calm = done ? log.calm + 1 : 0;
        });
        helper.succeedWhen(() -> {
            var state = name + " " + log.steps + ", collected " + log.collections + " times, gun "
                    + weapon.gun(guard).orElse(null) + ", hand " + guard.getOffhandItem() + " at " + guard.position();
            helper.assertTrue(log.calm >= CALM, "errand not finished: " + state);
            helper.assertTrue(log.collections == 1
                    && log.steps.equals(List.of(Step.PATROL, Step.WALK, Step.RELOAD, Step.RETURN, Step.PATROL)), "wrong errand: " + state);
            helper.assertTrue(rounds(guard.getMainHandItem()) == gun.capacity() + 1
                    && count(weapon, barrel, caliber) == stock - needed, "wrong rounds: " + state);

            var receipts = GuardGoal.ledger(barrel).save();
            helper.assertTrue(receipts.size() == 1 && receipts.getFirst().collected() && receipts.getFirst().count() == needed
                    && receipts.getFirst().guard().equals(guard.getUUID())
                    && goal.duty().saved().equals(new Saved(null, receipts.getFirst().request(), false)), "wrong receipt: " + receipts);
            helper.assertTrue(guard.assignedTo(helper.absolutePos(bell))
                    && guard.getRestrictCenter().closerToCenterThan(guard.position(), 6), "not at its post: " + state);
            System.out.println("AF5 guard TaCZ errand " + name + " collected=" + needed + " total=" + total);
            guard.discard();
            active = null;
        });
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

    private static int count(GuardWeapon weapon, BarrelBlockEntity barrel, ResourceLocation caliber) {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            if (weapon.ammo(barrel.getItem(slot)).equals(caliber.toString())) count += barrel.getItem(slot).getCount();
        return count;
    }

    private static int rounds(ItemStack stack) {
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }
}
