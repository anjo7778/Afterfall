package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Supply one stack and a vantage point. Site selection, work and cancellation use the network commands. */
final class ConstructionClientCheck {
    private static final boolean DELIVERY = Boolean.getBoolean("afterfall.alpha4DeliveryCheck");
    static final boolean ENABLED = DELIVERY || Boolean.getBoolean("afterfall.alpha4BuildCheck");
    private static final String[] COMMANDS = DELIVERY
            ? new String[]{"queue barricade", "supply", "delegate"}
            : new String[]{"queue barricade", "work", "cancel 1"};
    private static final String[] REPLIES = DELIVERY
            ? new String[]{"status", "stock", "stock", "done"}
            : new String[]{"status", "status", "cancel"};
    private static volatile BlockPos depot;
    private static boolean positioned;
    private static int trips;
    private static boolean carrying;
    private static volatile BlockPos center;
    private static volatile int confirmed;
    private static BlockPos viewpoint;
    private static volatile boolean aimed;
    private static int sent;
    private static int aiming;

    private ConstructionClientCheck() {}

    // Require a walk between pickup and placement. Never prepare terrain or move the recruit.
    private static BlockPos route(ServerPlayer player, BlockPos center, BlockPos worker) {
        var level = player.serverLevel();
        for (var dir : Direction.Plane.HORIZONTAL) {
            var start = center.relative(dir, 7);
            if (!start.closerThan(worker, 5)) continue;
            boolean clear = true;
            for (int i = 1; i <= 7; i++) {
                var step = center.relative(dir, i);
                var floor = level.getBlockState(step.below());
                if (!level.noCollision(new AABB(step).expandTowards(0, 1, 0))
                        || !floor.isFaceSturdy(level, step.below(), Direction.UP)) {
                    clear = false;
                    break;
                }
            }
            if (clear) return start;
        }
        return null;
    }

    private static BlockPos viewpoint(ServerPlayer player, BlockPos center) {
        var level = player.serverLevel();
        // Plants can block the targeting ray even when they have no collision shape.
        for (var direction : Direction.Plane.HORIZONTAL) {
            var step = center.relative(direction);
            if (!level.isEmptyBlock(step) || !level.isEmptyBlock(step.above())) continue;
            var pos = step.relative(direction);
            if (level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above())
                    && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) return pos;
        }
        return null;
    }

    static boolean server(ServerPlayer player, SettlementRoster.Settlement site, BlockPos worker) {
        var level = player.serverLevel();
        if (center == null) {
            int range = DELIVERY ? 11 : 8;
            for (var pos : BlockPos.withinManhattan(worker, range, 2, range)) {
                if (!pos.closerThan(worker, range) || !level.noCollision(new AABB(pos).inflate(1, 0, 0))) continue;
                boolean clear = true;
                for (int x = -1; x <= 1; x++) {
                    var p = pos.offset(x, 0, 0);
                    if (!level.isEmptyBlock(p) || !level.isEmptyBlock(p.above())
                            || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)) clear = false;
                }
                if (!clear || !level.getEntities(player, new AABB(pos).inflate(1.5)).isEmpty()) continue;
                if (!DELIVERY && !pos.west().closerThan(worker, 6.5)) continue;
                viewpoint = viewpoint(player, pos);
                if (viewpoint == null) continue;
                if (DELIVERY) {
                    depot = route(player, pos, worker);
                    if (depot == null) continue;
                }
                player.teleportTo(viewpoint.getX() + 0.5, viewpoint.getY(), viewpoint.getZ() + 0.5);
                player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, DELIVERY ? 5 : 3));
                center = pos.immutable();
                LogUtils.getLogger().info("AF4 client site {} worker {}", center, worker);
                return false;
            }
            return false;
        }
        if (!aimed && player.blockPosition().equals(viewpoint)
                && player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP
                && hit.getBlockPos().equals(center.below())) {
            aimed = true;
            LogUtils.getLogger().info("AF4 server confirmed aimed ground {}", hit.getBlockPos());
        }
        if (DELIVERY) {
            if (confirmed == 1 && !positioned) {
                player.teleportTo(depot.getX() + 0.5, depot.getY(), depot.getZ() + 0.5);
                positioned = true;
            }
            var data = SettlementData.get(level.getServer()).orElseThrow();
            var stock = data.depot(site);
            if (stock != null && stock.carrying() != carrying) {
                carrying = stock.carrying();
                if (carrying) {
                    if (!CivilianDelivery.position(stock).equals(depot) || stock.stone() != 3 - trips
                            || Construction.completed(site) != trips || !depot.closerThan(worker, 3)
                            || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) {
                        throw new IllegalStateException("AF4 pickup mismatch");
                    }
                    LogUtils.getLogger().info("AF4 client pickup {} at {} worker {} stock {}", ++trips, depot, worker, stock.stone());
                }
            }
            if (confirmed < REPLIES.length) return false;
            if (trips != 3 || stock != null || !level.getBlockState(center).is(Blocks.COBBLESTONE)
                    || !level.getBlockState(center.east()).is(Blocks.COBBLESTONE)) {
                throw new IllegalStateException("AF4 automatic delivery mismatch");
            }
            LogUtils.getLogger().info("AF4 server delivery verified 3 pickups, 3 blocks, no depot");
        }
        if (confirmed < REPLIES.length) return false;
        if (!site.queue().isEmpty() || site.project().isPresent() || !level.getBlockState(center.west()).is(Blocks.COBBLESTONE)
                || player.getInventory().getItem(1).getCount() != 2 || player.getInventory().getItem(0).getCount() != 2) {
            throw new IllegalStateException("AF4 construction result mismatch");
        }
        return true;
    }

    static boolean client(Minecraft mc) {
        if (center == null || mc.player == null || mc.level == null) return false;
        var player = mc.player;
        mc.options.keyShift.setDown(false);
        if (confirmed == REPLIES.length) {
            player.getInventory().selected = 0;
            if (DELIVERY && (!mc.level.getBlockState(center).is(Blocks.COBBLESTONE)
                    || !mc.level.getBlockState(center.east()).is(Blocks.COBBLESTONE))) return true;
            return !mc.level.getBlockState(center.west()).is(Blocks.COBBLESTONE)
                    || player.getInventory().getItem(1).getCount() != 2;
        }
        if (sent == COMMANDS.length || sent != confirmed || !player.getInventory().getItem(1).is(Items.COBBLESTONE)) return true;
        if (DELIVERY && sent == 1 && !player.blockPosition().equals(depot)) return true;
        player.getInventory().selected = 1;
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(center));
        if (++aiming < 6 || !aimed) return true;
        String command = COMMANDS[sent++];
        player.connection.sendCommand("afterfall build " + command);
        return true;
    }

    static void reply(String key) {
        if (!ENABLED || !key.startsWith("message.afterfall.build.")) return;
        if (confirmed >= REPLIES.length || (sent <= confirmed && sent < COMMANDS.length)
                || !key.equals("message.afterfall.build." + REPLIES[confirmed])) {
            LogUtils.getLogger().error("AF4 unexpected construction reply {}", key);
            Minecraft.getInstance().stop();
            return;
        }
        confirmed++;
        LogUtils.getLogger().info("AF4 build reply {} {}", confirmed, key);
    }
}
