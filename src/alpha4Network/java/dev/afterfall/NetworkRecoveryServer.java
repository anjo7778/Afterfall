package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Runs only in the optional network fixture. Never modify the ledger or grant a refund here. */
final class NetworkRecoveryServer {
    private enum Step { PLACE, PICKUP, DISCONNECT, ABSENT, RESTORE, DENIAL, REJOIN, REFUND, REPEAT, CLOSE }

    private final boolean restarted;
    private Step step;
    private BlockPos wall;
    private UUID payer;
    private int absent;

    NetworkRecoveryServer(boolean restarted) {
        this.restarted = restarted;
        step = restarted ? Step.RESTORE : Step.PLACE;
    }

    private void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 recovery " + step + " " + reason);
    }

    private static void signal(ServerPlayer player, String action) {
        player.sendSystemMessage(Component.literal("AF4_RECOVERY_" + action));
    }

    private void inventory(ServerPlayer player, boolean paid, int expected) {
        check(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && !player.hasPermissions(2), "permissions");
        var inventory = player.getInventory();
        check(player.getUUID().equals(payer) == paid && inventory.countItem(Items.BREAD) == (paid ? 2 : 1)
                && inventory.countItem(Items.COBBLESTONE) == expected, "identity or inventory");
    }

    private void blocks(ServerLevel level) {
        check(level.getBlockState(wall.west()).is(Blocks.COBBLESTONE) && level.isEmptyBlock(wall.east()), "wall");
    }

    void tick(MinecraftServer server) {
        var players = server.getPlayerList().getPlayers();
        if (step == Step.CLOSE) {
            if (players.isEmpty()) {
                LogUtils.getLogger().info("AF4 network PASS recovery restarted={}", restarted);
                server.halt(false);
            }
            return;
        }
        if (step == Step.RESTORE && players.isEmpty()) return;
        var level = server.overworld();
        var data = SettlementData.get(server).orElseThrow();
        check(data.settlements().size() == 1 && data.survivors().size() == 1, "duplicate");
        var site = data.settlements().getFirst();
        check(site.kind() == SettlementRoster.Owner.FACTION && site.equals(data.civilianHome(site.owner())), "ownership");
        var depot = data.depot(site);
        if (step == Step.PLACE || step == Step.RESTORE) {
            var order = site.queue().getFirst();
            wall = new BlockPos(order.x(), order.y(), order.z());
            payer = depot.sponsor().orElseThrow();
            if (step == Step.RESTORE && (!level.hasChunkAt(wall) || level.getEntity(site.owner()) == null)) return;
            if (step == Step.PLACE && Construction.completed(site) == 0) {
                check(depot.stone() == 3, "premature debit");
                return;
            }
            if (step == Step.PLACE) {
                check(level.isEmptyBlock(wall), "obstruction");
                level.setBlockAndUpdate(wall, Blocks.GLASS.defaultBlockState());
                step = Step.PICKUP;
            }
        }
        blocks(level);
        var rival = players.stream().filter(p -> !p.getUUID().equals(payer)).findFirst().orElseThrow();
        var contributor = server.getPlayerList().getPlayer(payer);
        inventory(rival, false, 3);
        if (step == Step.REFUND || step == Step.REPEAT) {
            check(players.size() == 2 && level.getBlockState(wall).is(Blocks.GLASS), "reclaim environment");
            if (step == Step.REFUND && contributor.getInventory().selected != 3) return;
            inventory(contributor, true, 2);
            check(site.queue().isEmpty() && site.project().isEmpty() && depot == null
                    && contributor.getInventory().getItem(2).getCount() == 2,
                    "refund");
            if (step == Step.REFUND) {
                signal(contributor, "REPEAT");
                step = Step.REPEAT;
            } else if (contributor.getInventory().selected == 5) {
                level.removeBlock(wall, false);
                for (var player : players) signal(player, "EXIT");
                step = Step.CLOSE;
            }
            return;
        }
        check(site.queue().size() == 1 && Construction.completed(site) == 1 && depot.stone() == 2
                && depot.sponsor().orElseThrow().equals(payer) && depot.worker().orElseThrow().equals(site.owner()),
                "progress or stock");
        if (step == Step.PICKUP && !depot.carrying()) return;
        check(depot.carrying(), "lost cargo");
        if (step == Step.PICKUP || step == Step.RESTORE) {
            var people = level.getEntitiesOfClass(Villager.class, new AABB(wall).inflate(48));
            check(people.size() == 1 && people.getFirst().getUUID().equals(site.owner()), "founder entity");
            check(level.getBlockState(wall).is(Blocks.GLASS), "missing stop");
            LogUtils.getLogger().info("AF4 network checkpoint {} {} {} {}", site.id(), site.owner(),
                    site.queue().getFirst(), depot);
        }
        switch (step) {
            case PICKUP -> {
                inventory(contributor, true, 0);
                LogUtils.getLogger().info("AF4 network rival name {}", rival.getGameProfile().getName());
                signal(contributor, "EXIT");
                step = Step.DISCONNECT;
            }
            case DISCONNECT -> {
                if (contributor != null) return;
                // Leave a clear cell and the rival online. Neither authorizes further construction.
                level.removeBlock(wall, false);
                step = Step.ABSENT;
            }
            case ABSENT -> {
                check(players.size() == 1 && level.isEmptyBlock(wall), "work continued");
                if (++absent < 100) return;
                level.setBlockAndUpdate(wall, Blocks.GLASS.defaultBlockState());
                signal(rival, "DENY");
                step = Step.DENIAL;
            }
            case RESTORE -> {
                check(players.size() == 1, "payer returned early");
                signal(rival, "DENY");
                step = Step.DENIAL;
            }
            case DENIAL -> {
                if (rival.getInventory().selected != (restarted ? 8 : 7)) return;
                if (restarted) {
                    LogUtils.getLogger().info("AF4 network rival denied after restart");
                    step = Step.REJOIN;
                } else {
                    LogUtils.getLogger().info("AF4 network offline ticks={} rival denied", absent);
                    signal(rival, "EXIT");
                    step = Step.CLOSE;
                }
            }
            case REJOIN -> {
                if (contributor == null) return;
                inventory(contributor, true, 0);
                signal(contributor, "REFUND");
                step = Step.REFUND;
            }
            default -> throw new IllegalStateException("Unexpected step " + step);
        }
    }
}
