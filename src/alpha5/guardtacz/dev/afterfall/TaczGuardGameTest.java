package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.resource.pojo.data.gun.Bolt;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Whether TaCZ reloads a soldier's real gun from the offhand, and takes exactly the rounds it loads. */
@GameTestHolder(Afterfall.MOD_ID)
public final class TaczGuardGameTest {
    private TaczGuardGameTest() {}

    @GameTest(template = "dispatch", timeoutTicks = 500)
    @PrefixGameTestTemplate(false)
    public static void taczReloadsASoldiersGun(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        ResourceLocation found = null;
        for (var entry : TimelessAPI.getAllCommonGunIndex()) {
            var data = entry.getValue().getGunData();
            var stack = GunItemBuilder.create().setId(entry.getKey()).build();
            if (unscripted(entry.getValue()) && data.getBolt() == Bolt.CLOSED_BOLT && data.getAmmoAmount() >= 10
                    && stack.getItem() instanceof AbstractGunItem type && !type.useInventoryAmmo(stack)
                    && (found == null || entry.getKey().compareTo(found) < 0)) found = entry.getKey();
        }
        helper.assertTrue(found != null, "no plain gun");
        var name = found;
        var gun = GunItemBuilder.create().setId(name).setAmmoCount(1).setAmmoInBarrel(true).build();
        var caliber = TimelessAPI.getCommonGunIndex(name).orElseThrow().getGunData().getAmmoId();

        for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++)
            helper.setBlock(new BlockPos(x, 0, z), net.minecraft.world.level.block.Blocks.STONE);
        var guard = Responder.Role.SOLDIER.type.get().create(helper.getLevel());
        guard.moveTo(helper.absolutePos(new BlockPos(4, 1, 4)).getBottomCenter());
        guard.setNoAi(true);
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(caliber).setCount(9).build());
        helper.assertTrue(helper.getLevel().addFreshEntity(guard), "no guard");

        var weapon = GuardWeapon.of(guard).orElse(null);
        helper.assertTrue(weapon != null, "TaCZ does not count an NPC's rounds, or its adapter is missing: " + name);
        helper.assertTrue(weapon.ammo(guard.getOffhandItem()).equals(caliber.toString()), "caliber not recognized");
        int total = rounds(guard.getMainHandItem()) + guard.getOffhandItem().getCount();
        helper.onEachTick(() -> {
            if (!guard.isAlive()) return;
            weapon.reload(guard);
            int now = rounds(guard.getMainHandItem()) + guard.getOffhandItem().getCount();
            helper.assertTrue(now == total, name + ": " + total + " rounds became " + now);
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(guard.getOffhandItem().isEmpty() && rounds(guard.getMainHandItem()) == total,
                    name + " not reloaded, state " + com.tacz.guns.api.entity.IGunOperator.fromLivingEntity(guard)
                            .getSynReloadState().getStateType());
            System.out.println("AF5 guard TaCZ reload " + name + " total=" + total);
            guard.discard();
        });
    }

    /**
     * Calls TaCZ's public getScript by name. It returns a class from a library inside the TaCZ JAR, which the game loads but
     * the compiler does not see. If the call fails, the test fails, so a gun with a script never counts as plain.
     */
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
