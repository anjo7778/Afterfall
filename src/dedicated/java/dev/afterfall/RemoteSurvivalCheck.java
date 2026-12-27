package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.client.ResponderRenderer;
import java.io.File;
import java.io.IOException;
import java.util.EnumSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

/** Verify the actual reply to a non-operator client rather than inspecting server memory. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RemoteSurvivalCheck {
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);
    private static final EnumSet<Responder.Role> DRAWN = EnumSet.noneOf(Responder.Role.class);
    private static int ticks;
    private static int bulletins;
    private static int orderTicks;
    private enum Order { APPROACH, MENU, READY, SENT, ISSUED, REPLAY, REFUSED }
    private static Order order = Order.APPROACH;
    private static String hospitalCommand;
    private static int alarms;
    private static boolean requested;
    private static boolean suppressed;
    private static boolean bleeding;
    private static String needs;

    private RemoteSurvivalCheck() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if ((PASS != 1 && PASS != 2) || event.isOverlay()
                || !(event.getMessage().getContents() instanceof TranslatableContents text)) return;
        if (text.getKey().equals("message.afterfall.outbreak.header")) bulletins++;
        if (text.getKey().equals("message.afterfall.warning.responder")) alarms++;
        if (PASS == 1 && order != Order.REFUSED) {
            switch (text.getKey()) {
                case "message.afterfall.dispatch.option.hospital" -> {
                    var action = event.getMessage().getStyle().getClickEvent();
                    if (order != Order.MENU || action == null || action.getAction() != ClickEvent.Action.RUN_COMMAND
                            || !"/afterfall request hospital".equals(action.getValue())) {
                        throw new IllegalStateException("AF_DEDICATED missing hospital action");
                    }
                    hospitalCommand = action.getValue().substring(1);
                    order = Order.READY;
                }
                case "message.afterfall.dispatch.hospital" -> {
                    if (order != Order.SENT) throw new IllegalStateException("AF_DEDICATED unexpected delivery");
                    order = Order.ISSUED;
                }
                case "message.afterfall.dispatch.contact" -> {
                    if (order != Order.REPLAY) throw new IllegalStateException("AF_DEDICATED contact lost");
                    order = Order.REFUSED;
                }
            }
        }
        if (!requested) return;
        switch (text.getKey()) {
            case "message.afterfall.infection.paused" -> suppressed = true;
            case "message.afterfall.wound.remaining" -> bleeding = true;
            case "message.afterfall.food" -> needs = event.getMessage().getString();
        }
    }

    @SubscribeEvent
    public static void rendered(RenderLivingEvent.Post<?, ?> event) {
        if ((PASS != 1 && PASS != 2) || !(event.getEntity() instanceof Responder staff)
                || !(event.getRenderer() instanceof ResponderRenderer renderer) || DRAWN.contains(staff.role)
                || staff.getMainHandItem().isEmpty()) return;
        var texture = renderer.getTextureLocation(staff);
        var expected = switch (staff.role) {
            case POLICE -> Items.WOODEN_SWORD;
            case SOLDIER -> Items.IRON_SWORD;
            case MEDIC -> Afterfall.BANDAGE.get();
            case RESCUE -> Items.LANTERN;
        };
        if (!staff.getMainHandItem().is(expected)) {
            throw new IllegalStateException("AF_DEDICATED wrong equipment for " + staff.role);
        }
        if (!texture.getNamespace().equals(Afterfall.MOD_ID)
                || !texture.getPath().equals("textures/entity/" + staff.role.id + ".png")
                || Minecraft.getInstance().getResourceManager().getResource(texture).isEmpty()) {
            throw new IllegalStateException("AF_DEDICATED missing uniform " + texture);
        }
        DRAWN.add(staff.role);
    }

    static int elapsed() {
        return ticks;
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) throws IOException {
        var client = Minecraft.getInstance();
        if ((PASS != 1 && PASS != 2) || client.player == null || client.level == null) return;
        if (ticks == 0) {
            if (client.screen != null || client.player.tickCount < 20) return;
            // The test server stows exactly one returned glass in slot 9 after a real Use action.
            if (ModList.get().isLoaded("thirstwastaken2") &&
                    !client.player.getInventory().getItem(9).is(Items.GLASS_BOTTLE)) return;
            client.player.connection.sendCommand("afterfall_fixture_ready");
        }
        if (PASS == 1 && ticks == 80 && !orderBandage(client)) return;
        ticks++;
        // Frame the post after any bottle use and before the scripted injury.
        if (ticks == 60 || ticks == 105) {
            client.player.setYRot(0);
            client.player.setXRot(7);
        }
        if (PASS == 1 && ticks == 60) {
            client.options.hideGui = true;
            client.options.fov().set(48);
        }
        if (PASS == 1 && ticks == 79) {
            capture(client, "afterfall-responders.png");
            client.options.fov().set(70);
            client.options.hideGui = false;
        }
        if (ticks == 160) {
            if (client.getSingleplayerServer() != null || (PASS == 2 && bulletins != 0)) {
                throw new IllegalStateException("AF_DEDICATED wrong server or repeated bulletin");
            }
            requested = true;
            client.player.connection.sendCommand("afterfall status");
        }
        if (PASS == 2 && ticks == 192) capture(client, "afterfall-hud.png");
        if (ticks != 220) return;
        if (alarms != (PASS == 2 ? 1 : 0)) {
            throw new IllegalStateException("AF_DEDICATED expected one local chat warning only on restart, got " + alarms);
        }
        if (DRAWN.size() != 4) throw new IllegalStateException("AF_DEDICATED only rendered " + DRAWN);
        LogUtils.getLogger().info("AF_DEDICATED rendered roles and equipment {}", DRAWN);
        boolean water = ModList.get().isLoaded("thirstwastaken2");
        if (!suppressed || !bleeding || needs == null || !client.player.getMainHandItem().is(Afterfall.BANDAGE.get())
                || (water ? !needs.contains("Water 14/20") : needs.contains("Water "))
                || (PASS == 1 ? bulletins < 3 : bulletins != 1)) {
            throw new IllegalStateException("AF_DEDICATED report mismatch " + needs + " bulletins=" + bulletins
                    + " suppressed=" + suppressed + " bleeding=" + bleeding);
        }
        LogUtils.getLogger().info("AF_DEDICATED client PASS {} reports={} warnings={} {}", PASS, bulletins, alarms, needs);
        client.level.disconnect();
        client.disconnect(new TitleScreen());
        client.stop();
    }

    private static boolean orderBandage(Minecraft client) {
        if (++orderTicks > 360) {
            throw new IllegalStateException("AF_DEDICATED order timeout in " + order);
        }
        var player = client.player;
        var hit = player.pick(4, 1, false);
        boolean facing = hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                && client.level.getBlockState(block.getBlockPos()).is(Blocks.BELL);
        if (order == Order.APPROACH && facing) {
            order = Order.MENU;
            player.connection.sendCommand("afterfall status");
        } else if (order == Order.READY && facing) {
            order = Order.SENT;
            player.connection.sendCommand(hospitalCommand);
        } else if (order == Order.ISSUED && !facing && player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
            // The server has returned us to the original position beyond reach. Try the old link again.
            order = Order.REPLAY;
            player.connection.sendCommand(hospitalCommand);
        } else if (order == Order.REFUSED) {
            LogUtils.getLogger().info("AF_DEDICATED menu PASS bandage delivered, stale action refused");
            return true;
        }
        return false;
    }

    private static void capture(Minecraft client, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            image.writeToFile(new File(name));
        }
    }
}
