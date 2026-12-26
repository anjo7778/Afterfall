package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Integrated Survival profile. Only supply inventory and position the player. */
final class CampClientCheck {
    static final boolean ENABLED = Boolean.getBoolean("afterfall.alpha4CampClientCheck");
    private record Plot(BlockPos center, BlockPos view) {}
    private static final String[] COMMANDS = {"camp sponsor", "build status", "camp barricade",
            "camp reclaim", "camp reclaim"};
    private static final String[] REPLIES = {"camp.independent", "build.owner", "build.stock",
            "build.returned", "build.return"};
    private static volatile int replies;
    private static volatile Plot plot;
    private static volatile boolean aimed;
    private static volatile boolean replayReady;
    private static volatile boolean verified;
    private static volatile String failure;
    private static boolean sponsored;
    private static boolean funded;
    private static boolean placed;
    private static int sent;
    private static int steady;

    private CampClientCheck() {}

    static void equip(ServerPlayer player) {
        player.getInventory().setItem(0, new ItemStack(Items.BREAD, 2));
        player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 3));
    }

    static boolean suitable(ServerPlayer player, Villager v) {
        return !v.isInWall() && !v.isNoAi() && findPlot(player, v, v.getBlockX(), v.getBlockZ()) != null;
    }

    private static Plot findPlot(ServerPlayer player, Villager founder, int xHome, int zHome) {
        var level = player.serverLevel();
        for (var center : BlockPos.withinManhattan(founder.blockPosition(), 6, 2, 6)) {
            var view = ConstructionClientCheck.viewpoint(player, center);
            if (view == null || !view.closerToCenterThan(founder.position(), 3.5)
                    || Math.hypot(view.getX() + 0.5 - xHome, view.getZ() + 0.5 - zHome) >= 11
                    || !level.getEntities(player, new AABB(center).inflate(1, 0, 0)).isEmpty()) continue;
            // Avoid selecting a depot through a house or across an obstructed lane.
            if (level.clip(new ClipContext(founder.getEyePosition(), Vec3.atCenterOf(view),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, founder)).getType() != HitResult.Type.MISS) continue;
            boolean clear = true;
            for (int x = -1; x <= 1; x++) {
                var pos = center.offset(x, 0, 0);
                if (!level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())
                        || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) clear = false;
            }
            if (clear) return new Plot(center.immutable(), view.immutable());
        }
        return null;
    }

    static void server(ServerPlayer player, UUID target) {
        if (failure != null || verified || replies == 0) return;
        var level = player.serverLevel();
        var data = SettlementData.get(level.getServer()).orElseThrow();
        var site = data.civilianHome(target);
        if (player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || data.settlements().size() != 1
                || data.survivors().size() != 1 || site == null || site.kind() != SettlementRoster.Owner.FACTION
                || !target.equals(site.owner()) || data.ration(target) == null || (!sponsored && data.ration(target).bread() != 1)
                || player.getInventory().getItem(0).getCount() != 1
                || !(level.getEntity(target) instanceof Villager founder)) {
            failure = "ownership, founder or sponsorship cost";
            return;
        }
        sponsored = true;
        if (plot == null) {
            var candidate = findPlot(player, founder, site.x(), site.z());
            if (candidate == null) return;
            var view = candidate.view();
            player.teleportTo(view.getX() + 0.5, view.getY(), view.getZ() + 0.5);
            plot = candidate;
            LogUtils.getLogger().info("AF4 independent founder {} plot {}", target, candidate);
        }
        var center = plot.center();
        if (!aimed && player.getMainHandItem().is(Items.COBBLESTONE) && player.blockPosition().equals(plot.view())
                && player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP
                && hit.getBlockPos().equals(center.below())) aimed = true;
        var stock = data.depot(site);
        if (stock != null) {
            int done = Construction.completed(site);
            if (level.getGameTime() % 100 == 0) {
                LogUtils.getLogger().info("AF4 founder {} stock {} placed {}", founder.position(), stock, done);
            }
            if (stock.sponsor().filter(player.getUUID()::equals).isEmpty()
                    || stock.worker().filter(target::equals).isEmpty() || site.queue().size() != 1
                    || stock.stone() != 3 - done || !player.getInventory().getItem(1).isEmpty()) {
                failure = "wrong funding or worker";
                return;
            }
            if (done == 0) funded = true;
            if (done == 1 && level.getBlockState(center.west()).is(Blocks.COBBLESTONE)) placed = true;
        }
        if (replies == 4 && player.getInventory().selected == 2 && player.getMainHandItem().isEmpty()) {
            replayReady = true;
        }
        if (replies == REPLIES.length) {
            var refund = player.getInventory().getItem(1);
            if (!funded || !placed || !replayReady || stock != null || !site.queue().isEmpty() || site.project().isPresent()
                    || !refund.is(Items.COBBLESTONE) || refund.getCount() != 2
                    || !player.getInventory().getItem(2).isEmpty()
                    || !level.getBlockState(center.west()).is(Blocks.COBBLESTONE)
                    || !level.isEmptyBlock(center) || !level.isEmptyBlock(center.east())) {
                failure = "server refund or duplicate placement";
                return;
            }
            LogUtils.getLogger().info("AF4 camp server faction=1 citizen=1 bread=1 funded=3 placed=1 refund=2 replay=0");
            verified = true;
        }
    }

    static void reply(String key) {
        if (!key.startsWith("message.afterfall.camp.") && !key.startsWith("message.afterfall.build.")) return;
        if (replies >= sent || !key.equals("message.afterfall." + REPLIES[replies])) {
            failure = "unexpected reply " + key;
            return;
        }
        LogUtils.getLogger().info("AF4 camp reply {} {}", replies, key);
        replies++;
    }

    static void client(Minecraft mc, UUID target) {
        var player = mc.player;
        if (failure != null) {
            LogUtils.getLogger().error("AF4 camp failure {}", failure);
            mc.stop();
            return;
        }
        if (sent != replies) return;
        if (sent == 0) {
            if (!player.getMainHandItem().is(Items.BREAD)) return;
            var nearby = mc.level.getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(4),
                    v -> v.getUUID().equals(target));
            if (nearby.isEmpty()) return;
            var v = nearby.getFirst();
            player.lookAt(EntityAnchorArgument.Anchor.EYES, v.getEyePosition());
            if (!(mc.hitResult instanceof EntityHitResult hit) || hit.getEntity() != v || ++steady < 3) return;
        } else if (sent == 1) {
            if (player.getInventory().getItem(0).getCount() != 1) return;
        } else if (sent == 2) {
            if (plot == null) return;
            player.getInventory().selected = 1;
            player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(plot.center()));
            if (!aimed || !player.getMainHandItem().is(Items.COBBLESTONE)) return;
        } else if (sent == 3) {
            if (!player.getMainHandItem().isEmpty()
                    || !mc.level.getBlockState(plot.center().west()).is(Blocks.COBBLESTONE)) return;
        } else if (sent == 4) {
            if (player.getInventory().getItem(1).getCount() != 2) return;
            player.getInventory().selected = 2;
            if (!replayReady) return;
        } else {
            if (!verified) return;
            var refund = player.getInventory().getItem(1);
            if (!refund.is(Items.COBBLESTONE) || refund.getCount() != 2 || !player.getMainHandItem().isEmpty()
                    || !player.getInventory().getItem(0).is(Items.BREAD) || player.getInventory().getItem(0).getCount() != 1
                    || !mc.level.getBlockState(plot.center().west()).is(Blocks.COBBLESTONE)
                    || !mc.level.isEmptyBlock(plot.center()) || !mc.level.isEmptyBlock(plot.center().east())) {
                failure = "client refund or duplicate placement";
                return;
            }
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF4 CLIENT PASS independent sponsorship, owner denial, funding, partial reclaim, replay denial");
            mc.stop();
            return;
        }
        player.connection.sendCommand("afterfall " + COMMANDS[sent++]);
    }
}
