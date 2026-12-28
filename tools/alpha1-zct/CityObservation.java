package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Fresh hosted single-player observation. No movement, commands, player controls or block changes. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityObservation {
    private static final BlockPos SHOP = new BlockPos(3186, 68, -1934);
    private static final boolean NOON = Boolean.getBoolean("afterfall.cityNoon");
    private static final boolean DAWN = Boolean.getBoolean("afterfall.cityDawn");
    private static final boolean PLACEMENT = Boolean.getBoolean("afterfall.cityPlacement");
    private static final boolean PERSONNEL = Boolean.getBoolean("afterfall.cityPersonnel");
    private static final int BASELINE = 300;
    private static final int END = 900;
    private static final long INIT = System.nanoTime();
    private static String stage = "";
    private static boolean created;
    private static volatile boolean done;
    private static int elapsed;
    private static long firstTick;
    private static final Set<UUID> ambient = new HashSet<>();
    private static final Set<UUID> open = new HashSet<>();
    private static final Set<UUID> trial = new HashSet<>();
    private static final Set<UUID> confirmed = new HashSet<>();
    private static final Set<UUID> burning = new HashSet<>();
    private static final Set<UUID> dead = new HashSet<>();
    private static final Set<UUID> fireDeaths = new HashSet<>();
    private static final Set<UUID> seenByClient = new HashSet<>();
    private record Entry(Zombie mob, BlockPos pos) {}
    private static final ArrayList<Entry> arrivals = new ArrayList<>();

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var screen = client.screen;
        var name = screen == null ? "-" : screen.getClass().getName();
        var overlay = client.getOverlay() == null ? "-" : client.getOverlay().getClass().getSimpleName();
        if (!stage.equals(name + "/" + overlay)) {
            stage = name + "/" + overlay;
            LogUtils.getLogger().info("AF_CITY STAGE {} ready={}", stage, client.level != null);
        }
        if (client.level == null && !done && System.nanoTime() - INIT > (created ? 300L : 75L) * 1_000_000_000L) {
            LogUtils.getLogger().error("AF_CITY incomplete startup at {}", stage);
            client.stop();
            return;
        }
        // ZCT replaces the initial title with a graphics chooser. Keep the fixture's own display settings.
        if (!created && client.getOverlay() == null && (screen instanceof TitleScreen
                || name.equals("com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen"))) {
            created = true;
            require(ModList.get().isLoaded("zct_cities"), "ZCT missing");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            var settings = new LevelSettings("City", (DAWN || NOON) ? GameType.CREATIVE : GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            LogUtils.getLogger().info("AF_CITY CREATE seed=3770 preset=normal structures=true");
            client.createWorldOpenFlows().createFreshLevel("City", settings, new WorldOptions(3770L, true, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), screen);
        }
        if (PLACEMENT) {
            PlacementCheck.client(client, SHOP);
            return;
        }
        if (!DAWN && !NOON && !PERSONNEL && client.level != null) {
            for (var entity : client.level.entitiesForRendering()) {
                if (entity instanceof Zombie) seenByClient.add(entity.getUUID());
            }
        }
        if (done && client.level != null) {
            if (!DAWN && !NOON && !PERSONNEL) {
                LogUtils.getLogger().info("AF_CITY CLIENT naturalTracked={} trialTracked={}",
                        ambient.stream().filter(seenByClient::contains).count(),
                        trial.stream().filter(seenByClient::contains).count());
                require(trial.stream().anyMatch(seenByClient::contains), "no trial zombie reached client");
            }
            client.level.disconnect();
            client.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_CITY DONE");
            client.stop();
        }
    }

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        var level = event.getServer().overworld();
        require(created && !event.getServer().isDedicatedServer() && level.players().isEmpty()
                && level.getSeed() == 3770L, "unexpected server");
        require(ModList.get().isLoaded("tacz") && BuiltInRegistries.ITEM.containsKey(
                ResourceLocation.fromNamespaceAndPath("tacz", "attachment")), "missing TaCZ attachment");
        var tables = event.getServer().reloadableRegistries().getKeys(Registries.LOOT_TABLE);
        for (var tier : new String[] {"rare", "epic", "legendary"}) {
            var key = ResourceLocation.fromNamespaceAndPath("zct", "mods/zct_lights/" + tier);
            require(tables.contains(key), "missing loot table " + key);
        }
        require(ModList.get().isLoaded("lrtactical") && BuiltInRegistries.ITEM.containsKey(
                ResourceLocation.fromNamespaceAndPath("lrtactical", "flash_shield")), "missing flash shield");
        require(tables.contains(ResourceLocation.fromNamespaceAndPath("zct", "mods/tacz/epic_police")),
                "missing ZCT police loot");
        LogUtils.getLogger().info("AF_CITY TABLES tacz=present zctLights=3 police=present");
        if (PLACEMENT && PlacementCheck.returning()) return;
        if (NOON) level.setDayTime(CityStreet.ACTIVE ? 1700 : 4200);
        else if (DAWN) level.setDayTime(20500);
        else if (!PLACEMENT && !PERSONNEL) SunControl.verify(level);
        // Choose the initial world spawn before first login, never teleport an entity.
        if (CityStreet.ACTIVE) {
            level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, level.getServer());
            level.setDefaultSpawnPos(CityStreet.STREET, 0);
        } else level.setDefaultSpawnPos(PLACEMENT ? PlacementCheck.VIEW : SHOP.east().below(), 0);
        LogUtils.getLogger().info("AF_CITY START spawn={}", level.getSharedSpawnPos());
    }

    @SubscribeEvent
    public static void load(ChunkEvent.Load event) {
        if (PLACEMENT) PlacementCheck.loaded(event, SHOP);
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (!NOON && !DAWN && !PLACEMENT && !PERSONNEL && !event.loadedFromDisk() && event.getLevel() instanceof ServerLevel
                && event.getEntity() instanceof Zombie mob && mob.getSpawnType() == MobSpawnType.NATURAL) {
            arrivals.add(new Entry(mob, mob.blockPosition()));
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (PLACEMENT) {
            PlacementCheck.observe(event.getServer(), SHOP);
            return;
        }
        if (done) return;
        if (NOON || DAWN) {
            done = NOON ? CityNoon.observe(event.getServer(), SHOP) : CityDawn.observe(event.getServer(), SHOP);
            return;
        }
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) {
            arrivals.clear();
            return;
        }
        var player = level.players().getFirst();
        if (player.tickCount < 2) return;
        require(!event.getServer().isDedicatedServer() && !event.getServer().isPublished()
                && level.players().size() == 1 && player.isAlive() && !player.isSpectator()
                && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "invalid observer");
        require(level.isDay() && level.getDifficulty() == Difficulty.NORMAL
                && level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && AfterfallConfig.ALPHA1_OUTBREAK.get(), "daylight spawning disabled");
        if (elapsed == 0) {
            firstTick = level.getGameTime();
            LogUtils.getLogger().info("AF_CITY LOGIN at={} tick={}", player.blockPosition(), firstTick);
            require(SHOP.closerToCenterThan(player.position(), 24) && level.hasChunkAt(SHOP), "outside Calvale shop");
            var block = level.getBlockEntity(SHOP);
            var table = block instanceof RandomizableContainerBlockEntity box && box.getLootTable() != null
                    ? box.getLootTable().location().toString() : "-";
            LogUtils.getLogger().info("AF_CITY LANDMARK block={} table={}", level.getBlockState(SHOP), table);
            require(table.equals("zct:tier/common/shop"), "missing ZCT shop table");
            LogUtils.getLogger().info("AF_CITY SITE Calvale shop=zct:tier/common/shop daylight=true normal=true");
        }
        require(level.getGameTime() == firstTick + elapsed, "non-contiguous world ticks");
        elapsed++;
        if (PERSONNEL) {
            done = CityPersonnel.observe(level, SHOP, elapsed);
            return;
        }
        sample(level, player);
        if (elapsed == BASELINE) report(level, player, "AMBIENT");
        if (elapsed > BASELINE && elapsed <= END - 100 && elapsed % 100 == 0) {
            var admitted = DaylightSample.tryCycle(level, player);
            if (admitted != null) trial.add(admitted.getUUID());
        }
        if (elapsed == END) {
            report(level, player, "TRIAL");
            require(!trial.isEmpty() && confirmed.equals(trial), "missing or unconfirmed trial admission");
            var area = player.getBoundingBox().inflate(64, 32, 64);
            int inside = 0;
            int beyond = 0;
            for (var id : trial) {
                if (level.getEntity(id) instanceof Zombie mob && mob.isAlive()) {
                    require(!dead.contains(id), "death observation contradicted by live zombie");
                    if (area.intersects(mob.getBoundingBox())) inside++;
                    else beyond++;
                }
            }
            LogUtils.getLogger().info("AF_CITY OUTCOME inside={} beyond={} deaths={} onFireDeaths={} unresolved={}",
                    inside, beyond, dead.size(), fireDeaths.size(), trial.size() - inside - beyond - dead.size());
            done = true;
        }
    }

    private static void sample(ServerLevel level, ServerPlayer player) {
        var area = player.getBoundingBox().inflate(64, 32, 64);
        for (var entry : arrivals) {
            var mob = entry.mob();
            if (mob.level() != level || level.getEntity(mob.getUUID()) != mob || !area.contains(entry.pos().getCenter())) continue;
            var id = mob.getUUID();
            if (trial.contains(id)) {
                confirmed.add(id);
            } else {
                ambient.add(id);
                if (level.canSeeSky(entry.pos())) open.add(id);
            }
        }
        arrivals.clear();
        for (var id : trial) {
            if (!(level.getEntity(id) instanceof Zombie mob)) continue;
            if (mob.isOnFire()) burning.add(id);
            if (mob.isDeadOrDying() && dead.add(id)) {
                var source = mob.getLastDamageSource();
                if (source != null && source.is(DamageTypes.ON_FIRE)) fireDeaths.add(id);
                LogUtils.getLogger().info("AF_CITY DEATH tick={} id={} lastDamage={}", elapsed, mob.getId(),
                        source == null ? "unknown" : source.getMsgId());
            }
        }
    }

    private static void report(ServerLevel level, ServerPlayer player, String stage) {
        var nearby = level.getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(64, 32, 64), Zombie::isAlive);
        var outside = nearby.stream().filter(z -> level.canSeeSky(z.blockPosition())).count();
        LogUtils.getLogger().info("AF_CITY {} ticks={} naturalJoins={} naturalOpen={} nearby={} outside={} trial={} confirmed={} lit={}",
                stage, elapsed, ambient.size(), open.size(), nearby.size(), outside, trial.size(), confirmed.size(), burning.size());
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_CITY " + message);
    }
}
