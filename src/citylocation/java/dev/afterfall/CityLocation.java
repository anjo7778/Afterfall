package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.storage.PrimaryLevelData;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-location.init.gradle. One new world with seed 3770, one process. It looks at a start place and a
 * lane in Calvale that Phase 1 proposed, and logs what stands there. city_location_check.py judges.
 *
 * <p>It only reads. A temporary ticket lets the game generate the 81 chunks around the place. The player stays at the world spawn, the
 * world spawn stays where it is, nothing is spawned and no block is changed. The zombie that asks for ways never joins the world.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityLocation {
    private static final String WORLD = "zct-location";
    private static final long SEED = 3770L;
    private static final BlockPos START = new BlockPos(3186, 68, -1860);
    private static final int LANE_FROM = 3153;
    private static final int LANE_TO = 3160;
    private static final int LANE_Z = -1856;
    /** Two places that earlier runs found with this seed. They show that the generator made the same town. */
    private static final BlockPos BARREL = new BlockPos(3186, 68, -1934);
    private static final BlockPos STREET = new BlockPos(3213, 76, -1888);
    private static final int INNER = 28;
    private static final int OUTER = 45;
    /** Heights to look at, from the start place. The two known streets lie eight and nine blocks above it. */
    private static final int DOWN = 8;
    private static final int UP = 20;
    private static final ChunkPos CENTER = new ChunkPos(START);
    private static final int RADIUS = 4;
    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);
    private static final int SETTLE_TICKS = 200;
    private static final long LIMIT = 900_000_000_000L;
    private static final String PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen";
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_location", Comparator.comparingLong(ChunkPos::toLong));

    private enum Stage { TITLE, JOINING, GENERATING, SETTLING, LEAVE, LEAVING, DONE }

    private static volatile Stage stage = Stage.TITLE;
    private static long began;
    // Server thread only.
    private static final Map<ChunkPos, List<BoundingBox>> CITY = new HashMap<>();
    private static int since;
    private static Zombie probe;

    private CityLocation() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (client.getOverlay() != null || stage == Stage.DONE) return;
        if (began == 0) began = System.nanoTime();
        require(System.nanoTime() - began < LIMIT, "timed out at " + stage + " on screen " + screenName(client));
        if (stage == Stage.TITLE && (client.screen instanceof TitleScreen || screenName(client).equals(PROFILE_SCREEN))) {
            require(!Files.exists(save(client).resolve("level.dat")), "world already exists");
            LogUtils.getLogger().info("AF_ZCT_SAVE start scope=zct screen={}", screenName(client));
            stage = Stage.JOINING;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, rules, WorldDataConfiguration.DEFAULT);
            client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), new TitleScreen());
        } else if (stage == Stage.LEAVE) {
            stage = Stage.LEAVING;
            client.level.disconnect();
            client.disconnect(new TitleScreen()); // Returns after the integrated server has saved and stopped.
            LogUtils.getLogger().info("AF_ZCT_SAVE copied pass=1"); // The stopped save itself is judged. Nothing opens it again.
            stage = Stage.DONE;
            LogUtils.getLogger().info("AF_ZCT_SAVE DONE pass=1");
            client.stop();
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var level = server.overworld();
        int now = server.getTickCount();
        switch (stage) {
            case JOINING -> {
                require(level.getSeed() == SEED, "unexpected world");
                recordDataPacks(server);
                if (server.getWorldData() instanceof PrimaryLevelData data) data.withConfirmedWarning(true);
                level.getChunkSource().addRegionTicket(TICKET, CENTER, RADIUS, CENTER);
                stage = Stage.GENERATING;
            }
            case GENERATING -> {
                long ready = ChunkPos.rangeClosed(CENTER, RADIUS).filter(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null).count();
                if (ready < CHUNKS) return;
                LogUtils.getLogger().info("AF_ZCT_SAVE ready pass=1 chunks={}", ready);
                since = now;
                stage = Stage.SETTLING;
            }
            case SETTLING -> {
                if (now - since < SETTLE_TICKS) return; // Light and falling blocks come to rest.
                look(level);
                level.getChunkSource().removeRegionTicket(TICKET, CENTER, RADIUS, CENTER);
                stage = Stage.LEAVE;
            }
            default -> { }
        }
    }

    private static void look(ServerLevel level) {
        probe = new Zombie(level); // Never added to the level.
        var chunk = level.getChunk(BARREL);
        var barrel = chunk.getBlockEntityNbtForSaving(BARREL, level.registryAccess());
        LogUtils.getLogger().info("AF_ZCT_LOCATION control barrel={} street_top={} street_block={}", barrel == null ? "none" : barrel.getString("LootTable"),
                top(level, STREET.getX(), STREET.getZ()), id(level, STREET.below()));
        LogUtils.getLogger().info("AF_ZCT_LOCATION world spawn_radius={} spawn_distance={}", level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS),
                Math.round(Math.sqrt(flat(level.getSharedSpawnPos()))));
        column(level, "start", START.getX(), START.getZ());
        for (int x = LANE_FROM; x <= LANE_TO; x++) column(level, "lane", x, LANE_Z);
        arrival(level);
        ring(level);
    }

    /** One line for the column, then one for each floor in it where a zombie, and so also a player, could stand. */
    private static void column(ServerLevel level, String name, int x, int z) {
        LogUtils.getLogger().info("AF_ZCT_LOCATION column name={} x={} z={} top={} block={} city={}", name, x, z, top(level, x, z),
                id(level, new BlockPos(x, top(level, x, z) - 1, z)), city(level, new BlockPos(x, START.getY(), z)));
        for (int y = START.getY() - DOWN; y <= START.getY() + UP; y++) {
            var pos = new BlockPos(x, y, z);
            if (!stands(level, pos)) continue;
            probe.setPos(x + 0.5, y, z + 0.5);
            probe.setOnGround(true);
            var path = name.equals("start") ? null : probe.getNavigation().createPath(START, 1);
            LogUtils.getLogger().info("AF_ZCT_LOCATION floor name={} x={} y={} z={} block={} sky={} light={} zombies={} distance={} reach={} steps={}", name,
                    x, y, z, id(level, pos.below()), level.canSeeSky(pos), level.getBrightness(LightLayer.BLOCK, pos), zombies(level, pos),
                    String.format(Locale.ROOT, "%.1f", Math.sqrt(pos.distSqr(START))), path != null && path.canReach(),
                    path == null ? 0 : path.getNodeCount());
        }
    }

    /**
     * Where Minecraft would put a new player if only the world spawn were moved here. PlayerRespawnLogic starts at the top of a random
     * column within spawnRadius and ignores the height of the spawn.
     */
    private static void arrival(ServerLevel level) {
        int radius = level.getGameRules().getInt(GameRules.RULE_SPAWN_RADIUS);
        int same = 0;
        int above = 0;
        int below = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int up = top(level, START.getX() + dx, START.getZ() + dz) - START.getY();
                if (Math.abs(up) <= 1) same++;
                else if (up > 0) above++;
                else below++;
            }
        }
        LogUtils.getLogger().info("AF_ZCT_LOCATION arrival radius={} same={} above={} below={}", radius, same, above, below);
    }

    /** All floors under open sky between INNER and OUTER blocks away, and what they consist of. */
    private static void ring(ServerLevel level) {
        int floors = 0;
        int lit = 0;
        int open = 0;
        var blocks = new HashMap<String, Integer>();
        for (int dx = -OUTER; dx <= OUTER; dx++) {
            for (int dz = -OUTER; dz <= OUTER; dz++) {
                int x = START.getX() + dx;
                int z = START.getZ() + dz;
                var pos = new BlockPos(x, top(level, x, z), z);
                double distance = pos.distSqr(START);
                if (distance < INNER * INNER || distance > OUTER * OUTER || !city(level, pos) || !stands(level, pos) || !level.canSeeSky(pos)) continue;
                floors++;
                if (level.getBrightness(LightLayer.BLOCK, pos) > level.dimensionType().monsterSpawnBlockLightLimit()) lit++;
                else if (zombies(level, pos)) open++;
                blocks.merge(id(level, pos.below()), 1, Integer::sum);
            }
        }
        LogUtils.getLogger().info("AF_ZCT_LOCATION ring floors={} lit={} open={} blocks={}", floors, lit, open, blocks.isEmpty() ? "-"
                : blocks.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12)
                        .map(row -> row.getKey() + "*" + row.getValue()).collect(Collectors.joining(",")));
    }

    private static int top(ServerLevel level, int x, int z) {
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
    }

    private static boolean stands(ServerLevel level, BlockPos pos) {
        return SpawnPlacements.isSpawnPositionOk(EntityType.ZOMBIE, level, pos)
                && level.noCollision(EntityType.ZOMBIE.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5));
    }

    /** Whether the land's own list of monsters, with that of its structures, holds zombies. */
    private static boolean zombies(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getGenerator().getMobsAt(level.getBiome(pos), level.structureManager(), MobCategory.MONSTER, pos)
                .unwrap().stream().anyMatch(data -> data.type == EntityType.ZOMBIE);
    }

    /** Whether a saved piece of a ZCT structure covers this place. */
    private static boolean city(ServerLevel level, BlockPos pos) {
        var structures = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        return CITY.computeIfAbsent(new ChunkPos(pos), at -> level.structureManager()
                .startsForStructure(at, structure -> String.valueOf(structures.getKey(structure)).startsWith("zct_cities:")).stream()
                .flatMap(start -> start.getPieces().stream()).map(piece -> piece.getBoundingBox()).toList())
                .stream().anyMatch(box -> box.isInside(pos));
    }

    private static double flat(BlockPos pos) {
        double x = pos.getX() - START.getX();
        double z = pos.getZ() - START.getZ();
        return x * x + z * z;
    }

    private static String id(ServerLevel level, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
    }

    /** See ReopenCheck. A fresh level would otherwise be saved without its list of data packs. */
    private static void recordDataPacks(MinecraftServer server) {
        var packs = server.getPackRepository();
        var enabled = List.copyOf(packs.getSelectedIds());
        require(enabled.stream().noneMatch(id -> id.startsWith("file/")), "unexpected data packs " + enabled);
        var disabled = new ArrayList<>(packs.getAvailableIds());
        disabled.removeAll(enabled);
        var data = server.getWorldData();
        data.setDataConfiguration(new WorldDataConfiguration(new DataPackConfig(enabled, disabled), data.enabledFeatures()));
    }

    private static String screenName(Minecraft client) {
        return client.screen == null ? "none" : client.screen.getClass().getName();
    }

    private static Path save(Minecraft client) {
        return client.gameDirectory.toPath().resolve("saves").resolve(WORLD);
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_ZCT_LOCATION failed " + check);
    }
}
