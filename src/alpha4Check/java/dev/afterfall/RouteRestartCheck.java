package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolate competing job search, an obstructed route and partial reclamation in a fresh flat world. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class RouteRestartCheck {
    private static final int PASS = Integer.getInteger("afterfall.alpha4Pass", 0);
    private static int ticks;

    private static final BlockPos START = new BlockPos(4008, -60, 4008);
    private static final BlockPos WALL = START.east(5).north(2);
    private static final BlockPos JOB = START.west(5).below(3);
    private static FakePlayer sponsor;
    private static Villager founder;

    private RouteRestartCheck() {}

    private static FakePlayer visitor(ServerLevel level, int id) {
        var player = new FakePlayer(level, new GameProfile(new UUID(73, id), "Visitor" + id));
        ConstructionRestartCheck.aim(player, WALL);
        return player;
    }

    private static void setup(ServerLevel level) {
        founder = new Villager(EntityType.VILLAGER, level);
        founder.moveTo(START, 0, 0);
        require(level.addFreshEntity(founder), "spawn");
        sponsor = visitor(level, 1);
        sponsor.moveTo(START.south(2), 180, 0);
        sponsor.lookAt(EntityAnchorArgument.Anchor.EYES, founder.getEyePosition());
        sponsor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BREAD));
        require(CampRestartCheck.command(sponsor, "sponsor") == 1, "sponsor");
        ConstructionRestartCheck.aim(sponsor, WALL);
        sponsor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 3));
        require(CampRestartCheck.command(sponsor, "barricade") == 1 && sponsor.getMainHandItem().isEmpty(), "payment");
        level.addNewPlayer(sponsor);
        level.setBlockAndUpdate(WALL, Blocks.GLASS.defaultBlockState());
        // The only exit will be offset from the direct route. The job site is buried.
        for (int x = -2; x <= 2; x++) for (int z = -3; z <= 3; z++) {
            if (Math.abs(x) == 2 || Math.abs(z) == 3) {
                for (int y = 0; y < 3; y++) level.setBlockAndUpdate(START.offset(x, y, z), Blocks.STONE.defaultBlockState());
            }
        }
        level.setBlockAndUpdate(JOB, Blocks.BARREL.defaultBlockState());
        require(level.getPoiManager().take(type -> true, (type, pos) -> pos.equals(JOB), JOB, 1).isPresent(), "ticket");
        founder.getBrain().setMemory(MemoryModuleType.POTENTIAL_JOB_SITE, GlobalPos.of(level.dimension(), JOB));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (PASS != 10) return;
        var level = event.getServer().overworld();
        if (++ticks == 1) level.setChunkForced(START.getX() >> 4, START.getZ() >> 4, true);
        if (ticks < 40) return;
        if (ticks == 40) setup(level);
        var data = SettlementData.get(event.getServer()).orElseThrow();
        var site = data.civilianHome(founder.getUUID());
        var depot = data.depot(site);
        int done = Construction.completed(site);
        require(done <= 1 && depot.stone() == 3 - done && sponsor.getMainHandItem().isEmpty()
                && site.owner().equals(founder.getUUID()) && level.getBlockState(WALL).is(Blocks.GLASS), "balance");
        if (ticks <= 160) {
            require(done == 0 && !depot.ready(), "unreachable stock");
            if (ticks == 160) {
                require(level.getPoiManager().getFreeTickets(JOB) == 1
                        && !founder.getBrain().hasMemoryValue(MemoryModuleType.POTENTIAL_JOB_SITE), "job reservation");
                var rival = visitor(level, 2);
                require(CampRestartCheck.command(rival, "reclaim") == 0 && rival.getMainHandItem().isEmpty(), "rival");
                for (int y = 0; y < 3; y++) level.removeBlock(START.offset(2, y, 2), false);
            }
            return;
        }
        require(ticks < 650, "timeout " + founder.position());
        if (done != 1) return;
        require(level.getBlockState(WALL.west()).is(Blocks.COBBLESTONE), "first block");
        require(CampRestartCheck.command(visitor(level, 3), "reclaim") == 0, "partial rival");
        require(CampRestartCheck.command(sponsor, "reclaim") == 1 && sponsor.getMainHandItem().is(Items.COBBLESTONE)
                && sponsor.getMainHandItem().getCount() == 2, "remaining stock");
        sponsor.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        require(CampRestartCheck.command(sponsor, "reclaim") == 0 && sponsor.getMainHandItem().isEmpty()
                && data.depot(site) == null && data.settlement(site.id()).queue().isEmpty(), "repeat refund");
        level.removePlayerImmediately(sponsor, Entity.RemovalReason.DISCARDED);
        finish(level, "blocked 3, rival denied, detour placed 1, reclaimed 2 once");
    }

    private static void finish(ServerLevel level, String result) {
        LogUtils.getLogger().info("AF4 PASS {} {} tick={}", PASS, result, ticks);
        level.getServer().halt(false);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 route " + reason);
    }
}
