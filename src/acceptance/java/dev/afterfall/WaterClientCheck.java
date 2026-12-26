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
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolated client companion to the base check. The check reconnects to the same save once. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class WaterClientCheck {
    private static volatile int displayed = -1;
    private static volatile int sessions;
    private static volatile int observedSession;
    private static int waterLayers;
    private static boolean verifiedDrainOnHud;

    private WaterClientCheck() {}

    @SubscribeEvent
    public static void startFrame(RenderFrameEvent.Pre event) {
        waterLayers = 0;
    }

    @SubscribeEvent
    public static void afterLayer(RenderGuiLayerEvent.Post event) {
        var player = Minecraft.getInstance().player;
        if (player == null || !event.getName().toString().equals("thirstwastaken2:thirst_bar")) return;
        if (++waterLayers != 1) throw new IllegalStateException("AF_WATER duplicate provider layer in one frame");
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
            if (sessions == 2 && !verifiedDrainOnHud) {
                throw new IllegalStateException("AF_WATER disconnected before verifying depletion");
            }
            if (sessions == 1) {
                int[] expectedReserve = { 0, 1, 2, 4 };
                for (int grade = 0; grade < expectedReserve.length; grade++) {
                    ThirstManager.set(player, new ThirstData(8, 0, 0.0F, true));
                    var water = ThirstApi.waterBottle(grade);
                    player.setItemInHand(InteractionHand.MAIN_HAND, water);
                    var glass = water.finishUsingItem(player.level(), player);
                    player.setItemInHand(InteractionHand.MAIN_HAND, glass);
                    var after = ThirstManager.get(player);
                    if (!glass.is(Items.GLASS_BOTTLE) || glass.getCount() != 1
                            || after.thirst() != 14 || after.quenched() != expectedReserve[grade]) {
                        throw new IllegalStateException("AF_WATER failed at grade " + grade + " " + after);
                    }
                    LogUtils.getLogger().info("AF_WATER grade={} thirst={} reserve={}",
                            grade, after.thirst(), after.quenched());
                }
            }
        }
        // Provide two pending costs at once. Let the provider's normal player ticks spend
        // them. A second tick hook would consume the actual water point one tick early.
        if (sessions == 1 && player.tickCount == 260) {
            if (ThirstApi.thirst(player) != 14) throw new IllegalStateException("AF_WATER unexpected early drain");
            ThirstManager.set(player, new ThirstData(14, 1, 2 * ThirstData.EXHAUSTION_PER_POINT + 0.1F, true));
        }
        if (sessions == 1 && (player.tickCount == 261 || player.tickCount == 262)) {
            var state = ThirstManager.get(player);
            int expected = player.tickCount == 261 ? 14 : 13;
            LogUtils.getLogger().info("AF_WATER tick={} reserve={} water={}", player.tickCount,
                    state.quenched(), state.thirst());
            if (state.quenched() != 0 || state.thirst() != expected
                    || Hydration.read(player).orElse(-1) != expected || !ThirstManager.get(player).equals(state)) {
                throw new IllegalStateException("AF_WATER missing, duplicate or out-of-order drain");
            }
        }
        if (player.tickCount == 90 || (sessions == 1 && player.tickCount == 340)) {
            int expected = sessions == 1 && player.tickCount == 90 ? 14 : 13;
            int reading = Hydration.read(player).orElse(-1);
            LogUtils.getLogger().info("AF_WATER connection={} HUD session={} value={} report={}",
                    sessions, observedSession, displayed, reading);
            if (reading != expected || displayed != reading || sessions != observedSession) {
                throw new IllegalStateException("AF_WATER client layer and server hydration differ");
            }
            if (sessions == 1 && player.tickCount == 340) verifiedDrainOnHud = true;
        }
    }
}
