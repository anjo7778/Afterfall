package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import com.thirstwastaken2.effect.ThirstEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Trial only. Use the provider's own recipes and actual furnace ticks. */
@GameTestHolder(Afterfall.MOD_ID)
public final class WaterBoilingGameTest {
    private WaterBoilingGameTest() {}

    @GameTest(template = "dispatch", timeoutTicks = 260)
    @PrefixGameTestTemplate(false)
    public static void boilLowGradesAndDrink(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated trial only");
        var furnaces = new FurnaceBlockEntity[3];
        for (int i = 0; i < furnaces.length; i++) {
            var pos = new BlockPos(2 + i, 1, 2);
            helper.setBlock(pos, Blocks.FURNACE);
            var box = (FurnaceBlockEntity) level.getBlockEntity(helper.absolutePos(pos));
            furnaces[i] = box;
            box.setItem(0, ThirstApi.waterBottle(i % 2));
            if (i < 2) box.setItem(1, new ItemStack(Items.OAK_PLANKS));
        }
        helper.runAfterDelay(100, () -> {
            for (var box : furnaces) {
                helper.assertTrue(!box.getItem(0).isEmpty() && box.getItem(2).isEmpty(), "instant boiling");
            }
        });
        helper.runAfterDelay(190, () -> {
            var cold = furnaces[2];
            helper.assertTrue(cold.getItem(0).is(Items.POTION) && ThirstApi.purity(cold.getItem(0)) == 0
                    && cold.getItem(2).isEmpty(), "unfueled furnace cleaned water");
            for (int grade = 0; grade < 2; grade++) {
                var box = furnaces[grade];
                var output = box.removeItem(2, 1);
                helper.assertTrue(box.isEmpty() && output.is(Items.POTION) && !ThirstApi.isSalt(output)
                        && ThirstApi.purity(output) == 2, "missing clean bottle from grade " + grade);
                var player = helper.makeMockPlayer(GameType.SURVIVAL);
                ThirstManager.set(player, new ThirstData(8, 0, 0.0F, true));
                player.setItemInHand(InteractionHand.MAIN_HAND, output);
                var left = output.finishUsingItem(level, player);
                player.setItemInHand(InteractionHand.MAIN_HAND, left);
                helper.assertTrue(left.is(Items.GLASS_BOTTLE) && left.getCount() == 1
                        && !player.hasEffect(ThirstEffects.UPSET_STOMACH) && !player.hasEffect(MobEffects.POISON)
                        && Hydration.read(player).orElse(-1) == 14 && ThirstApi.quenched(player) == 2,
                        "clean drink or bottle return failed");
                var restored = helper.makeMockPlayer(GameType.SURVIVAL);
                restored.load(player.saveWithoutId(new CompoundTag()));
                helper.assertTrue(Hydration.read(restored).orElse(-1) == 14 && ThirstApi.quenched(restored) == 2
                        && restored.getInventory().countItem(Items.GLASS_BOTTLE) == 1, "lost drink state on NBT reload");
                LogUtils.getLogger().info("AF_BOIL input={} output=2 cold=0 water=14 reserve=2 glass=1 reload=ok", grade);
            }
            helper.succeed();
        });
    }
}
