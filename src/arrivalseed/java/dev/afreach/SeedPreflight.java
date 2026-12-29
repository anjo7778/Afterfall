package dev.afreach;

import com.mojang.logging.LogUtils;
import dev.afterfall.Afterfall;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Block;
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
 * Compiled only by arrival-seed.init.gradle. One new world with one seed: does the game's own first position lie near a ZCT street?
 *
 * <p>The seed fixes the world spawn, but Minecraft draws the first position anew each time, within spawnRadius of it. So every column where
 * a player could arrive is asked, with the unchanged ResidentStreet. It only reads. The player stands still, no chunk is requested, and
 * no spawn, rule, time or mob is touched. Nothing is handed to an observer.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SeedPreflight {
    private static final long SEED = Long.getLong("afterfall.preflightSeed", 0L);
    private static final String WORLD = "zct-seed-" + SEED;
    private static final int AGE = 20;
    private static final int WAIT_TICKS = 2400;
    private static final int COLUMNS_PER_TICK = 4;
    private static final long LIMIT = 540_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";

    private enum Stage { TITLE, ARRIVING, NEAR, LOADING, SEARCHING, ENDED, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static BlockPos home;
    private static BlockPos spawn;
    private static int radius;
    private static int since;
    private static int loadedSince;
    private static Resident land;
    private static ResidentStreet actual;
    private static int next;
    private static int possible;
    private static int fit;

    private SeedPreflight() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (stage == Stage.DONE || client.getOverlay() != null) return;
        if (began == 0) began = System.nanoTime();
        if (System.nanoTime() - began > LIMIT) throw new IllegalStateException("AF_SEED timed out at " + stage);
        if (stage == Stage.ENDED) {
            if (client.level == null) return; // The client is still joining.
            stage = Stage.DONE;
            client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            LogUtils.getLogger().info("AF_SEED done seed={}", SEED);
            client.stop();
            return;
        }
        String screen = client.screen == null ? "none" : client.screen.getClass().getName();
        if (stage != Stage.TITLE || !(client.screen instanceof TitleScreen) && !screen.equals(PROFILE_SCREEN)) return;
        for (var mod : List.of("zct_cities", "tacz", "lrtactical")) {
            if (!ModList.get().isLoaded(mod)) throw new IllegalStateException("AF_SEED " + mod + " is not loaded");
        }
        // 3770 has been searched. Its result stands.
        if (SEED == 0 || SEED == 3770L) throw new IllegalStateException("AF_SEED refused seed " + SEED);
        if (Files.exists(client.gameDirectory.toPath().resolve("saves").resolve(WORLD).resolve("level.dat"))) {
            throw new IllegalStateException("AF_SEED the world already exists");
        }
        LogUtils.getLogger().info("AF_SEED start seed={} neoforge={}", SEED,
                ModList.get().getModContainerById("neoforge").orElseThrow().getModInfo().getVersion());
        stage = Stage.ARRIVING;
        // The same settings as in ArrivalHost.
        var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT);
        client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.ENDED || stage == Stage.DONE) return;
        var server = event.getServer();
        if (server.isDedicatedServer()) return;
        var players = server.getPlayerList().getPlayers();
        if (stage == Stage.ARRIVING && players.isEmpty()) return;
        var level = server.overworld();
        int now = server.getTickCount();
        if (stage == Stage.ARRIVING) arrive(level, players.getFirst(), now);
        if (players.size() != 1 || !players.getFirst().blockPosition().equals(home) || !level.getForcedChunks().isEmpty()) {
            end("incomplete why=player_moved_or_chunks_forced");
            return;
        }
        switch (stage) {
            case NEAR -> { // Only the chunks where a player could arrive.
                if (!resident(level, radius)) {
                    if (now - since > WAIT_TICKS) end("incomplete why=not_loaded");
                } else if (players.getFirst().tickCount >= AGE) {
                    if (inCity()) {
                        loadedSince = now;
                        stage = Stage.LOADING;
                    } else {
                        end("no_city");
                    }
                }
            }
            case LOADING -> {
                if (!resident(level, radius + ResidentStreet.REACH)) loadedSince = now;
                if (now - loadedSince >= AGE) {
                    actual = search(home.getX(), home.getZ());
                    if (actual != null) stage = Stage.SEARCHING;
                } else if (now - since > WAIT_TICKS) {
                    end("incomplete why=not_loaded");
                }
            }
            case SEARCHING -> {
                int width = 2 * radius + 1;
                for (int end = Math.min(next + COLUMNS_PER_TICK, width * width); next < end; next++) {
                    int x = spawn.getX() - radius + next % width;
                    int z = spawn.getZ() - radius + next / width;
                    if (!land.arrivable(x, z)) continue;
                    possible++;
                    var street = search(x, z);
                    if (street == null) return;
                    if (street.site() != null) fit++;
                }
                if (next == width * width) {
                    end("measured possible=" + possible + " fit=" + fit + " actual=" + (actual.site() != null) + " without_city=" + actual.withoutCity()
                            + " site=" + actual.site());
                }
            }
            default -> { }
        }
    }

    private static void arrive(ServerLevel level, ServerPlayer player, int now) {
        home = player.blockPosition().immutable();
        spawn = level.getSharedSpawnPos().immutable();
        radius = level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS);
        since = now;
        land = new Resident(level);
        LogUtils.getLogger().info("AF_SEED arrival seed={} x={} y={} z={} spawn={},{},{} radius={}", level.getSeed(), home.getX(), home.getY(), home.getZ(),
                spawn.getX(), spawn.getY(), spawn.getZ(), radius);
        stage = Stage.NEAR;
    }

    /** One whole search from this column, or null if land was missing. */
    private static ResidentStreet search(int x, int z) {
        var street = new ResidentStreet(land, x, z);
        ResidentStreet.State state;
        do state = street.step(); while (state == ResidentStreet.State.SEARCHING);
        if (state != ResidentStreet.State.LOST) return street;
        end("incomplete why=chunk_unloaded");
        return null;
    }

    private static boolean resident(ServerLevel level, int reach) {
        return chunks(reach).allMatch(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null);
    }

    private static boolean inCity() {
        return chunks(radius).anyMatch(pos -> !land.city(pos.x, pos.z).isEmpty());
    }

    private static Stream<ChunkPos> chunks(int reach) {
        return ChunkPos.rangeClosed(new ChunkPos(spawn.offset(-reach, 0, -reach)), new ChunkPos(spawn.offset(reach, 0, reach)));
    }

    private static void end(String result) {
        LogUtils.getLogger().info("AF_SEED result={}", result);
        stage = Stage.ENDED;
    }

    /** As in ArrivalHost, but it remembers the surfaces, because hundreds of searches read the same land. */
    private static final class Resident implements ResidentStreet.Land {
        private final ServerLevel level;
        private final Map<Long, ResidentStreet.Surface> surfaces = new HashMap<>();

        Resident(ServerLevel level) {
            this.level = level;
        }

        private LevelChunk chunk(int chunkX, int chunkZ) {
            return level.getChunkSource().getChunkNow(chunkX, chunkZ);
        }

        /** Whether Minecraft could put a new player on this column: its top must be a full block and no water. */
        boolean arrivable(int x, int z) {
            var chunk = chunk(x >> 4, z >> 4);
            if (chunk == null) return false; // The search from the first position has just read this land.
            var pos = new BlockPos(x, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
            var block = chunk.getBlockState(pos);
            return block.getFluidState().isEmpty() && Block.isFaceFull(block.getCollisionShape(level, pos), Direction.UP);
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            long key = ChunkPos.asLong(x, z);
            var known = surfaces.get(key);
            if (known != null) return known;
            var chunk = chunk(x >> 4, z >> 4);
            if (chunk == null) return null;
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z); // Of a chunk, this is the block itself.
            var block = chunk.getBlockState(new BlockPos(x, top, z));
            var ground = block.is(Blocks.GRAY_CONCRETE) ? ResidentStreet.Ground.GRAY
                    : block.is(Blocks.LIGHT_GRAY_CONCRETE) ? ResidentStreet.Ground.LIGHT_GRAY
                    : block.is(Blocks.POLISHED_ANDESITE) ? ResidentStreet.Ground.ANDESITE : ResidentStreet.Ground.OTHER;
            var found = new ResidentStreet.Surface(top + 1, ground);
            surfaces.put(key, found);
            return found;
        }

        @Override
        public boolean open(int x, int y, int z) {
            var cell = new BlockPos(x, y, z);
            return level.canSeeSky(cell) && level.getBrightness(LightLayer.BLOCK, cell) == 0
                    && !level.getSharedSpawnPos().closerToCenterThan(new Vec3(x + 0.5, y, z + 0.5), 24.0)
                    && SpawnPlacements.isSpawnPositionOk(EntityType.ZOMBIE, level, cell)
                    && level.noCollision(EntityType.ZOMBIE.getSpawnAABB(x + 0.5, y, z + 0.5));
        }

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
