package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_provenance")
public final class PickupCheck {
    private static void move(GameTestHelper h, AbstractContainerMenu menu, Player player,
                             Container from, ItemStack expected) {
        h.assertTrue(menu.stillValid(player) && menu.getCarried().isEmpty(), "Invalid menu before transfer");
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot.container != from || !ItemStack.matches(slot.getItem(), expected)) continue;
            menu.clicked(i, 0, ClickType.QUICK_MOVE, player);
            h.assertTrue(!slot.hasItem() && menu.getCarried().isEmpty(), "Transfer left items behind");
            return;
        }
        h.fail("Missing exact source stack");
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 35)
    public static void freshPickup(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(BlockPos.ZERO);
        var block = FridgeBlock.INSTANCE;
        level.setBlockAndUpdate(pos, block.defaultBlockState());
        block.setPlacedBy(level, pos, block.defaultBlockState(), null, new ItemStack(block));
        var store = (BarrelBlockEntity) level.getBlockEntity(pos);
        var player = h.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
        var inv = player.getInventory();
        var unknown = new ItemStack(Items.BEEF, 2);
        inv.setItem(0, unknown.copy());

        var cow = EntityType.COW.create(level);
        cow.setHealth(0);
        long birth = level.getGameTime();
        var params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, player.position())
                .withParameter(LootContextParams.THIS_ENTITY, cow)
                .withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().generic())
                .create(LootContextParamSets.ENTITY);
        var beef = level.getServer().reloadableRegistries().getLootTable(EntityType.COW.getDefaultLootTable())
                .getRandomItems(params, 71273L).stream().filter(s -> s.is(Items.BEEF)).findFirst().orElseThrow();
        var original = beef.copy();
        h.assertTrue(original.getCount() == 3 && FridgeAging.read(original).equals(
                new FridgeAging.Lot(0, ColdStorageExposure.start(birth))), "Unexpected fresh lot");

        var drop = new ItemEntity(level, player.getX(), player.getY(), player.getZ(), beef);
        h.assertTrue(level.addFreshEntity(drop), "Cannot spawn beef");
        drop.playerTouch(player);
        h.assertTrue(drop.isRemoved() && inv.countItem(Items.BEEF) == 5
                && ItemStack.matches(inv.getItem(0), unknown) && ItemStack.matches(inv.getItem(1), original),
                "Pickup lost, merged or changed beef");

        long[] deposit = new long[1];
        h.runAtTickTime(6, () -> {
            var menu = store.createMenu(1, inv, player);
            h.assertTrue(menu != null && store.isEmpty(), "Cannot open empty cabinet");
            deposit[0] = FridgeAging.sensor(store).tick();
            move(h, menu, player, inv, original);
            h.assertTrue(inv.countItem(Items.BEEF) == 2 && ItemStack.matches(inv.getItem(0), unknown)
                    && store.countItem(Items.BEEF) == 3 && ItemStack.matches(store.getItem(0), original),
                    "First deposit changed stack");
            menu.removed(player);
        });
        h.runAtTickTime(11, () -> {
            var menu = store.createMenu(2, inv, player);
            long before = deposit[0];
            long through = FridgeAging.sensor(store).tick();
            long gap = before - birth;
            long warm = through - before;
            var expected = original.copy();
            var lot = new FridgeAging.Lot(0, new ColdStorageExposure(birth, through, warm, gap));
            lot.write(expected);
            h.assertTrue(gap > 0 && warm == 5 && ItemStack.matches(store.getItem(0), expected),
                    "Unexpected exposure or stack components");
            var age = FridgeAging.read(store.getItem(0)).age();
            h.assertTrue(age.minimumAge() == gap + 4 * warm && age.maximumAge() == 4 * (gap + warm),
                    "Wrong accumulated age");
            move(h, menu, player, store, expected);
            h.assertTrue(store.isEmpty() && inv.countItem(Items.BEEF) == 5, "Withdrawal count changed");
            move(h, menu, player, inv, expected);
            menu.removed(player);
            h.assertTrue(inv.countItem(Items.BEEF) == 2 && ItemStack.matches(inv.getItem(0), unknown)
                    && store.countItem(Items.BEEF) == 3 && ItemStack.matches(store.getItem(0), expected)
                    && FridgeAging.read(store.getItem(0)).age().equals(age), "Return changed aged lot");
            LogUtils.getLogger().info("AF_PICKUP exact=3 gap={} warm={} min={} max={} unknown=unchanged",
                    gap, warm, age.minimumAge(), age.maximumAge());
            h.succeed();
        });
    }
}
