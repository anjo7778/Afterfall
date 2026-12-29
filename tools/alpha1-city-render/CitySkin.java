package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.util.IdentityHashMap;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.NaturalSpawner;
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
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** A daylight street birth, a real disk rejoin and a separate unassisted night birth in the same ZCT city. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CitySkin {
    private enum Stage { TITLE, WATCH, DAY, FIRST, LEAVE, CLOSED, OPEN, SECOND, NIGHT, LAST, EXIT, DONE }
    static final boolean WORLD_ONLY = Boolean.getBoolean("afterfall.worldOnly");
    private static volatile Stage stage = Stage.TITLE;
    private static final BlockPos SHOP = new BlockPos(3186, 68, -1934);
    private static final String WORLD = "CalvaleSkin";
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private record Birth(BlockPos at, long tick) {}
    private static final IdentityHashMap<Zombie, Birth> night = new IdentityHashMap<>();
    private static ServerLevel first;
    private static Zombie subject, restored, arrival;
    private static UUID owner;
    private static BlockPos start, site;
    private static int ticks, disk, nights;
    private static final long TIME = System.nanoTime();

    static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_SKIN ERROR " + stage + " " + message);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        check(System.nanoTime() - TIME < 1_120_000_000_000L, "client deadline");
        if (mc.getOverlay() != null) return;
        var screen = mc.screen;
        if (stage == Stage.TITLE && (screen instanceof TitleScreen || screen != null
                && screen.getClass().getName().equals("com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen"))) {
            check(mc.level == null && mc.getSingleplayerServer() == null && ModList.get().isLoaded("zct_cities")
                    && ModList.get().isLoaded("tacz") && ModList.get().isLoaded("lrtactical"), "profile");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            stage = WORLD_ONLY ? Stage.WATCH : Stage.DAY;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(3770L, true, false),
                    a -> a.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                            .createWorldDimensions(), screen);
        } else if ((stage == Stage.LEAVE || stage == Stage.EXIT) && mc.level != null) {
            boolean finish = stage == Stage.EXIT;
            stage = finish ? Stage.DONE : Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (finish) {
                if (WORLD_ONLY) LogUtils.getLogger().info("AF_WORLD PASS city=Calvale previews=0 disk=1");
                else LogUtils.getLogger().info("AF_SKIN PASS city=Calvale previews=3 disk=1 different=true");
                mc.stop();
            } else mc.setScreen(new TitleScreen());
        } else if (stage == Stage.CLOSED && screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            var dir = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD);
            var c = new ChunkPos(site);
            check(Files.isRegularFile(dir.resolve("level.dat"))
                    && Files.isRegularFile(dir.resolve("playerdata/" + owner + ".dat"))
                    && Files.isRegularFile(dir.resolve("entities/r." + (c.x >> 5) + "." + (c.z >> 5) + ".mca")),
                    "missing save");
            ticks = 0;
            stage = Stage.OPEN;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> check(false, "open cancelled"));
        }
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        var level = event.getServer().overworld();
        check(level.getSeed() == 3770L && !event.getServer().isDedicatedServer() && level.players().isEmpty(), "world");
        if (stage == Stage.DAY || stage == Stage.WATCH) {
            first = level;
            level.setDayTime(WORLD_ONLY ? 14500 : 1700);
            level.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, event.getServer());
            level.setDefaultSpawnPos(CityStreet.STREET, 0);
        } else {
            check(stage == Stage.OPEN && first != level && first.getServer() != event.getServer(), "same server");
            // Test stock night spawning in a second lighting window. The daylight allowance is inactive.
            level.setDayTime(14500);
        }
    }

    private static boolean engine() {
        return WALKER.walk(frames -> frames.anyMatch(f -> f.getDeclaringClass() == NaturalSpawner.class
                && f.getMethodName().equals("spawnForChunk")));
    }

    private static boolean collecting() {
        if (WORLD_ONLY) return stage == Stage.WATCH;
        return stage == Stage.OPEN || stage == Stage.SECOND || stage == Stage.NIGHT;
    }

    @SubscribeEvent
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        if (!collecting() || event.getSpawnType() != MobSpawnType.NATURAL
                || !(event.getEntity() instanceof Zombie z) || z.getType() != EntityType.ZOMBIE
                || !(z.level() instanceof ServerLevel level) || level.isDay() || !engine()) return;
        night.put(z, new Birth(z.blockPosition(), level.getGameTime()));
    }

    @SubscribeEvent
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof Zombie z)
                || z.getType() != EntityType.ZOMBIE) return;
        if (stage == Stage.WATCH) {
            var b = night.remove(z);
            if (b != null && !event.loadedFromDisk() && level == first && !level.isDay()
                    && b.tick() == level.getGameTime() && b.at().equals(z.blockPosition())
                    && z.getSpawnType() == MobSpawnType.NATURAL && engine() && level.canSeeSky(b.at())
                    && !z.isBaby() && !z.isPassenger() && level.getFluidState(b.at()).isEmpty()
                    && b.at().closerThan(CityStreet.STREET, 68)
                    && Math.abs(b.at().getY() - CityStreet.STREET.getY()) <= 12) {
                NightView.born(z);
            }
            return;
        }
        if (subject == null || level == first) return;
        if (subject.getUUID().equals(z.getUUID())) {
            check(stage == Stage.OPEN && event.loadedFromDisk() && z != subject && ++disk == 1, "replacement or duplicate");
            restored = z;
        } else if (collecting() && !event.loadedFromDisk() && arrival == null) {
            var b = night.remove(z);
            if (b == null || b.tick() != level.getGameTime() || !z.blockPosition().equals(b.at())
                    || z.getSpawnType() != MobSpawnType.NATURAL || !engine()) return;
            nights++;
            if (!level.canSeeSky(b.at()) || level.isDay() || !b.at().closerThan(start, 62)
                    || b.at().closerThan(start, 24) || Math.abs(b.at().getY() - start.getY()) > 12
                    || !level.getFluidState(b.at()).isEmpty() || z.isPassenger() || z.isBaby()) return;
            arrival = z;
        }
    }

    private static boolean live(ServerLevel level, Zombie z) {
        return z != null && z.isAlive() && level.getEntity(z.getId()) == z && level.getEntity(z.getUUID()) == z;
    }

    private static void photo(Stage next, Zombie z) {
        ticks = 0;
        stage = next;
        SkinFrame.request(next.name(), z.getUUID());
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.CLOSED || stage == Stage.DONE || stage == Stage.EXIT
                || stage == Stage.LEAVE) return;
        var server = event.getServer();
        var level = server.overworld();
        night.clear();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        if (player.tickCount < 2) return;
        check(!server.isPublished() && level.players().size() == 1 && player.isCreative() && player.isAlive()
                && level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && AfterfallConfig.ALPHA1_OUTBREAK.get(), "session");
        if (owner == null) {
            owner = player.getUUID();
            start = player.blockPosition();
        }
        check(player.getUUID().equals(owner) && start.getX() == player.getBlockX()
                && start.getZ() == player.getBlockZ(), "observer changed");
        if (WORLD_ONLY) {
            check(!level.isDay() && !CityStreet.ACTIVE && !Boolean.getBoolean("afterfall.cityNoon")
                    && start.closerThan(CityStreet.STREET, 14), "unexpected world rules");
            if (++ticks % 600 == 0) NightView.progress(ticks);
            check(ticks < (stage == Stage.WATCH ? 7050 : 1400), "waiting for a new world render");
            if (player.tickCount < 30) return;
            if (stage == Stage.WATCH) {
                subject = NightView.select(level);
                if (subject == null) return;
                check(live(level, subject) && level.canSeeSky(subject.blockPosition()), "night subject");
                site = subject.blockPosition();
                subject.setPersistenceRequired();
                subject.setCanPickUpLoot(false);
                subject.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
                stage = Stage.LEAVE;
            } else if (stage == Stage.OPEN && live(level, restored) && NightView.returned(restored)) {
                check(disk == 1 && level.getBlockEntity(SHOP) instanceof RandomizableContainerBlockEntity box
                        && box.getLootTable() != null && box.getLootTable().location().toString()
                        .equals("zct:tier/common/shop"), "expected the original city and subject");
                stage = Stage.EXIT;
            }
            return;
        }
        if (stage == Stage.DAY) {
            if (!CityNoon.observe(server, SHOP)) return;
            var cohort = level.getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(64, 32, 64),
                    CityStreet::protect);
            check(cohort.size() == 1 && live(level, cohort.getFirst()), "no unique daylight subject");
            subject = cohort.getFirst();
            site = subject.blockPosition();
            LogUtils.getLogger().info("AF_SKIN DAY uuid={} at={} engine=true experimental=true", subject.getUUID(), site);
            photo(Stage.FIRST, subject);
            return;
        }
        check(++ticks <= (stage == Stage.NIGHT ? 5100 : 1000), "timed out waiting for birth or render");
        if (stage == Stage.FIRST) {
            check(live(level, subject) && !subject.isOnFire() && level.canSeeSky(site) && level.isDay(), "lost daylight subject");
            if (SkinFrame.complete("FIRST")) stage = Stage.LEAVE;
            return;
        }
        check(!level.isDay() && level != first, "expected second night window");
        if (arrival != null && !live(level, arrival)) arrival = null;
        if (stage == Stage.OPEN) {
            if (player.tickCount < 30 || restored == null || !live(level, restored)) return;
            check(disk == 1 && restored.blockPosition().equals(site) && level.getBlockEntity(SHOP)
                    instanceof RandomizableContainerBlockEntity box && box.getLootTable() != null
                    && box.getLootTable().location().toString().equals("zct:tier/common/shop"), "wrong city or zombie");
            LogUtils.getLogger().info("AF_SKIN DISK uuid={} city=Calvale samePosition=true", restored.getUUID());
            photo(Stage.SECOND, restored);
        } else if (stage == Stage.SECOND) {
            check(live(level, restored), "lost disk subject");
            if (SkinFrame.complete("SECOND")) {
                stage = Stage.NIGHT;
                ticks = 0;
            }
        } else if (stage == Stage.NIGHT && arrival != null) {
            check(!CityStreet.protect(arrival) && !arrival.getUUID().equals(subject.getUUID()), "night overlap");
            LogUtils.getLogger().info("AF_SKIN NIGHT uuid={} at={} engine=true experimental=false births={}",
                    arrival.getUUID(), arrival.blockPosition(), nights);
            photo(Stage.LAST, arrival);
        } else if (stage == Stage.LAST) {
            check(live(level, arrival), "lost night subject");
            if (SkinFrame.complete("LAST")) stage = Stage.EXIT;
        } else if (stage == Stage.NIGHT && ticks % 600 == 0) {
            LogUtils.getLogger().info("AF_SKIN_WAIT nightTicks={} births={}", ticks, nights);
        }
    }
}
