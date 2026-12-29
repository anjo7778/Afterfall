package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** No trial placement overrides, walk-score changes, summons, entity teleportation or skin selection. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class DayCity {
    private enum Stage { TITLE, OFF, LIVE, LEAVE, CLOSED, OPEN, SUN, CONTROL, EXIT, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static final String WORLD = "DayCity";
    private static final BlockPos STREET = new BlockPos(3188, 68, -1901);
    private static final BlockPos SHOP = new BlockPos(3186, 68, -1934);
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final HashSet<UUID> fresh = new HashSet<>();
    private static ServerLevel first;
    private static UUID owner, identity;
    private static BlockPos site;
    private static Zombie watched, restored;
    private static final java.util.ArrayList<Zombie> added = new java.util.ArrayList<>();
    private static final boolean REACH = Boolean.getBoolean("afterfall.cityReach");
    private static final boolean SITES = Boolean.getBoolean("afterfall.daySites");
    static final boolean WORLD_ONLY = Boolean.getBoolean("afterfall.worldSkins");
    private static int ticks, bright, disk, capped, lastAge, totalBright;
    private static long lastJoin = -1, lastTime;

    static void check(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_DAY ERROR " + stage + " " + why);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        var screen = mc.screen;
        if (stage == Stage.TITLE && (screen instanceof TitleScreen || screen != null
                && screen.getClass().getName().equals("com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen"))) {
            check(mc.level == null && mc.getSingleplayerServer() == null && ModList.get().isLoaded("zct_cities")
                    && ModList.get().isLoaded("tacz") && ModList.get().isLoaded("lrtactical"), "profile");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            stage = Stage.OFF;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(3770L, true, false),
                    a -> a.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                            .createWorldDimensions(), screen);
        } else if ((stage == Stage.LEAVE || stage == Stage.EXIT) && mc.level != null) {
            boolean finish = stage == Stage.EXIT;
            stage = finish ? Stage.DONE : Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (finish) {
                if (REACH) LogUtils.getLogger().info("AF_REACH END");
                else if (SITES) LogUtils.getLogger().info("AF_SITE PASS");
                else if (WORLD_ONLY) LogUtils.getLogger().info("AF_MODEL PASS disk={} previews=0", disk);
                else LogUtils.getLogger().info("AF_DAY PASS disk={} spawns={} protected={}", disk, fresh.size(), totalBright);
                mc.stop();
            } else mc.setScreen(new TitleScreen());
        } else if (stage == Stage.CLOSED && screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            var dir = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD);
            var c = new ChunkPos(site);
            check(Files.isRegularFile(dir.resolve("level.dat"))
                    && Files.isRegularFile(dir.resolve("playerdata/" + owner + ".dat"))
                    && Files.isRegularFile(dir.resolve("entities/r." + (c.x >> 5) + "." + (c.z >> 5) + ".mca")),
                    "missing save");
            stage = Stage.OPEN;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> check(false, "open cancelled"));
        }
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        var world = event.getServer().overworld();
        check(world.getSeed() == 3770L && !event.getServer().isDedicatedServer() && world.players().isEmpty(), "world");
        if (stage == Stage.OFF) {
            first = world;
            check(!DaylightCycle.enabled(world), "expected disabled baseline");
            world.setDayTime(6000);
            world.setDefaultSpawnPos(STREET, 0);
        } else {
            check(stage == Stage.OPEN && first != world && first.getServer() != event.getServer(), "same server");
            AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel world) || !(event.getEntity() instanceof Zombie z)
                || z.getType() != EntityType.ZOMBIE) return;
        if (z.getUUID().equals(identity)) {
            check(stage == Stage.OPEN && world != first && event.loadedFromDisk() && z != watched && ++disk == 1,
                    "replacement or duplicate");
            restored = z;
        }
        if (event.loadedFromDisk() || !WALKER.walk(s -> s.anyMatch(f -> f.getDeclaringClass() == DaylightCycle.class
                && f.getMethodName().equals("offer")))) return;
        var now = world.getGameTime();
        var p = world.players().getFirst();
        var at = z.blockPosition();
        check(DaylightCycle.enabled(world) && world.isDay() && stage != Stage.OFF && stage != Stage.CONTROL
                && z.getSpawnType() == MobSpawnType.NATURAL && fresh.add(z.getUUID())
                && now % 100 == 0 && now != lastJoin && world.canSeeSky(at)
                && world.getBrightness(LightLayer.BLOCK, at) == 0 && Math.abs(p.getY() - z.getY()) <= 12
                && !at.closerToCenterThan(p.position(), 24)
                && new DaylightAdmission(world, p.getBoundingBox()).available(), "origin, timing or admission cap");
        lastJoin = now;
        added.add(z);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.LEAVE || stage == Stage.CLOSED
                || stage == Stage.EXIT || stage == Stage.DONE) return;
        var world = event.getServer().overworld();
        if (world.players().isEmpty()) return;
        var p = world.players().getFirst();
        if (p.tickCount < 2) return;
        if (owner == null) owner = p.getUUID();
        check(p.getUUID().equals(owner) && STREET.closerThan(p.blockPosition(), 10) && world.isDay()
                && world.getDayTime() == 6000 && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && !event.getServer().isPublished() && ++ticks < 2400, "session or deadline");
        if (stage == Stage.OFF) {
            if (ticks < (WORLD_ONLY || SITES || REACH ? 30 : 220)) return;
            if ((SITES || REACH) && !world.hasChunksAt(STREET.offset(-68, 0, -68), STREET.offset(68, 0, 68))) return;
            check(fresh.isEmpty() && !AfterfallConfig.ALPHA1_OUTBREAK.get()
                    && world.getBlockEntity(SHOP) instanceof RandomizableContainerBlockEntity box
                    && box.getLootTable() != null && box.getLootTable().location().toString()
                            .equals("zct:tier/common/shop"), "unexpected city or off-state admission");
            LogUtils.getLogger().info("AF_DAY OFF city=Calvale ticks={} scheduled=0", ticks);
            if (REACH) {
                CityReach.observe(world);
                stage = Stage.EXIT;
                return;
            }
            if (SITES) DaySites.baseline(world, p.blockPosition());
            AfterfallConfig.ALPHA1_OUTBREAK.set(true);
            stage = Stage.LIVE;
            return;
        }
        for (var z : added) {
            check(world.getEntity(z.getUUID()) == z && world.getEntity(z.getId()) == z && z.isAlive(), "missed add");
            var local = world.getEntitiesOfClass(Zombie.class, p.getBoundingBox().inflate(64, 32, 64), Zombie::isAlive);
            long open = local.stream().filter(m -> world.canSeeSky(m.blockPosition())).count();
            check(local.size() <= 24 && open <= 6, "too many zombies");
            LogUtils.getLogger().info("AF_ADD tick={} uuid={} pos={} nearby={} exposed={}", world.getGameTime(),
                    z.getUUID(), z.blockPosition(), local.size(), open);
            if (SITES) {
                DaySites.arrival(world, p.blockPosition(), z, local.size(), open);
                continue;
            }
            if (WORLD_ONLY) continue;
            if (stage != Stage.LIVE || watched != null || z.isBaby() || z.isPassenger()
                    || !z.getItemBySlot(EquipmentSlot.HEAD).isEmpty() || z.getHealth() != z.getMaxHealth()) continue;
            // Retain one real arrival only after admission, solely for the exposure and disk comparison.
            watched = z;
            identity = z.getUUID();
            site = z.blockPosition();
            z.setPersistenceRequired();
            z.setCanPickUpLoot(false);
            z.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
            DayFrame.request("FIRST", identity);
        }
        added.clear();
        if (SITES) {
            if (fresh.size() >= 6 || ticks >= 1230) {
                DaySites.finish(fresh.size());
                stage = Stage.EXIT;
            }
            return;
        }
        if (WORLD_ONLY) {
            if (stage == Stage.LIVE) {
                watched = DayWorld.choose(world, fresh);
                if (watched == null) return;
                identity = watched.getUUID();
                site = watched.blockPosition();
                watched.setPersistenceRequired();
                watched.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
                ticks = 0;
                stage = Stage.LEAVE;
            } else if (stage == Stage.OPEN && restored != null && p.tickCount > 20
                    && world.getEntity(identity) == restored && DayWorld.rejoined(restored)) {
                check(disk == 1 && restored.isAlive() && !restored.isOnFire(), "disk or exposure");
                stage = Stage.EXIT;
            }
            return;
        }
        if (stage == Stage.OPEN) {
            if (p.tickCount < 30 || restored == null || world.getEntity(identity) != restored) return;
            check(restored.blockPosition().equals(site) && disk == 1, "disk mismatch");
            LogUtils.getLogger().info("AF_DAY DISK uuid={} newObject=true", identity);
            stage = Stage.SUN;
            bright = 0;
            DayFrame.request("REJOIN", identity);
        }
        var z = world == first ? watched : restored;
        if (z == null) return;
        check(world.getEntity(identity) == z && z.isAlive() && !z.isBaby() && !z.isNoAi()
                && z.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && world.canSeeSky(z.blockPosition())
                && world.getMaxLocalRawBrightness(z.blockPosition()) == 15 && !z.isInWaterRainOrBubble()
                && !z.isInLava() && !z.fireImmune() && !z.isInvulnerable(), "changed exposure");
        if (stage == Stage.CONTROL) {
            check(ticks <= 500, "no off-state fire");
            if (z.isOnFire()) {
                LogUtils.getLogger().info("AF_DAY FIRE delay={} uuid={}", ticks, identity);
                stage = Stage.EXIT;
            }
            return;
        }
        check(!z.isOnFire() && z.getHealth() == z.getMaxHealth(), "sun damage");
        if (stage == Stage.LIVE && world.getGameTime() % 100 == 0
                && !new DaylightAdmission(world, p.getBoundingBox()).available() && lastJoin != world.getGameTime()) capped++;
        if (!z.onGround() && bright == 0) return;
        if (bright > 0) check(z.tickCount == lastAge + 1 && world.getGameTime() == lastTime + 1, "skipped tick");
        lastAge = z.tickCount;
        lastTime = world.getGameTime();
        bright++;
        totalBright++;
        if (bright < 210) return;
        if (stage == Stage.LIVE && DayFrame.complete("FIRST") && fresh.size() >= 2 && capped > 0) {
            LogUtils.getLogger().info("AF_DAY SAFE uuid={} ticks={} heldCycles={} fresh={}", identity, bright, capped, fresh.size());
            ticks = 0;
            stage = Stage.LEAVE;
        } else if (stage == Stage.SUN && DayFrame.complete("REJOIN")) {
            LogUtils.getLogger().info("AF_DAY SAFE_AGAIN uuid={} ticks={}", identity, bright);
            AfterfallConfig.ALPHA1_OUTBREAK.set(false);
            ticks = 0;
            stage = Stage.CONTROL;
        }
    }
}
