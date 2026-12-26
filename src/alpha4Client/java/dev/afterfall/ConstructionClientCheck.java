package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Supply one stack and a vantage point. Site selection, work and cancellation use the network commands. */
final class ConstructionClientCheck {
    static final boolean ENABLED = Boolean.getBoolean("afterfall.alpha4BuildCheck");
    private static volatile BlockPos center;
    private static volatile int confirmed;
    private static int sent;
    private static int aiming;

    private ConstructionClientCheck() {}

    static boolean server(ServerPlayer player, SettlementRoster.Settlement site, BlockPos worker) {
        var level = player.serverLevel();
        if (center == null) {
            for (var pos : BlockPos.withinManhattan(worker, 5, 2, 5)) {
                if (!pos.closerThan(worker, 5) || !level.noCollision(new AABB(pos).inflate(1, 0, 0))) continue;
                boolean clear = true;
                for (int x = -1; x <= 1; x++) {
                    var p = pos.offset(x, 0, 0);
                    if (!level.isEmptyBlock(p) || !level.isEmptyBlock(p.above())
                            || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)) clear = false;
                }
                if (!clear || !level.noCollision(new AABB(pos.south()).expandTowards(0, 1, 1))
                        || !level.getBlockState(pos.south(2).below()).isFaceSturdy(level, pos.south(2).below(), Direction.UP)
                        || !level.getEntities(player, new AABB(pos).inflate(1.5)).isEmpty()) continue;
                player.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 2.5);
                player.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 3));
                center = pos.immutable();
                LogUtils.getLogger().info("AF4 client site {} worker {}", center, worker);
                return false;
            }
            return false;
        }
        if (confirmed < 3) return false;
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
        if (confirmed == 3) {
            player.getInventory().selected = 0;
            return !mc.level.getBlockState(center.west()).is(Blocks.COBBLESTONE)
                    || player.getInventory().getItem(1).getCount() != 2;
        }
        if (sent != confirmed || !player.getInventory().getItem(1).is(Items.COBBLESTONE)) return true;
        player.getInventory().selected = 1;
        player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(center));
        if (++aiming < 6) return true;
        String command = switch (sent) {
            case 0 -> "queue barricade";
            case 1 -> "work";
            default -> "cancel 1";
        };
        sent++;
        player.connection.sendCommand("afterfall build " + command);
        return true;
    }

    static void reply(String key) {
        if (!ENABLED || !key.startsWith("message.afterfall.build.")) return;
        if (sent <= confirmed || !key.equals("message.afterfall.build." + (confirmed == 2 ? "cancel" : "status"))) {
            throw new IllegalStateException("AF4 construction reply " + key);
        }
        confirmed++;
        LogUtils.getLogger().info("AF4 build reply {} {}", confirmed, key);
    }
}
