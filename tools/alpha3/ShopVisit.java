package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

/** Disposable loopback client only. The operator must position Dev in the test shop. */
@EventBusSubscriber(modid = "afterfall", value = Dist.CLIENT)
public final class ShopVisit {
    private static final int PASS = Integer.getInteger("afterfall.shopPass", 0);
    private static final BlockPos TARGET = new BlockPos(3186, 68, -1934);
    private static FrameWindow frames = new FrameWindow();
    private static long start, previous;
    private static int window, ticks, menuTicks, moves;
    private static boolean closed;

    private static boolean active(Minecraft client) {
        if (PASS != 1 && PASS != 2) return false;
        var server = client.getCurrentServer();
        return server != null && server.ip.matches("127[.]0[.]0[.]1:[0-9]+")
                && client.level != null && client.player != null
                && client.player.getGameProfile().getName().equals("Dev");
    }

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Post event) {
        if (window == 2 || !active(Minecraft.getInstance())) return;
        long now = System.nanoTime();
        if (start == 0) {
            start = previous = now;
            return;
        }
        if (now <= previous) return;
        frames.add(now - previous);
        previous = now;
        if (now - start >= 20_000_000_000L) {
            LogUtils.getLogger().info("SHOP pass={} window={} {}", PASS, window, frames.summarize());
            window++;
            frames = new FrameWindow();
            start = previous = 0;
        }
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) throws java.io.IOException {
        var client = Minecraft.getInstance();
        if (!active(client) || client.gameMode == null) return;
        var player = client.player;
        if (++ticks > 2400) {
            LogUtils.getLogger().error("SHOP timeout at {} screen={}", player.position(), client.screen);
            client.stop();
            return;
        }
        if (window < 2) return;
        if (closed) {
            if (++menuTicks == 40) {
                LogUtils.getLogger().info("SHOP pass={} moves={} inventory={}", PASS, moves, player.getInventory().items);
                client.stop();
            }
            return;
        }
        if (player.distanceToSqr(3187.5, 67, -1933.5) > 0.25
                || !client.level.getBlockState(TARGET).is(Blocks.BARREL)) return;
        if (client.screen == null && ticks % 20 == 0 && menuTicks == 0) {
            player.setYRot(90);
            player.setXRot(0);
            var hit = new BlockHitResult(Vec3.atCenterOf(TARGET).add(0.5, 0, 0), Direction.EAST, TARGET, false);
            client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        }
        if (!(player.containerMenu instanceof ChestMenu menu)) return;
        if (++menuTicks == 40) {
            try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
                image.writeToFile(new java.io.File("shop-" + PASS + ".png"));
            }
        }
        if (menuTicks < 60 || menuTicks % 6 != 0) return;
        for (int i = 0; i < menu.getRowCount() * 9; i++) {
            var item = menu.getSlot(i).getItem();
            if (item.isEmpty()) continue;
            if (PASS == 2 || moves >= 27) {
                LogUtils.getLogger().error("SHOP unexpected item {}", item);
                client.stop();
                return;
            }
            LogUtils.getLogger().info("SHOP take {}", item);
            client.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.QUICK_MOVE, player);
            moves++;
            return;
        }
        player.closeContainer();
        closed = true;
        menuTicks = 0;
    }
}
