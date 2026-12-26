package dev.afterfall;

import static dev.afterfall.ConstructionRestartCheck.command;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Scripted owner and obstruction. Movement, pickup and block placement use the production tick. */
final class DeliveryRestartCheck {
    private static final BlockPos WALL = new BlockPos(4013, -60, 4002);
    private static final BlockPos SHELTER = WALL.west(6);
    private static final UUID OWNER = new UUID(42, 2);
    private FakePlayer owner;
    private int blocked;
    private int ticks;

    boolean ready(ServerLevel level, Villager worker, int pass) {
        var data = SettlementData.get(level.getServer()).orElseThrow();
        var home = SettlementData.resolve(worker).orElseThrow().settlement().orElseThrow();
        var site = data.settlement(home);
        var depot = data.depot(site);
        if (++ticks % 100 == 0) LogUtils.getLogger().info("AF4 route {} {} {}", worker.position(), depot, site.project());
        if (owner == null) {
            owner = new FakePlayer(level, new GameProfile(OWNER, "Supplier"));
            owner.moveTo(WALL.south(7), 0, 0);
            level.addNewPlayer(owner);
            if (pass == 3) {
                ConstructionRestartCheck.aim(owner, WALL);
                require(command(owner, "queue barricade") == 1, "approval");
                ConstructionRestartCheck.aim(owner, SHELTER);
                require(command(owner, "queue shelter") == 1, "second approval");
                owner.moveTo(WALL.south(7), 0, 0);
                owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 5));
                require(command(owner, "supply") == 1 && command(owner, "supply") == 0
                        && owner.getMainHandItem().getCount() == 2, "deposit cap");
                var excess = owner.getMainHandItem();
                owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                require(command(owner, "withdraw") == 1 && owner.getMainHandItem().getCount() == 3
                        && command(owner, "supply") == 1 && owner.getMainHandItem().isEmpty(), "return and redeposit");
                owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_LOG, 8));
                require(command(owner, "supply") == 1 && owner.getMainHandItem().isEmpty(), "log deposit");
                owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.OAK_PLANKS, 9));
                require(command(owner, "supply") == 1 && owner.getMainHandItem().isEmpty(), "plank deposit");
                owner.setItemInHand(InteractionHand.MAIN_HAND, excess);
                worker.setNoAi(false);
                worker.getBrain().eraseMemory(MemoryModuleType.HEARD_BELL_TIME);
                require(command(owner, "delegate") == 1 && command(owner, "work") == 0, "assignment");
                require(command(owner, "pause") == 1 && command(owner, "delegate") == 1, "pause and restart");
                var rival = new FakePlayer(level, new GameProfile(new UUID(42, 99), "Rival"));
                require(command(rival, "pause") == 0, "ownership");
                level.setBlockAndUpdate(WALL, Blocks.GLASS.defaultBlockState());
                return false;
            }
            require(depot.carrying() && depot.stone() == 2 && depot.worker().orElseThrow().equals(worker.getUUID())
                    && Construction.completed(site) == 1 && level.getBlockState(WALL).is(Blocks.GLASS)
                    && level.getBlockState(WALL.west()).is(Blocks.COBBLESTONE), "in-flight restart");
            worker.setNoAi(true);
            level.removeBlock(WALL, false);
            owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK, 7));
            return false;
        }

        if (pass == 3) {
            require(owner.getMainHandItem().getCount() == 2 && level.getBlockState(WALL).is(Blocks.GLASS), "interference");
            if (Construction.completed(site) != 1 || !depot.carrying()) return false;
            require(depot.stone() == 2, "charged on blocked trip");
            if (++blocked < 60) return false;
            LogUtils.getLogger().info("AF4 second delivery blocked, progress=1 stock=2 carrying=true");
        } else {
            if (ticks <= 40) {
                require(Construction.completed(site) == 1 && depot.stone() == 2 && level.isEmptyBlock(WALL), "no AI");
                if (ticks == 40) worker.setNoAi(false);
                return false;
            }
            if (!site.queue().isEmpty()) return false;
            require(depot == null && owner.getMainHandItem().is(Items.STICK) && owner.getMainHandItem().getCount() == 7,
                    "unexpected stock or owner charge");
            for (int x = -1; x <= 1; x++) require(level.getBlockState(WALL.offset(x, 0, 0)).is(Blocks.COBBLESTONE), "wall");
            for (var cell : Construction.Plan.SHELTER_V1.cells) {
                require(level.getBlockState(SHELTER.offset(cell.dx(), cell.dy(), cell.dz()))
                        .is(ConstructionCommands.block(cell.material())), "shelter");
            }
            LogUtils.getLogger().info("AF4 automatic delivery complete cost=3/8/9 owner hand unchanged");
        }
        level.removePlayerImmediately(owner, Entity.RemovalReason.DISCARDED);
        return true;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF4 delivery " + message);
    }
}
