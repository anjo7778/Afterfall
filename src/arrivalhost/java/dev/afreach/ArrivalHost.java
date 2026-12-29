package dev.afreach;

import com.mojang.logging.LogUtils;
import dev.afterfall.Afterfall;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Host for Phase 1's ArrivalObserver. No build of this repository compiles it, because ArrivalHandoff belongs to Phase 1. It makes one new
 * world, takes the first player where the game put them, looks once for a ZCT street around them, and hands it over once.
 *
 * <p>It only reads. Nothing here moves the player, chooses a spawn, loads a chunk, spawns a mob or sets the time. After the handover it does
 * nothing more, and Phase 1 ends the run. Without a street the result is no_site, and incomplete if the search could not be finished. Both
 * end the game with an error, so that neither can look like a success. The handover comes by day, for Afterfall's daylight spawning. Never build it together with CalvaleHost, which makes its own world.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ArrivalHost {
    private static final String WORLD = "zct-arrival-host";
    private static final long SEED = 3770L;
    /** The player, and every chunk the search may read, must have been there for this many ticks without a break. */
    private static final int AGE = 20;
    private static final int WAIT_TICKS = 2400;
    private static final long LIMIT = 900_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";

    private enum Stage { TITLE, ARRIVING, LOADING, SEARCHING, FROZEN, ENDED, HANDED }

    private static volatile Stage stage = Stage.TITLE;
    private static volatile String result;
    private static long began;
    // Server thread only.
    private static UUID owner;
    private static BlockPos home;
    private static int since;
    private static int loadedSince;
    private static ResidentStreet street;

    private ArrivalHost() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (stage == Stage.HANDED || client.getOverlay() != null) return;
        if (began == 0) began = System.nanoTime();
        if (stage == Stage.ENDED) {
            if (client.level != null) client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            throw new IllegalStateException("AF_ARRIVAL_HOST ended without a handover, " + result);
        }
        if (System.nanoTime() - began > LIMIT) throw new IllegalStateException("AF_ARRIVAL_HOST result=incomplete timed out at " + stage);
        String screen = client.screen == null ? "none" : client.screen.getClass().getName();
        if (stage != Stage.TITLE || !(client.screen instanceof TitleScreen) && !screen.equals(PROFILE_SCREEN)) return;
        if (!ModList.get().isLoaded("zct_cities")) throw new IllegalStateException("AF_ARRIVAL_HOST result=incomplete ZCT Cities is not loaded");
        if (Files.exists(client.gameDirectory.toPath().resolve("saves").resolve(WORLD))) {
            throw new IllegalStateException("AF_ARRIVAL_HOST result=incomplete the world already exists");
        }
        stage = Stage.ARRIVING;
        var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT);
        client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.ENDED || stage == Stage.HANDED) return;
        var server = event.getServer();
        if (server.isDedicatedServer()) return;
        var players = server.getPlayerList().getPlayers();
        if (stage == Stage.ARRIVING && players.isEmpty()) return;
        if (players.size() != 1) {
            end("incomplete", players.size() + " players");
            return;
        }
        var player = players.getFirst();
        var level = server.overworld();
        int now = server.getTickCount();
        if (stage == Stage.ARRIVING) arrive(level, player, now);
        String wrong = conditions(level, player);
        if (wrong != null) {
            end("incomplete", wrong);
            return;
        }
        var land = new Resident(level);
        switch (stage) {
            case LOADING -> {
                if (!loaded(level)) loadedSince = now;
                if (player.tickCount >= AGE && now - loadedSince >= AGE) {
                    street = new ResidentStreet(land, home.getX(), home.getZ());
                    stage = Stage.SEARCHING;
                } else if (now - since > WAIT_TICKS) {
                    end("incomplete", "the land around the player did not stay loaded");
                }
            }
            case SEARCHING -> {
                var state = street.step();
                if (state == ResidentStreet.State.SEARCHING) return;
                LogUtils.getLogger().info("AF_ARRIVAL_HOST search state={} centers={} reads={} without_city={} site={}", state, street.centersDone(),
                        street.reads(), street.withoutCity(), street.site());
                switch (state) {
                    case FOUND -> stage = Stage.FROZEN; // Checked again on the next tick. There is no second search.
                    case NONE -> end("no_site", "no street fits around " + home.toShortString());
                    default -> end("incomplete", "a chunk was unloaded during the search");
                }
            }
            case FROZEN -> {
                var site = street.site();
                if (!ResidentStreet.holds(land, home.getX(), home.getZ(), site)) {
                    end("incomplete", "the street changed after it was found");
                    return;
                }
                if (!level.isDay() || level.isRaining()) { // Afterfall's daylight spawning needs a clear day. A new world begins with one.
                    end("incomplete", "no clear day at time " + level.getDayTime());
                    return;
                }
                var feet = new ArrayList<BlockPos>();
                for (int along = 0; along < ResidentStreet.CELLS; along++) {
                    feet.add(new BlockPos(site.heading().x(site.x(), along, 0), site.y(), site.heading().z(site.z(), along, 0)));
                }
                LogUtils.getLogger().info("AF_ARRIVAL_HOST result=verified time={} feet={}", level.getDayTime(), feet);
                stage = Stage.HANDED; // First, so that an error in the observer never leads to a second call.
                ArrivalHandoff.locationVerified(level, player, List.copyOf(feet));
            }
            default -> { }
        }
    }

    /** The first tick with a player. Wherever they are now is the place. */
    private static void arrive(ServerLevel level, ServerPlayer player, int now) {
        owner = player.getUUID();
        home = player.blockPosition().immutable();
        since = now;
        loadedSince = now;
        var spawn = level.getSharedSpawnPos();
        LogUtils.getLogger().info("AF_ARRIVAL_HOST arrival seed={} x={} y={} z={} spawn={},{},{} radius={}", level.getSeed(), home.getX(), home.getY(),
                home.getZ(), spawn.getX(), spawn.getY(), spawn.getZ(), level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS));
        stage = Stage.LOADING;
    }

    /** What must hold on every tick until the handover, or null. */
    private static String conditions(ServerLevel level, ServerPlayer player) {
        var rules = level.getGameRules();
        if (level.getSeed() != SEED) return "another seed";
        if (!player.getUUID().equals(owner) || player.serverLevel() != level || !player.isAlive()) return "the first player is gone";
        if (!player.blockPosition().equals(home)) return "the player moved to " + player.blockPosition().toShortString();
        if (!player.isCreative() || level.getDifficulty() != Difficulty.NORMAL) return "not creative or not normal";
        if (!rules.getBoolean(GameRules.RULE_DOMOBSPAWNING) || !rules.getBoolean(GameRules.RULE_DAYLIGHT)) return "spawning or daylight is off";
        return level.getForcedChunks().isEmpty() ? null : "chunks are force loaded";
    }

    /** Whether every chunk the search may read is there. */
    private static boolean loaded(ServerLevel level) {
        int reach = ResidentStreet.REACH;
        for (int x = home.getX() - reach >> 4; x <= home.getX() + reach >> 4; x++) {
            for (int z = home.getZ() - reach >> 4; z <= home.getZ() + reach >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    private static void end(String kind, String why) {
        LogUtils.getLogger().error("AF_ARRIVAL_HOST result={} {}", kind, why);
        result = "result=" + kind + " " + why;
        stage = Stage.ENDED;
    }

    /** Reads chunks that are already loaded, and nothing else. */
    private record Resident(ServerLevel level) implements ResidentStreet.Land {
        private LevelChunk chunk(int chunkX, int chunkZ) {
            return level.getChunkSource().getChunkNow(chunkX, chunkZ);
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            var chunk = chunk(x >> 4, z >> 4);
            if (chunk == null) return null;
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z); // Of a chunk, this is the block itself.
            var block = chunk.getBlockState(new BlockPos(x, top, z));
            var ground = block.is(Blocks.GRAY_CONCRETE) ? ResidentStreet.Ground.GRAY
                    : block.is(Blocks.LIGHT_GRAY_CONCRETE) ? ResidentStreet.Ground.LIGHT_GRAY
                    : block.is(Blocks.POLISHED_ANDESITE) ? ResidentStreet.Ground.ANDESITE : ResidentStreet.Ground.OTHER;
            return new ResidentStreet.Surface(top + 1, ground);
        }

        /** Sky light here does not depend on the time of day. NaturalSpawner refuses every place within 24 blocks of the world spawn. */
        @Override
        public boolean open(int x, int y, int z) {
            var cell = new BlockPos(x, y, z);
            return level.canSeeSky(cell) && level.getBrightness(LightLayer.BLOCK, cell) == 0
                    && !level.getSharedSpawnPos().closerToCenterThan(new Vec3(x + 0.5, y, z + 0.5), 24.0)
                    && SpawnPlacements.isSpawnPositionOk(EntityType.ZOMBIE, level, cell)
                    && level.noCollision(EntityType.ZOMBIE.getSpawnAABB(x + 0.5, y, z + 0.5));
        }

        /** By reference only. Asking for the pieces could load the chunk where the structure starts. */
        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            var chunk = chunk(chunkX, chunkZ);
            if (chunk == null) return null;
            var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
            return chunk.getAllReferences().entrySet().stream()
                    .filter(row -> String.valueOf(structures.getKey(row.getKey())).startsWith("zct_cities:"))
                    .flatMap(row -> row.getValue().longStream().mapToObj(start -> structures.getKey(row.getKey()) + "@" + start))
                    .collect(Collectors.toSet());
        }
    }
}
