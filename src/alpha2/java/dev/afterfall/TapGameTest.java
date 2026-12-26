package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class TapGameTest {
    private TapGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void twoUsersAndLastBottle(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
        var inlet = (ShelterInlet) level.getBlockEntity(pos);
        var outlet = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
        var first = h.makeMockPlayer(GameType.SURVIVAL);
        var second = h.makeMockPlayer(GameType.SURVIVAL);
        first.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE, 2));
        second.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
        inlet.receiveEnergy(600, false);
        h.assertTrue(inlet.importPure(600) == 600, "charge reserve");
        level.setBlockAndUpdate(pos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        var inv = first.getInventory();
        for (int slot = 1; slot < 36; slot++) inv.setItem(slot, new ItemStack(Items.STONE));
        use(h, first, pos);
        h.assertTrue(first.getMainHandItem().getCount() == 2 && outlet.getFluidInTank(0).getAmount() == 600,
                "lost water or glass on full inventory");
        inv.setItem(1, ItemStack.EMPTY);
        use(h, first, pos);
        h.assertTrue(first.getMainHandItem().is(Items.GLASS_BOTTLE) && first.getMainHandItem().getCount() == 1
                && WaterRigGameTest.pureBottle(inv.getItem(1)) && outlet.getFluidInTank(0).getAmount() == 350,
                "stacked bottle exchange");
        use(h, second, pos);
        use(h, first, pos);
        h.assertTrue(WaterRigGameTest.pureBottle(second.getMainHandItem())
                && first.getMainHandItem().is(Items.GLASS_BOTTLE)
                && outlet.drain(1000, FluidAction.EXECUTE).getAmount() == 100 && inlet.getEnergyStored() == 0,
                "last draw or short reserve");
        LogUtils.getLogger().info("AF_TAP PASS two players same tick, 600=250+250+100");
        h.succeed();
    }

    private static void use(GameTestHelper h, Player player, BlockPos pos) {
        var level = h.getLevel();
        var hit = new BlockHitResult(pos.getCenter(), Direction.UP, pos, false);
        level.getBlockState(pos).useItemOn(player.getMainHandItem(), level, player, InteractionHand.MAIN_HAND, hit);
    }
}
