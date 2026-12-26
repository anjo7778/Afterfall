package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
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
    private static int bandageRequestTick;
    private static int doseDelay;
    private static boolean doseOrdered;
    private static boolean bitten;
    private static boolean dosed;
    private static boolean resumed;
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
            if (text.getKey().equals("message.afterfall.infection.exposed")
                    && text.getArgs()[0] instanceof Component cause
                    && cause.getContents() instanceof TranslatableContents kind
                    && kind.getKey().equals("message.afterfall.infection.bite")) bitten = true;
            if (text.getKey().equals("message.afterfall.infection.resumed")) {
                if (!dosed || resumed) throw new IllegalStateException("AF_COURSE unexpected expiry");
                resumed = true;
                LogUtils.getLogger().info("AF_COURSE expiry day={} message={}", day, event.getMessage().getString());
            }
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
                    || (PASS == 3 && (!doseOrdered || !wounded || !bitten || !taken || !resumed || day != 9))) {
                throw new IllegalStateException("AF_ROUTE incomplete journey on pass " + PASS + " day=" + day);
            }
            LogUtils.getLogger().info("AF_ROUTE client PASS {} bulletins={} health={} food={}", PASS, day,
                    player.getHealth(), player.getFoodData().getFoodLevel());
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            client.stop();
            return;
        }
        if (PASS != 3 || dosed) return;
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
        if (wounded && !treating && player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
            player.setXRot(-75);
            treating = true;
        }
        if (treating && player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
            use.setDown(true);
            return;
        }
        use.setDown(false);
        if (taken) {
            // Wait until the server has left tick sprint. Select the issued hotbar dose normally.
            if (day == 7 && ++doseDelay == 50) {
                if (!bitten || !player.getInventory().getItem(1).is(Afterfall.SUPPRESSANT.get())) {
                    throw new IllegalStateException("AF_COURSE missing bite or hospital supply");
                }
                player.getInventory().selected = 1;
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                dosed = true;
            }
            return;
        }
        var hit = player.pick(4, 1, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) return;
        var state = client.level.getBlockState(block.getBlockPos());
        if (bandageRequestTick == 0 && state.is(Blocks.BELL)) {
            LogUtils.getLogger().info("AF_ROUTE requesting hospital at {}", block.getBlockPos());
            bandageRequestTick = player.tickCount;
            player.connection.sendCommand("afterfall request hospital");
        } else if (!doseOrdered && state.is(Blocks.BELL) && player.tickCount - bandageRequestTick >= 30
                && player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
            player.connection.sendCommand("afterfall request suppressant");
            doseOrdered = true;
        } else if (doseOrdered && state.is(Blocks.CHEST) && player.tickCount % 10 == 0) {
            client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, block);
        }
    }
}
