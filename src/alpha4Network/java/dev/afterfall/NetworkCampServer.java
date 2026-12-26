package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Disposable dedicated test. Hotbar changes acknowledge command replies over the game connection. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class NetworkCampServer {
    private static final int PASS = Integer.getInteger("afterfall.recoveryPass", 0);
    private static NetworkRecoveryServer recovery;
    private static Villager founder;
    private static UUID donor;
    private static UUID funder;
    private static int stage = -1;
    private static boolean released;
    private static int ticks;

    private NetworkCampServer() {}

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF4 network stage " + stage + " " + reason);
    }

    private static void advance(List<ServerPlayer> players) {
        stage++;
        released = false;
        LogUtils.getLogger().info("AF4 network stage {} donor={} funder={}", stage, donor, funder);
        for (var player : players) player.sendSystemMessage(Component.literal("AF4_STAGE_" + stage));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (!Boolean.getBoolean("afterfall.alpha4Network")) return;
        var server = event.getServer();
        var level = server.overworld();
        if (++ticks == 1) LogUtils.getLogger().info("AF4 network ready");
        if (PASS == 2 && recovery == null) recovery = new NetworkRecoveryServer(true);
        if (recovery != null) {
            recovery.tick(server);
            return;
        }
        if (stage == 6) {
            if (server.getPlayerCount() == 0) {
                LogUtils.getLogger().info("AF4 network PASS both disconnected");
                server.halt(false);
            }
            return;
        }
        var players = server.getPlayerList().getPlayers();
        if (stage < 0) {
            if (players.size() != 2) return;
            require(players.stream().map(p -> p.getGameProfile().getName()).sorted().toList()
                    .equals(List.of("CampA", "CampB")), "participants");
            var pos = level.getSharedSpawnPos().atY(-60);
            founder = new Villager(EntityType.VILLAGER, level);
            founder.moveTo(pos, 0, 0);
            founder.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
            require(level.addFreshEntity(founder), "spawn");
            for (var p : players) {
                require(p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && !p.hasPermissions(2), "permissions");
                p.teleportTo(level, pos.getX() + (p == players.getFirst() ? -0.5 : 1.5),
                        pos.getY(), pos.getZ() + 2.5, 180, 0);
                p.getInventory().setItem(0, new ItemStack(Items.BREAD, 2));
                p.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 3));
            }
            advance(players);
            return;
        }
        require(players.size() == 2, "disconnect");
        var data = SettlementData.get(server).orElseThrow();
        if (!released && (stage == 1 || stage == 2)) {
            var first = players.stream().filter(p -> p.getUUID().equals(donor) == (stage == 2)).findFirst().orElseThrow();
            if (first.getInventory().selected != stage + 1) return;
            var pending = data.depot(data.civilianHome(founder.getUUID()));
            require(pending != null && pending.stone() == 3 && pending.sponsor().filter(id -> !id.equals(donor)).isPresent(),
                    "rival changed stock or wrong payer");
            players.stream().filter(p -> p != first).findFirst().orElseThrow()
                    .sendSystemMessage(Component.literal("AF4_SECOND"));
            released = true;
        }
        if (players.stream().anyMatch(p -> p.getInventory().selected != stage + 1)) return;
        var site = data.civilianHome(founder.getUUID());
        require(data.survivors().size() == 1 && data.settlements().size() == 1
                && site.kind() == SettlementRoster.Owner.FACTION && site.owner().equals(founder.getUUID())
                && data.ration(founder.getUUID()).bread() == 1, "duplicate or wrong owner");
        var depot = data.depot(site);
        if (stage == 0) {
            donor = players.stream().filter(p -> p.getInventory().getItem(0).getCount() == 1)
                    .findFirst().orElseThrow().getUUID();
        }
        boolean funded = stage == 1 || stage == 4;
        if (funded) {
            require(site.queue().size() == 1 && Construction.completed(site) == 0 && depot.stone() == 3
                    && !depot.ready(), "unplaced order");
            funder = depot.sponsor().orElseThrow();
            require((stage == 4 || !donor.equals(funder)) && players.stream().anyMatch(p -> p.getUUID().equals(funder)), "unexpected payer");
        } else require(site.queue().isEmpty() && depot == null, "unexpected funding");
        for (var p : players) {
            var inv = p.getInventory();
            require(inv.countItem(Items.BREAD) == (p.getUUID().equals(donor) ? 1 : 2), "bread");
            require(inv.countItem(Items.COBBLESTONE) == (funded && p.getUUID().equals(funder) ? 0 : 3), "stone");
            if (stage == 2 || stage == 3) require(inv.getItem(2).getCount() == (p.getUUID().equals(funder) ? 3 : 0), "refund");
            if (stage == 5) require(inv.getItem(5).getCount() == (p.getUUID().equals(funder) ? 3 : 0), "race refund");
        }
        if (PASS == 1 && stage == 1) {
            // Both funding results arrived. Let the normal delivery code pick up and place the first block.
            founder.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.5);
            recovery = new NetworkRecoveryServer(false);
            return;
        }
        advance(players);
    }
}
