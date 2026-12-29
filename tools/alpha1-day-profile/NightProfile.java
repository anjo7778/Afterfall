package dev.afprofile;

import com.mojang.logging.LogUtils;
import dev.afterfall.AfterfallConfig;
import dev.afterfall.DaylightCycle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.lwjgl.opengl.GL11;

/** Fresh normal terrain. Set the initial time before login and protect only the stationary observer. */
@Mod("af_day_profile")
@EventBusSubscriber(modid = "af_day_profile", value = Dist.CLIENT)
public final class NightProfile {
    private enum Step { TITLE, WORLD, EXIT, DONE }
    private static volatile Step step = Step.TITLE;
    private static final String MODE = System.getProperty("observer.expected");
    private static final boolean ON = "enabled".equals(MODE);
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private record Birth(BlockPos pos, long time) {}
    private record Arrival(Zombie mob, Birth birth) {}
    private static final Map<Zombie, Birth> pending = new IdentityHashMap<>();
    private static final ArrayList<Arrival> joins = new ArrayList<>();
    private static final HashSet<UUID> live = new HashSet<>();
    // Observe all tracked natural adults separately. Only subjects can pass the surface check.
    private static final Map<UUID, Integer> tracked = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> subjects = new ConcurrentHashMap<>();
    private static final Map<UUID, ResourceLocation> skins = new ConcurrentHashMap<>();
    private static int ticks, births, sky, prevented;
    private static ServerLevel observed;
    private static long offset;

    private static void check(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_NIGHT ERROR " + MODE + " " + why);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (step == Step.TITLE && mc.screen instanceof TitleScreen screen) {
            check(mc.level == null && mc.getSingleplayerServer() == null && (ON || "absent".equals(MODE))
                    && !ModList.get().isLoaded("zct_cities")
                    && ModList.get().getModFileById("afterfall").getFile().getFileName().equals("afterfall-day.jar"),
                    "wrong package or profile");
            var settings = new LevelSettings("FieldNight", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    new GameRules(), WorldDataConfiguration.DEFAULT);
            step = Step.WORLD;
            mc.createWorldOpenFlows().createFreshLevel("FieldNight", settings, new WorldOptions(3770L, true, false),
                    a -> a.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                            .createWorldDimensions(), screen);
        } else if (step == Step.WORLD && mc.level != null && mc.player != null) {
            for (var entry : tracked.entrySet()) {
                if (!(mc.level.getEntity(entry.getValue()) instanceof Zombie z)
                        || !z.getUUID().equals(entry.getKey()) || z.getType() != EntityType.ZOMBIE
                        || !z.isAlive() || z.isInvisible() || z.isBaby()) continue;
                var key = mc.getEntityRenderDispatcher().getRenderer(z).getTextureLocation(z);
                if (ON) {
                    var texture = mc.getTextureManager().getTexture(key, null);
                    check(key.getNamespace().equals("afterfall") && key.getPath().startsWith("runtime/outbreak/")
                            && texture instanceof DynamicTexture t && t.getPixels() != null
                            && t.getPixels().getWidth() == 64 && t.getPixels().getHeight() == 64
                            && GL11.glIsTexture(t.getId()), "unavailable custom texture " + key);
                } else {
                    check(key.toString().equals("minecraft:textures/entity/zombie/zombie.png"), "unexpected skin " + key);
                }
                var old = skins.putIfAbsent(z.getUUID(), key);
                if (old == null) LogUtils.getLogger().info("AF_NIGHT TEXTURE {} uuid={} key={}", MODE, z.getUUID(), key);
                check(old == null || key.equals(old), "changed texture");
            }
        } else if (step == Step.EXIT && mc.level != null) {
            step = Step.DONE;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        var world = event.getServer().overworld();
        check(step == Step.WORLD && world.players().isEmpty() && world.getSeed() == 3770L, "world");
        observed = world;
        world.setDayTime(15000);
        offset = world.getDayTime() - world.getGameTime();
    }

