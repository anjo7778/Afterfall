package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Disposable loopback client. Never write inventory, health, district or clock state. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class VillageClient {
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);
    private static int day;
    private static boolean requested;
    private static boolean wounded;
    private static boolean treating;
    private static boolean taken;
    private static boolean finished;

    private VillageClient() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if ((PASS != 3 && PASS != 4) || event.isOverlay()) return;
        if (event.getMessage().getContents() instanceof TranslatableContents text) {
            if (text.getKey().equals("message.afterfall.outbreak.header")) {
                Object argument = text.getArgs()[0];
                int next = argument instanceof Number n ? n.intValue() : Integer.parseInt(argument.toString());
                if (PASS == 4 || next != day + 1) throw new IllegalStateException("AF_ROUTE unexpected bulletin " + next);
                day = next;
                LogUtils.getLogger().info("AF_ROUTE bulletin day={}", day);
            }
            if (text.getKey().equals("message.afterfall.wound.start")) wounded = true;
        }
        if (event.getMessage().getString().equals("AF_ROUTE verified " + PASS)) finished = true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (PASS != 3 && PASS != 4) return;
        var client = Minecraft.getInstance();
        var player = client.player;
        if (player == null || client.gameMode == null || client.level == null) return;
        if (finished) {
            if (!player.isAlive() || player.getInventory().isEmpty() || client.getSingleplayerServer() != null
                    || (PASS == 3 && (!requested || !wounded || !taken || day != 9))) {
                throw new IllegalStateException("AF_ROUTE incomplete journey on pass " + PASS + " day=" + day);
            }
            LogUtils.getLogger().info("AF_ROUTE client PASS {} bulletins={} health={} food={}", PASS, day,
                    player.getHealth(), player.getFoodData().getFoodLevel());
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            client.stop();
            return;
        }
        if (PASS != 3 || taken) return;
        var use = client.options.keyUse;
        if (player.containerMenu instanceof ChestMenu menu) {
            use.setDown(false);
            int moved = 0;
            for (int index = 0; index < menu.getRowCount() * 9; index++) {
                if (!menu.getSlot(index).hasItem()) continue;
                client.gameMode.handleInventoryMouseClick(menu.containerId, index, 0, ClickType.QUICK_MOVE, player);
                moved++;
            }
            if (moved > 0) {
                player.closeContainer();
                taken = true;
            }
            return;
        }
        if (client.screen != null) return;
        if (wounded && player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
            if (!treating) player.setXRot(-75);
            treating = true;
            use.setDown(true);
            return;
        }
        use.setDown(false);
        var hit = player.pick(4, 1, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) return;
        var state = client.level.getBlockState(block.getBlockPos());
        if (!requested && state.is(Blocks.BELL)) {
            LogUtils.getLogger().info("AF_ROUTE requesting hospital at {}", block.getBlockPos());
            requested = true;
            player.connection.sendCommand("afterfall request hospital");
        } else if (treating && state.is(Blocks.CHEST) && player.tickCount % 10 == 0) {
            client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, block);
        }
    }
}
