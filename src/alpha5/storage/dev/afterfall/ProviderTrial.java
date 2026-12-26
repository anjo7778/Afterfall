package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

final class ProviderTrial {
    static void run(ServerLevel level, int pass, int tick) {
        var pos = new BlockPos(1032, -60, 1032);
        if (pass == 1 && tick == 60) {
            require(level.isEmptyBlock(pos), "occupied");
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
            var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
            var armory = new Armory(barrel, TrialMagazine.item, Items.ARROW, 12);
            var helmet = new ItemStack(Items.IRON_HELMET);
            helmet.setDamageValue(17);
            require(armory.depositEquipment(helmet) && helmet.isEmpty(), "deposit");
            var spare = new ItemStack(Items.IRON_HELMET);
            require(!armory.depositEquipment(spare) && spare.getCount() == 1, "occupied deposit");
            barrel.setItem(Armory.MAGAZINE, new ItemStack(TrialMagazine.item));
            barrel.setItem(Armory.SUPPLY, new ItemStack(Items.STICK, 3));
            require(armory.fill(5) == 0 && barrel.getItem(Armory.SUPPLY).getCount() == 3, "wrong type");
            var rounds = new ItemStack(Items.ARROW, 15);
            rounds.set(DataComponents.CUSTOM_NAME, Component.literal("Lot A"));
            barrel.setItem(Armory.SUPPLY, rounds);
            require(armory.fill(5) == 5 && rounds.getCount() == 10, "partial fill");
            rounds.set(DataComponents.CUSTOM_NAME, Component.literal("Lot B"));
            require(armory.fill(2) == 0 && rounds.getCount() == 10, "mixed lots");
            rounds.set(DataComponents.CUSTOM_NAME, Component.literal("Lot A"));
        }
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
        var copy = new BarrelBlockEntity(pos, barrel.getBlockState());
        copy.loadWithComponents(barrel.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
        int expected = pass == 2 && tick == 80 ? 12 : 5;
        verify(copy, expected);
        if (pass == 2 && tick == 60) {
            var armory = new Armory(barrel, TrialMagazine.item, Items.ARROW, 12);
            require(armory.fill(20) == 7 && armory.fill(1) == 0, "capacity");
            verify(barrel, 12);
        }
    }

    private static void verify(BarrelBlockEntity barrel, int expected) {
        var gear = barrel.getItem(Armory.EQUIPMENT);
        var shell = barrel.getItem(Armory.MAGAZINE);
        var stock = barrel.getItem(Armory.SUPPLY);
        require(gear.is(Items.IRON_HELMET) && gear.getDamageValue() == 17, "gear");
        require(shell.is(TrialMagazine.item) && shell.getCount() == 1, "magazine");
        var contents = shell.get(DataComponents.CONTAINER).stream().toList();
        require(contents.size() == 1 && contents.getFirst().getCount() == expected, "round count");
        require(stock.is(Items.ARROW) && stock.getCount() == 15 - expected
                && ItemStack.isSameItemSameComponents(stock, contents.getFirst())
                && stock.getHoverName().getString().equals("Lot A"), "stock");
        System.out.println("AF5 magazine=" + expected + " reserve=" + stock.getCount() + " helmetDamage=17");
    }
}
