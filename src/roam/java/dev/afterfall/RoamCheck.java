package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One fresh, unsurveyed first night. No preselected seed, landmarks, equipment or enemies. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RoamCheck {
    enum Stage { TITLE, FORAGE, WAIT, NIGHT, LEAVE, REOPEN, LOAD, DONE, FAILED }
    private static final String WORLD = "night-" + UUID.randomUUID();
    private static final RoamControls controls = new RoamControls();
    private static final RoamWatch watch = new RoamWatch();
    private static volatile Stage stage = Stage.TITLE;
    private static int messages;

    private RoamCheck() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (!event.isOverlay() && event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.afterfall.outbreak.header")) {
            LogUtils.getLogger().info("AF_ROAM bulletin={} day={}", ++messages, text.getArgs()[0]);
        }
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) {
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    new GameRules(), WorldDataConfiguration.DEFAULT);
            var options = WorldOptions.defaultWithRandomSeed();
            LogUtils.getLogger().info("AF_ROAM fresh world={} seed={}", WORLD, options.seed());
            stage = Stage.FORAGE;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, options,
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), title);
            return;
        }
        if (stage == Stage.REOPEN && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            stage = Stage.LOAD;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF_ROAM reopen"); });
            return;
        }
        if (mc.level == null || mc.player == null || mc.gameMode == null) return;
        Stage current = stage;
        controls.release(mc);
        if (current == Stage.LEAVE || current == Stage.DONE || current == Stage.FAILED) {
            stage = Stage.REOPEN;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (current == Stage.LEAVE) mc.setScreen(new TitleScreen());
            else {
                LogUtils.getLogger().info("AF_ROAM {} messages={}", current == Stage.DONE && messages == 1
                        ? "PASS" : "INCOMPLETE", messages);
                mc.stop();
            }
        } else if (mc.screen == null && mc.player.tickCount >= 60) {
            if (current == Stage.FORAGE) controls.forage(mc, mc.player);
            if (current == Stage.NIGHT) controls.move(mc, mc.player);
        }
    }

    @SubscribeEvent
    public static void mined(BlockEvent.BreakEvent event) {
        if (stage == Stage.FORAGE && event.getPlayer() instanceof ServerPlayer && !event.isCanceled()) {
            watch.mined(event.getPos(), event.getState());
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        Stage current = stage;
        switch (current) {
            case FORAGE, WAIT, NIGHT, LOAD -> stage = watch.tick(player, current);
            default -> {}
        }
    }
}
