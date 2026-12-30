package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-building-survey.init.gradle. One new world with seed 3770, one process. It lets the game generate one
 * quarter of Calvale, 24 by 24 chunks, in batches, and saves. building_survey.py reads the stopped save.
 *
 * <p>The player stays a spectator at the world spawn. Each chunk has its own ticket at the lowest level that still completes it, so
 * nothing there ticks. No block is changed and nothing is spawned.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class BuildingSurvey {
    private static final int QUARTER = Integer.getInteger("afterfall.surveyQuarter", -1);
    private static final String WORLD = "zct-survey";
    private static final long SEED = 3770L;
    private static final ChunkPos CENTER = new ChunkPos(201, -122);
    private static final int SIDE = 24;
    private static final int BATCH = 8;
    private static final int AWAY = 40;
    private static final long LIMIT = 2_400_000_000_000L;
    private static final long MENU_LIMIT = 60_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_survey", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, LEAVE, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static int batch;
    private static long batchBegan;
    private static List<ChunkPos> wanted = List.of();

    private BuildingSurvey() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        var screen = client.screen == null ? "none" : client.screen.getClass().getName();
        require(System.nanoTime() - began < (stage == Stage.TITLE ? MENU_LIMIT : LIMIT), "timed out at " + stage + " on " + screen);
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screen.equals(PROFILE_SCREEN))) {
            require(QUARTER >= 0 && QUARTER < 4, "unknown quarter " + QUARTER);
            require(ModList.get().isLoaded("zct_cities") && !ModList.get().isLoaded("tacz"), "expected ZCT Cities alone");
            began = System.nanoTime();
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SPECTATOR, false, Difficulty.PEACEFUL, true,
                    rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
        } else if (stage == Stage.LEAVE) {
            stage = Stage.DONE;
            client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            LogUtils.getLogger().info("AF_ZCT_SURVEY DONE quarter={}", QUARTER);
            client.stop();
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var chunks = server.overworld().getChunkSource();
        if (stage == Stage.JOINING) {
            require(server.overworld().getSeed() == SEED && player.isSpectator(), "unexpected world or game mode");
            require(player.chunkPosition().getChessboardDistance(CENTER) > AWAY + SIDE, "the player is too close to the city");
            require(server.getPackRepository().getSelectedIds().contains("file/no-tacz"), "the no-tacz overlay is not enabled");
            begin(chunks);
            stage = Stage.GENERATING;
        } else if (stage == Stage.GENERATING && server.getTickCount() % 10 == 0) {
            if (wanted.stream().anyMatch(pos -> chunks.getChunkNow(pos.x, pos.z) == null)) return;
            LogUtils.getLogger().info("AF_ZCT_SURVEY batch={} chunks={} seconds={}", batch, wanted.size(),
                    (System.nanoTime() - batchBegan) / 1_000_000_000L);
            for (var pos : wanted) chunks.removeRegionTicket(TICKET, pos, 0, pos);
            batch++;
            if (batch == (SIDE / BATCH) * (SIDE / BATCH)) stage = Stage.LEAVE;
            else begin(chunks);
        }
    }

    private static void begin(net.minecraft.server.level.ServerChunkCache chunks) {
        int west = CENTER.x - SIDE + (QUARTER % 2) * SIDE + (batch % (SIDE / BATCH)) * BATCH;
        int north = CENTER.z - SIDE + (QUARTER / 2) * SIDE + (batch / (SIDE / BATCH)) * BATCH;
        var next = new ArrayList<ChunkPos>();
        for (int x = west; x < west + BATCH; x++) {
            for (int z = north; z < north + BATCH; z++) next.add(new ChunkPos(x, z));
        }
        wanted = next;
        batchBegan = System.nanoTime();
        for (var pos : wanted) chunks.addRegionTicket(TICKET, pos, 0, pos); // Complete, but never ticking.
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_ZCT_SURVEY failed " + check);
    }
}
