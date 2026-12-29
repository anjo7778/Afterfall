package dev.afprofile;

import com.mojang.logging.LogUtils;
import dev.afterfall.AfterfallConfig;
import dev.afterfall.DaylightCycle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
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
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.lwjgl.opengl.GL11;

/** Observe unmodified Survival, natural spawn location, clock, weather, equipment and AI. */
@Mod("af_day_profile")
@EventBusSubscriber(modid = "af_day_profile", value = Dist.CLIENT)
public final class DayProfile {
    private enum Step { TITLE, WORLD, EXIT, DONE }
    private static volatile Step step = Step.TITLE;
    private static final String MODE = System.getProperty("observer.expected");
    private static final boolean ON = "enabled".equals(MODE);
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final ArrayList<Zombie> joining = new ArrayList<>();
    private static final Map<UUID, Integer> admitted = new ConcurrentHashMap<>();
    private static final Map<UUID, ResourceLocation> skins = new ConcurrentHashMap<>();
    private static final AtomicInteger renders = new AtomicInteger();
    private static final Map<UUID, Streak> light = new HashMap<>();
    private record Streak(long tick, int age, int count) {}
    private static long lastJoin = -1;
    private static int ticks, cycles;

    private static void check(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_FIELD ERROR " + MODE + " " + why);
    }

    private static void texture(Minecraft mc, Zombie z) {
        var key = mc.getEntityRenderDispatcher().getRenderer(z).getTextureLocation(z);
        var texture = mc.getTextureManager().getTexture(key, null);
        check(key.getNamespace().equals("afterfall") && key.getPath().startsWith("runtime/outbreak/")
                && texture instanceof DynamicTexture live && live.getPixels() != null
                && live.getPixels().getWidth() == 64 && live.getPixels().getHeight() == 64
                && GL11.glIsTexture(texture.getId()), "missing live skin " + key);
        var previous = skins.putIfAbsent(z.getUUID(), key);
        check(previous == null || previous.equals(key), "changed skin");
    }

