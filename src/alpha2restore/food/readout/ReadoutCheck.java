package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_readout")
public final class ReadoutCheck {
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void readout(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(BlockPos.ZERO);
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        var store = (BarrelBlockEntity) level.getBlockEntity(pos);
        h.assertTrue(FridgeReadout.summary(store) == null, "Ordinary barrel should be silent");
        h.runAtTickTime(4, () -> {
            long now = level.getGameTime();
            new FridgeAging.Sensor(now, 40).save(store);
            expect(h, store, "Fridge 4.0 \u00b0C \u00b7 Cold | Empty");
            new FridgeAging.Sensor(now, 46).save(store);
            var fresh = new ItemStack(Items.BEEF, 3);
            FridgeAging.enroll(fresh, 40, now);
            store.setItem(0, fresh);
            var expired = new ItemStack(Items.BEEF, 2);
            FridgeAging.enroll(expired, 500, now);
            store.setItem(1, expired);
            var unknown = new ItemStack(Items.BEEF);
            new FridgeAging.Lot(498, new ColdStorageExposure(now - 1, now, 0, 1)).write(unknown);
            store.setItem(2, unknown);
            store.setItem(3, new ItemStack(Items.BEEF, 4));
            var before = store.saveWithFullMetadata(level.registryAccess());
            for (int attempt = 0; attempt < 2; attempt++)
                expect(h, store, "Fridge 4.6 \u00b0C \u00b7 Warm | 2 expired | 1 uncertain | 3 within limit | 4 untracked");
            h.assertTrue(before.equals(store.saveWithFullMetadata(level.registryAccess())), "Readout mutated storage");
        });
        h.runAtTickTime(6, () -> {
            expect(h, store, "Last reading 4.6 \u00b0C \u00b7 Warm | 2 expired | 1 uncertain | 3 within limit | 4 untracked");
            new FridgeAging.Sensor(level.getGameTime(), 20).save(store);
            expect(h, store, "Fridge 2.0 \u00b0C \u00b7 Cold | 6 uncertain | 4 untracked");
            new FridgeAging.Sensor(level.getGameTime(), 999).save(store);
            expect(h, store, "Fridge reading unavailable");
            h.succeed();
        });
    }

    private static void expect(GameTestHelper h, BarrelBlockEntity store, String expected) {
        String actual = FridgeReadout.summary(store).getString();
        h.assertTrue(expected.equals(actual), "Unexpected readout " + actual);
        com.mojang.logging.LogUtils.getLogger().info("AF_READOUT {}", actual);
    }
}
