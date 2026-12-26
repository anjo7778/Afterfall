package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Isolated client companion to the base check. The check reconnects to the same save once. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class WaterClientCheck {
    private static volatile int displayed = -1;
    private static volatile int visibleBottles;
    private static volatile int sessions;
    private static volatile int observedSession;
    private static volatile boolean respawned;
    private static volatile boolean observedRespawn;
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
        visibleBottles = player.getInventory().countItem(Items.GLASS_BOTTLE);
        observedSession = sessions;
        observedRespawn = respawned;
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || event.isEndConquered()) return;
        if (sessions != 2 || respawned || !ThirstManager.get(player).equals(ThirstData.full())) {
            throw new IllegalStateException("AF_WATER unexpected state on respawn " + ThirstManager.get(player));
        }
        respawned = true;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (!respawned && player.tickCount == 20) {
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
                    // Dirty-water poison can change health in the later, independent bandage check.
                    player.removeAllEffects();
                }
                // Stow the last empty bottle before the shared chest-to-hotbar check.
                if (!player.getInventory().getItem(9).isEmpty()) throw new IllegalStateException("Occupied test slot");
                player.getInventory().setItem(9, player.getMainHandItem());
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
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
            int expected = respawned ? ThirstData.MAX : (sessions == 1 && player.tickCount == 90 ? 14 : 13);
            int reading = Hydration.read(player).orElse(-1);
            LogUtils.getLogger().info("AF_WATER connection={} HUD session={} value={} report={} respawned={} reserve={}",
                    sessions, observedSession, displayed, reading, respawned, ThirstManager.get(player).quenched());
            if (reading != expected || displayed != reading || sessions != observedSession
                    || observedRespawn != respawned
                    || (respawned && ThirstManager.get(player).quenched() != ThirstData.full().quenched())) {
                throw new IllegalStateException("AF_WATER client layer and server hydration differ");
            }
            if (!respawned) {
                var inventory = player.getInventory();
                if (!inventory.getItem(9).is(Items.GLASS_BOTTLE) || inventory.countItem(Items.GLASS_BOTTLE) != 1
                        || visibleBottles != 1) {
                    throw new IllegalStateException("AF_WATER lost, moved or duplicated the stowed bottle");
                }
                if (sessions == 2) LogUtils.getLogger().info("AF_WATER rejoined after crafting, glass=1 slot=9");
            }
            if (sessions == 1 && player.tickCount == 340) verifiedDrainOnHud = true;
        }
    }
}
