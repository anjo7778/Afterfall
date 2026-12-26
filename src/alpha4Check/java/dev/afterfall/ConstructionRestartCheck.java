package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Scripted supplies and positions. All queue edits and placements go through owner commands. */
final class ConstructionRestartCheck {
    private static final UUID OWNER = new UUID(42, 2);

    private ConstructionRestartCheck() {}

    private static int command(FakePlayer player, String args) {
        try {
            return player.serverLevel().getServer().getCommands().getDispatcher()
                    .execute("afterfall build " + args, player.createCommandSourceStack());
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("AF4 queue command " + args, e);
        }
    }

    private static void aim(FakePlayer player, BlockPos pos) {
        player.moveTo(pos.south(2), 180, 40);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(pos));
    }

    static void verify(ServerLevel level, Villager worker, int pass, boolean reloaded) {
        var wall = new BlockPos(4013, -60, 4011);
        var shelter = wall.west(5);
        if (pass == 2) {
            require(level.getBlockState(wall.west()).is(Blocks.COBBLESTONE) && level.isEmptyBlock(wall), "disabled world");
            return;
        }
        var player = new FakePlayer(level, new GameProfile(OWNER, "Planner")) {
            @Override public void sendSystemMessage(Component text) {
                LogUtils.getLogger().info("AF4 planner {}", text.getString());
            }
        };
        var data = SettlementData.get(level.getServer()).orElseThrow();
        aim(player, wall);
        if (pass == 1 && !reloaded) {
            require(command(player, "queue barricade") == 1, "queue wall");
            require(command(player, "queue barricade") == 0, "overlap");
            aim(player, shelter);
            require(command(player, "queue shelter") == 1, "queue shelter");
            aim(player, wall);
            var rival = new FakePlayer(level, new GameProfile(new UUID(42, 99), "Rival"));
            require(command(rival, "cancel 1") == 0, "rival cancellation");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_LOG, 8));
            require(command(player, "work") == 0 && player.getMainHandItem().getCount() == 8, "wrong material");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 3));
            require(command(player, "work") == 0 && player.getMainHandItem().getCount() == 3, "unavailable builder");
            // Isolate construction from the earlier squad alarm and stationary villager fixture.
            worker.getBrain().eraseMemory(MemoryModuleType.HEARD_BELL_TIME);
            worker.setNoAi(false);
            level.setBlockAndUpdate(wall.west(), Blocks.GLASS.defaultBlockState());
            require(command(player, "work") == 0 && player.getMainHandItem().getCount() == 3
                    && level.getBlockState(wall.west()).is(Blocks.GLASS), "occupied cell");
            level.removeBlock(wall.west(), false);
            require(command(player, "work") == 1 && player.getMainHandItem().getCount() == 2, "first debit");
            worker.setNoAi(true);
        }
        var home = data.settlements().stream().filter(s -> s.owner().equals(OWNER)).findFirst().orElseThrow();
        require(command(player, "status") == 2 && home.project().orElseThrow().completed() == 1
                && home.queue().getLast().plan() == Construction.Plan.SHELTER_V1, "lost queue");
        require(level.getBlockState(wall.west()).is(Blocks.COBBLESTONE) && level.isEmptyBlock(wall), "changed blocks");
        if (pass != 3 || !reloaded) return;
        worker.setNoAi(false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 2));
        require(command(player, "work") == 1 && command(player, "work") == 1
                && player.getMainHandItem().isEmpty(), "finish wall");
        require(command(player, "status") == 1, "queue promotion");
        player.moveTo(shelter, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_LOG, 8));
        for (int i = 0; i < 17; i++) {
            if (i == 8) {
                require(player.getMainHandItem().isEmpty(), "log cost");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_PLANKS, 9));
            }
            // Approach the exposed roof edge instead of looking through a previously placed plank.
            if (i >= 8) {
                var cell = Construction.Plan.SHELTER_V1.cells.get(i);
                player.moveTo(shelter.offset(cell.dx(), 0, 2 * cell.dz()), 0, 0);
            }
            require(command(player, "work") == 1, "shelter step " + i);
        }
        require(player.getMainHandItem().isEmpty() && command(player, "status") == 0, "completion");
        require(level.getBlockState(shelter.above(2)).is(Blocks.OAK_PLANKS)
                && level.isEmptyBlock(shelter) && level.isEmptyBlock(shelter.above()), "shelter shape");
        worker.setNoAi(true);
        LogUtils.getLogger().info("AF4 queue PASS wall=3 shelter=17 costs=3/8/9");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 construction " + reason);
    }
}
