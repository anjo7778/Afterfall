package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Two distant sites in a disposable world. Only the test acquires tickets. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class CampRestartCheck {
    private static final int PASS = Integer.getInteger("afterfall.alpha4Pass", 0);
    private static int ticks;
    private static int reloading;
    private static final FakePlayer[] contributors = new FakePlayer[2];
    private static int settled;

    private CampRestartCheck() {}

    private static BlockPos pos(int i) {
        return new BlockPos(4008 + i * 8000, -60, 4008);
    }

    private static UUID citizen(int i) {
        return new UUID(71, i);
    }

    private static void force(ServerLevel level, boolean on) {
        for (int i = 0; i < 2; i++) {
            require(level.setChunkForced(pos(i).getX() >> 4, pos(i).getZ() >> 4, on), "ticket");
        }
    }

    private static int command(FakePlayer player, String action) {
        try {
            return player.serverLevel().getServer().getCommands().getDispatcher()
                    .execute("afterfall camp " + action, player.createCommandSourceStack());
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void seed(ServerLevel level, SettlementData data, int i) {
        var v = new Villager(EntityType.VILLAGER, level);
        v.setUUID(citizen(i));
        v.setPersistenceRequired();
        v.moveTo(pos(i), 0, 0);
        require(level.addFreshEntity(v), "spawn");
        var player = new FakePlayer(level, new GameProfile(new UUID(72, i), "Visitor"));
        player.moveTo(pos(i).south(2), 180, 0);
        player.lookAt(EntityAnchorArgument.Anchor.EYES, v.getEyePosition());
        if (i == 0) {
            player.setShiftKeyDown(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD));
            player.interactOn(v, InteractionHand.MAIN_HAND);
            require(player.getMainHandItem().isEmpty(), "player recruitment");
            player.setShiftKeyDown(false);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BREAD, 2));
        require(command(player, "status") == 0, "no stock");
        require(command(player, i == 0 ? "supply" : "sponsor") == 1, "food");
        require(command(player, "sponsor") == 0 && command(player, "status") == 1
                && player.getMainHandItem().getCount() == 1, "duplicate charge");
        var home = SettlementData.resolve(v).orElseThrow().settlement().orElseThrow();
        var site = data.settlement(home);
        require(site.owner().equals(i == 0 ? player.getUUID() : v.getUUID()), "leadership");
        ConstructionRestartCheck.aim(player, wall(i));
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLESTONE, 3));
        if (i == 0) {
            require(ConstructionRestartCheck.command(player, "queue barricade") == 1
                    && ConstructionRestartCheck.command(player, "supply") == 1
                    && ConstructionRestartCheck.command(player, "delegate") == 1, "delegate");
        } else {
            require(command(player, "barricade") == 1 && player.getMainHandItem().isEmpty(), "camp payment");
            var rival = new FakePlayer(level, new GameProfile(new UUID(72, 99), "Rival"));
            ConstructionRestartCheck.aim(rival, wall(i));
            require(command(rival, "reclaim") == 0 && rival.getMainHandItem().isEmpty(), "rival");
            require(command(player, "reclaim") == 1 && player.getMainHandItem().getCount() == 3
                    && command(player, "barricade") == 1, "cancel and refund");
        }
        require(player.getMainHandItem().isEmpty() && data.depot(site).stone() == 3, "exact funding");
        level.setBlockAndUpdate(wall(i), Blocks.GLASS.defaultBlockState());
    }

    private static BlockPos wall(int i) {
        return pos(i).south(3);
    }

    private static SettlementRoster.Settlement verify(ServerLevel level, SettlementData data, int i) {
        var v = (Villager) level.getEntity(citizen(i));
        require(v != null && level.getEntitiesOfClass(Villager.class, new AABB(pos(i)).inflate(20)).size() == 1,
                "missing or duplicate citizen");
        var person = SettlementData.resolve(v).orElseThrow();
        var site = data.settlement(person.settlement().orElseThrow());
        require(site.kind() == (i == 0 ? SettlementRoster.Owner.PLAYER : SettlementRoster.Owner.FACTION)
                && site.owner().equals(i == 0 ? new UUID(72, i) : citizen(i)), "ownership");
        return site;
    }

    private static void returnToSites(ServerLevel level, SettlementData data) {
        int ready = 0;
        for (int i = 0; i < 2; i++) {
            var site = verify(level, data, i);
            var stock = data.depot(site);
            if (contributors[i] == null) {
                int done = PASS == 8 ? 0 : 1;
                require(Construction.completed(site) == done && stock.stone() == 3 - done
                        && stock.prepared() == stock.stone() && !stock.carrying()
                        && stock.worker().orElseThrow().equals(citizen(i)), "restored delivery");
                require(level.getBlockState(wall(i)).is(Blocks.GLASS) && level.isEmptyBlock(wall(i).east())
                        && (done == 0 ? level.isEmptyBlock(wall(i).west())
                        : level.getBlockState(wall(i).west()).is(Blocks.COBBLESTONE)), "restored world");
                if (PASS == 8) {
                    require(data.survivors().get(i).needs().hunger() == 0 && data.ration(citizen(i)).bread() == 0,
                            "meal accounting");
                } else level.removeBlock(wall(i), false);
                var player = new FakePlayer(level, new GameProfile(new UUID(72, i), "Visitor" + i));
                ConstructionRestartCheck.aim(player, wall(i));
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK, 5));
                level.addNewPlayer(player);
                contributors[i] = player;
            }
            require(contributors[i].getMainHandItem().is(Items.STICK)
                    && contributors[i].getMainHandItem().getCount() == 5, "unexpected hand charge");
            int done = site.queue().isEmpty() ? 3 : Construction.completed(site);
            require(done == 3 ? stock == null : stock.stone() == 3 - done && stock.prepared() == 3 - done
                    && !stock.carrying(), "duplicate delivery");
            if (PASS == 8) require(done <= 1 && level.getBlockState(wall(i)).is(Blocks.GLASS), "overwrote obstacle");
            for (int j = 0; j < done; j++) require(level.getBlockState(wall(i).offset(j - 1, 0, 0))
                    .is(Blocks.COBBLESTONE), "wrong block");
            if (done == (PASS == 8 ? 1 : 3)) ready++;
        }
        if (ready < 2 || ++settled < 40) return;
        for (var player : contributors) level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
        force(level, false);
        finish(level, PASS == 8 ? "both blocked at 1, two prepared each, meals consumed"
                : "two completed walls, 6 paid blocks, no duplicate citizens, no stock");
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (PASS < 6 || PASS > 9) return;
        require(++ticks < 1500, "timeout");
        var server = event.getServer();
        var level = server.overworld();
        if (PASS == 7) {
            require(SettlementData.get(server).isEmpty(), "disabled");
            if (ticks == 240) finish(level, "disabled");
            return;
        }
        var data = SettlementData.get(server).orElseThrow();
        if (PASS == 9 && ticks == 1) {
            force(level, true);
            reloading = ticks;
        }
        if (PASS == 9 && ticks < 41) return;
        if (PASS == 6) {
            if (ticks == 1) force(level, true);
            if (ticks == 60) {
                for (int i = 0; i < 2; i++) seed(level, data, i);
                force(level, false);
            }
            if (ticks < 490) return;
        }
        require(data.settlements().size() == 2 && data.survivors().size() == 2, "distinct sites");
        if (reloading == 0) {
            for (int i = 0; i < 2; i++) {
                require(!level.hasChunkAt(pos(i)) && level.getEntity(citizen(i)) == null, "loaded by simulator");
                require(data.ration(citizen(i)).unloaded(), "lost departure");
                var site = data.civilianHome(citizen(i));
                var stock = data.depot(site);
                require(Construction.completed(site) == 0 && stock.stone() == 3 && !stock.carrying()
                        && (stock.prepared() == 2 || (PASS == 8 && stock.prepared() == 3)), "unloaded stock");
                if (PASS == 6) require(data.ration(citizen(i)).bread() == 1
                        && data.survivors().get(i).needs().hunger() == 8, "two distant intervals");
            }
            if (PASS == 6) {
                finish(level, "two unloaded camps hunger=8 bread=1 prepared=2 of 3");
                return;
            }
            if (data.ration(citizen(0)).bread() > 0) return;
            require(data.ration(citizen(1)).bread() == 0, "divergent meals");
            force(level, true);
            reloading = ticks;
        } else if (ticks >= reloading + 40) {
            returnToSites(level, data);
        }
    }

    private static void finish(ServerLevel level, String result) {
        LogUtils.getLogger().info("AF4 PASS {} {} tick={}", PASS, result, ticks);
        level.getServer().halt(false);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 camp " + reason);
    }
}