    // This handler lives only in the observer jar. Keep Survival and vanilla targeting intact.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void protectObserver(LivingIncomingDamageEvent event) {
        if (!ON || step != Step.WORLD || !(event.getEntity() instanceof ServerPlayer p)
                || p.level() != observed) return;
        var server = observed.getServer();
        if (!server.isSameThread() || !server.isSingleplayer() || server.isPublished()
                || !server.isSingleplayerOwner(p.getGameProfile())) return;
        event.setCanceled(true);
        if (++prevented == 1) LogUtils.getLogger().info("AF_NIGHT PROTECTED firstHitTick={}", ticks);
    }

    private static boolean engine() {
        return WALKER.walk(s -> s.anyMatch(f -> f.getDeclaringClass() == NaturalSpawner.class
                && f.getMethodName().equals("spawnForChunk")));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        if (step != Step.WORLD || event.getSpawnType() != MobSpawnType.NATURAL
                || !(event.getEntity() instanceof Zombie z) || z.getType() != EntityType.ZOMBIE
                || !(z.level() instanceof ServerLevel world) || world != world.getServer().overworld()
                || world.isDay() || !engine()) return;
        births++;
        pending.put(z, new Birth(z.blockPosition(), world.getGameTime()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent event) {
        if (step != Step.WORLD || !(event.getLevel() instanceof ServerLevel world)
                || world != world.getServer().overworld() || !(event.getEntity() instanceof Zombie z)
                || z.getType() != EntityType.ZOMBIE) return;
        check(!WALKER.walk(s -> s.anyMatch(f -> f.getDeclaringClass() == DaylightCycle.class)),
                "daytime provider active at night");
        var birth = pending.remove(z);
        if (birth == null) return;
        check(!event.loadedFromDisk() && engine() && !world.isDay() && z.getSpawnType() == MobSpawnType.NATURAL
                && birth.time() == world.getGameTime() && birth.pos().equals(z.blockPosition()), "wrong origin");
        joins.add(new Arrival(z, birth));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        if (step != Step.WORLD) return;
        var server = event.getServer();
        var world = server.overworld();
        pending.clear();
        if (world.players().isEmpty()) {
            joins.clear();
            return;
        }
        var p = world.players().getFirst();
        check(p.isAlive(), "owner died at " + ticks + " ticks, eligible=" + subjects.size()
                + " trackedSkins=" + skins.size());
        check(world == observed && server.isSingleplayer() && !server.isPublished() && world.players().size() == 1
                && server.isSingleplayerOwner(p.getGameProfile())
                && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && world.getDifficulty() == Difficulty.NORMAL
                && !world.isDay() && world.getDayTime() - world.getGameTime() == offset
                && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)
                && DaylightCycle.enabled(world) == ON && AfterfallConfig.ALPHA1_OUTBREAK.get() == ON,
                "session, clock or configuration");
        if (++ticks == 1) LogUtils.getLogger().info("AF_NIGHT BOOT {} outbreak={} spawn={} biome={} time={}",
                MODE, ON, p.blockPosition(), world.getBiome(p.blockPosition()).unwrapKey().orElseThrow().location(),
                world.getDayTime());
        for (var arrival : joins) {
            var z = arrival.mob();
            var at = arrival.birth().pos();
            if (!z.isAlive() || world.getEntity(z.getUUID()) != z || world.getEntity(z.getId()) != z) continue;
            check(live.add(z.getUUID()), "duplicate admission");
            if (!z.isBaby() && !z.isInvisible()) tracked.put(z.getUUID(), z.getId());
            if (!world.canSeeSky(at)) continue;
            sky++;
            LogUtils.getLogger().info("AF_NIGHT SKY uuid={} site={} baby={} rider={} noAI={} invisible={}"
                            + " wet={} light={} close={} far={} dy={}",
                    z.getUUID(), at, z.isBaby(), z.isPassenger(), z.isNoAi(), z.isInvisible(),
                    !world.getFluidState(at).isEmpty(), world.getBrightness(LightLayer.BLOCK, at),
                    at.closerToCenterThan(p.position(), 24), !at.closerToCenterThan(p.position(), 72),
                    Math.abs(p.getY() - at.getY()));
            if (z.isBaby() || z.isPassenger() || z.isNoAi() || z.isInvisible() || !world.getFluidState(at).isEmpty()
                    || world.getBrightness(LightLayer.BLOCK, at) != 0 || !at.closerToCenterThan(p.position(), 72)
                    || at.closerToCenterThan(p.position(), 24) || Math.abs(p.getY() - at.getY()) > 12) continue;
            subjects.put(z.getUUID(), z.getId());
            LogUtils.getLogger().info("AF_NIGHT SURFACE {} uuid={} tick={} site={} ground={} distance={}",
                    MODE, z.getUUID(), arrival.birth().time(), at, world.getBlockState(at.below()).getBlock(),
                    Math.round(z.distanceTo(p)));
        }
        joins.clear();
        if (ticks % 100 == 0) LogUtils.getLogger().info("AF_NIGHT TRACK births={} liveJoins={} sky={} near={} trackedSkins={}",
                births, live.size(), sky, subjects.size(), skins.size());
        check(ticks <= 1500, "no matching natural surface zombie");
        if (ticks < 100) return;
        for (var entry : skins.entrySet()) {
            if (!subjects.containsKey(entry.getKey())) continue;
            if (!(world.getEntity(entry.getKey()) instanceof Zombie z) || z.getId() != subjects.get(entry.getKey())
                    || !z.isAlive() || z.isBaby() || z.isInvisible() || z.tickCount < 10) continue;
            LogUtils.getLogger().info("AF_NIGHT PASS {} ticks={} births={} liveJoins={} sky={} near={} trackedSkins={}"
                            + " uuid={} texture={} age={} protectedHits={}", MODE, ticks, births, live.size(), sky,
                    subjects.size(), skins.size(), entry.getKey(), entry.getValue(), z.tickCount, prevented);
            step = Step.EXIT;
            return;
        }
    }
}