    // Count real render completions separately from off-camera texture resolution.
    @SubscribeEvent
    public static void rendered(RenderLivingEvent.Post<?, ?> event) {
        var mc = Minecraft.getInstance();
        if (step == Step.WORLD && event.getEntity() instanceof Zombie z && z.level() == mc.level
                && z.isAlive() && !z.isInvisible() && !z.isBaby()
                && admitted.getOrDefault(z.getUUID(), -1) == z.getId()) {
            texture(mc, z);
            renders.incrementAndGet();
        }
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (step == Step.TITLE && mc.screen instanceof TitleScreen screen) {
            check(mc.level == null && mc.getSingleplayerServer() == null && (ON || "absent".equals(MODE))
                    && !ModList.get().isLoaded("zct_cities")
                    && ModList.get().getModFileById("afterfall").getFile().getFileName().equals("afterfall-day.jar"),
                    "wrong package or world");
            var settings = new LevelSettings("FieldDay", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    new GameRules(), WorldDataConfiguration.DEFAULT);
            step = Step.WORLD;
            mc.createWorldOpenFlows().createFreshLevel("FieldDay", settings, new WorldOptions(3770L, true, false),
                    a -> a.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                            .createWorldDimensions(), screen);
        } else if (step == Step.WORLD && mc.level != null && mc.player != null) {
            for (var entry : admitted.entrySet()) {
                if (mc.level.getEntity(entry.getValue()) instanceof Zombie z && z.getUUID().equals(entry.getKey())
                        && z.isAlive() && !z.isInvisible() && !z.isBaby()) texture(mc, z);
            }
        } else if (step == Step.EXIT && mc.level != null) {
            step = Step.DONE;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel world) || !(event.getEntity() instanceof Zombie z)
                || !WALKER.walk(s -> s.anyMatch(f -> f.getDeclaringClass() == DaylightCycle.class
                && f.getMethodName().equals("offer")))) return;
        var now = world.getGameTime();
        var p = world.players().getFirst();
        var site = z.blockPosition();
        check(ON && !event.loadedFromDisk() && z.getType() == EntityType.ZOMBIE
                && z.getSpawnType() == MobSpawnType.NATURAL && world.isDay() && world.canSeeSky(site)
                && world.getBrightness(LightLayer.BLOCK, site) == 0 && !world.isVillage(site)
                && now % 100 == 0 && now != lastJoin && Math.abs(z.getY() - p.getY()) <= 12
                && !site.closerToCenterThan(p.position(), 24), "wrong origin, time or location");
        lastJoin = now;
        joining.add(z);
    }

    private static void pass(String evidence) {
        LogUtils.getLogger().info("AF_FIELD PASS {} {}", MODE, evidence);
        step = Step.EXIT;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent.Post event) {
        if (step != Step.WORLD) return;
        var server = event.getServer();
        var world = server.overworld();
        if (world.players().isEmpty()) return;
        var p = world.players().getFirst();
        check(++ticks < 1500 && server.isSingleplayer() && !server.isPublished()
                && world.players().size() == 1 && server.isSingleplayerOwner(p.getGameProfile())
                && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && p.isAlive()
                && world.getSeed() == 3770L && world.getDifficulty() == Difficulty.NORMAL && world.isDay()
                && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)
                && DaylightCycle.enabled(world) == ON && AfterfallConfig.ALPHA1_OUTBREAK.get() == ON,
                "session, configuration or deadline");
        var now = world.getGameTime();
        if (ticks == 1) {
            LogUtils.getLogger().info("AF_FIELD BOOT {} outbreak={} spawn={} biome={} time={}",
                    MODE, ON, p.blockPosition(), world.getBiome(p.blockPosition()).unwrapKey().orElseThrow().location(),
                    world.getDayTime());
        }
        if (now % 100 == 0 && p.tickCount >= 20) cycles++;
        if (!ON) {
            check(joining.isEmpty() && admitted.isEmpty(), "implicit activation");
            if (cycles >= 2) pass("cycles=" + cycles + " scheduled=0");
            return;
        }
        for (var z : joining) {
            check(world.getEntity(z.getUUID()) == z && world.getEntity(z.getId()) == z && z.isAlive()
                    && admitted.putIfAbsent(z.getUUID(), z.getId()) == null, "rejected or duplicated spawn");
            var nearby = world.getEntitiesOfClass(Zombie.class, p.getBoundingBox().inflate(64, 32, 64), Zombie::isAlive);
            long open = nearby.stream().filter(m -> world.canSeeSky(m.blockPosition())).count();
            check(nearby.size() <= 24 && open <= 6, "population overflow");
            LogUtils.getLogger().info("AF_FIELD ADMIT tick={} uuid={} site={} nearby={} open={} adult={}",
                    now, z.getUUID(), z.blockPosition(), nearby.size(), open, !z.isBaby());
        }
        joining.clear();
        int matched = 0, best = 0;
        UUID subject = null;
        for (var entry : admitted.entrySet()) {
            var id = entry.getKey();
            if (!(world.getEntity(id) instanceof Zombie z) || z.getId() != entry.getValue() || !z.isAlive()
                    || z.isBaby() || z.isInvisible() || z.isPassenger() || !skins.containsKey(id)) continue;
            matched++;
            var pos = z.blockPosition();
            if (!world.canSeeSky(pos) || world.getMaxLocalRawBrightness(pos) != 15
                    || !z.getItemBySlot(EquipmentSlot.HEAD).isEmpty() || z.isInWaterRainOrBubble()
                    || z.isInLava() || z.fireImmune() || z.isInvulnerable() || z.isNoAi()) continue;
            check(!z.isOnFire(), "burning unhelmeted daylight spawn " + id);
            if (z.getHealth() != z.getMaxHealth()) continue;
            var last = light.get(id);
            int count = last != null && last.tick() == now - 1 && last.age() == z.tickCount - 1 ? last.count() + 1 : 1;
            light.put(id, new Streak(now, z.tickCount, count));
            if (count > best) {
                best = count;
                subject = id;
            }
        }
        if (ticks % 100 == 0) LogUtils.getLogger().info("AF_FIELD TRACK liveSkins={} bright={} renderPosts={}",
                matched, best, renders.get());
        if (matched >= 2 && best >= 210) {
            pass("scheduled=" + admitted.size() + " liveSkins=" + matched + " bright=" + best + " uuid=" + subject
                    + " texture=" + skins.get(subject) + " renderPosts=" + renders.get());
        }
    }
}
