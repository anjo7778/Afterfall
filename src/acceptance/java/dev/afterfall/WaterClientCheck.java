package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolated client companion to the base check. The check reconnects to the same save once. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class WaterClientCheck {
    private static volatile int displayed = -1;
    private static volatile int sessions;
    private static volatile int observedSession;

    private WaterClientCheck() {}

    @SubscribeEvent
    public static void afterLayer(RenderGuiLayerEvent.Post event) {
        var player = Minecraft.getInstance().player;
        if (player == null || !event.getName().toString().equals("thirstwastaken2:thirst_bar")) return;
        displayed = ThirstApi.thirst(player);
        observedSession = sessions;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (player.tickCount == 20) {
            sessions++;
            if (sessions == 1) {
                for (int grade = 0; grade <= 3; grade++) {
                    ThirstManager.set(player, new ThirstData(8, 0, 0.0F, true));
                    var water = ThirstApi.waterBottle(grade);
                    player.setItemInHand(InteractionHand.MAIN_HAND, water);
                    var glass = water.finishUsingItem(player.level(), player);
                    player.setItemInHand(InteractionHand.MAIN_HAND, glass);
                    if (!glass.is(Items.GLASS_BOTTLE) || ThirstApi.thirst(player) != 14) {
                        throw new IllegalStateException("AF_WATER failed at grade " + grade);
                    }
                }
            }
        }
        if (player.tickCount == 90) {
            int reading = Hydration.read(player).orElse(-1);
            LogUtils.getLogger().info("AF_WATER connection={} HUD session={} value={} report={}",
                    sessions, observedSession, displayed, reading);
            if (reading != 14 || displayed != reading || sessions != observedSession) {
                throw new IllegalStateException("AF_WATER client layer and server hydration differ");
            }
        }
    }
}
