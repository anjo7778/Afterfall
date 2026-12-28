package dev.afterfall;

import com.corosus.zombieawareness.ZombieAwareness;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One non-player signal per integrated world. Observe the provider without calling into its hearing logic. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ExternalHearing {
    private static final String MODE = System.getProperty("afterfall.signal", "");
    private static final Set<Mob> routed = new HashSet<>();
    private static final long START = System.nanoTime();
    private static final List<Mob> group = new ArrayList<>();
    private static final Set<Mob> near = new HashSet<>();
    private static final Set<Mob> arrived = new HashSet<>();
    private static boolean created;
    private static volatile boolean done;
    private static BlockPos point;
    private static BlockPos observer;
    private static long setupTick;
    private static int events;
    private static Mob source;
    private static int attached;
    private static int positional;
    private static int markers;
    private static Mob skeleton;

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_EXTERNAL ERROR " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (System.nanoTime() - START > 300_000_000_000L) {
            LogUtils.getLogger().error("AF_EXTERNAL ERROR session timeout");
            mc.stop();
            return;
        }
        if (mc.getOverlay() != null) return;
        if (!created && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null, "unexpected client");
            created = true;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings("Hearing", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            LogUtils.getLogger().info("AF_EXTERNAL CREATE flat survival");
            mc.createWorldOpenFlows().createFreshLevel("Hearing", settings, new WorldOptions(7211L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (done && mc.level != null) {
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
        }
    }

    private static boolean marker(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString().equals("zombieawareness:scent");
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (point != null && event.getLevel() instanceof ServerLevel && marker(event.getEntity())
                && new AABB(point).inflate(2).contains(event.getEntity().position())) markers++;
    }

    @SubscribeEvent
    public static void noise(VanillaGameEvent event) {
        if (point == null || !(event.getLevel() instanceof ServerLevel)
                || !event.getVanillaEvent().equals(GameEvent.CONTAINER_CLOSE)) return;
        require(event.getCause() == source && point.equals(BlockPos.containing(event.getEventPosition())),
                "foreign container closure");
        events++;
    }

    @SubscribeEvent
    public static void sound(PlayLevelSoundEvent event) {
        if (point == null || !(event.getLevel() instanceof ServerLevel)
                || event.getSound() == null || event.getSound().value() != SoundEvents.CHEST_CLOSE) return;
        require(event.getSource() == SoundSource.BLOCKS, "unexpected sound category");
        if (event instanceof PlayLevelSoundEvent.AtEntity bound && bound.getEntity() == source) attached++;
        else if (event instanceof PlayLevelSoundEvent.AtPosition at
                && point.equals(BlockPos.containing(at.getPosition()))) positional++;
        else throw new IllegalStateException("AF_EXTERNAL ERROR foreign chest sound");
    }

    private static void verifySignal() {
        require(events + attached + positional == 1 && switch (MODE) {
            case "event" -> events == 1;
            case "attached" -> attached == 1;
            case "positional" -> positional == 1;
            default -> false;
        }, "missing, duplicate or mixed stimulus");
    }

    private static void setup(ServerLevel level, ServerPlayer player) {
        var mods = ModList.get();
        require(mods.isLoaded("coroutil") && mods.isLoaded("zombieawareness") && !mods.isLoaded("tacz")
                && Set.copyOf(ZombieAwareness.instance().getEnhancedMobs()).equals(
                        Set.of("minecraft:zombie", "minecraft:husk", "minecraft:zombie_villager")), "provider list");
        observer = player.blockPosition();
        var base = observer.offset(-21, -1, -6);
        // Separate opaque partitions hide the source and the stationary owner from the listeners.
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) for (int y = 0; y <= 4; y++) {
            var pos = base.offset(x, y, z);
            require(level.hasChunkAt(pos), "arena unloaded");
            boolean wall = y == 0 || y == 4 || x == 0 || x == 22 || z == 0 || z == 12 || x == 18 || x == 20
                    || (x == 11 && z >= 3 && z <= 9);
            level.setBlock(pos, (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
        }
        point = base.offset(19, 1, 6);
        // Use a living non-prey source to avoid vanilla villager targeting, even through walls.
        source = EntityType.COW.create(level);
        source.moveTo(point.getX() + 0.5, point.getY(), point.getZ() + 0.5, 0, 0);
        source.setNoAi(true);
        source.setSilent(true);
        source.setPersistenceRequired();
        require(level.addFreshEntity(source), "source absent");
        for (int z : new int[]{4, 5, 7, 8}) add(level, EntityType.ZOMBIE.create(level), base.offset(3, 1, z));
        skeleton = EntityType.SKELETON.create(level);
        add(level, skeleton, base.offset(3, 1, 6));
        setupTick = level.getGameTime();
        LogUtils.getLogger().info("AF_EXTERNAL READY mode={} integrated=true source=cow allowlist=3 zombies=4 skeleton=1", MODE);
    }

    private static void add(ServerLevel level, Mob mob, BlockPos pos) {
        mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        mob.setPersistenceRequired();
        mob.setSilent(true);
        mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
        require(level.addFreshEntity(mob), "missing listener");
        group.add(mob);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (done) return;
        var server = event.getServer();
        var level = server.overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        require(!server.isDedicatedServer() && !server.isPublished() && level.players().size() == 1
                && player.isAlive() && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && level.getSeed() == 7211L && AfterfallConfig.ALPHA1_OUTBREAK.get(), "wrong session");
        if (point == null) {
            if (player.tickCount >= 40 && player.onGround()) setup(level, player);
            return;
        }
        long tick = level.getGameTime() - setupTick;
        require(observer.equals(player.blockPosition()), "owner moved");
        require(source.isAlive() && point.equals(source.blockPosition()), "source lost or moved");
        for (var mob : group) {
            require(mob.isAlive() && mob.getTarget() == null && !mob.hasLineOfSight(player)
                    && !mob.hasLineOfSight(source), "combat or sight");
            if (!mob.getNavigation().isDone()) routed.add(mob);
            double distance = mob.position().distanceToSqr(point.getCenter());
            if (distance < 144) near.add(mob);
            if (distance < 25) arrived.add(mob);
        }
        if (tick == 100) {
            var area = new AABB(point).inflate(2);
            require(near.isEmpty() && routed.isEmpty() && events + attached + positional == 0 && markers == 0
                    && level.getEntitiesOfClass(Entity.class, area, ExternalHearing::marker).isEmpty()
                    && group.stream().allMatch(m -> m.onGround() && !m.isNoAi() && m.getNavigation().isDone()
                            && m.position().distanceToSqr(point.getCenter()) <= 18 * 18), "invalid quiet control");
            LogUtils.getLogger().info("AF_EXTERNAL QUIET ticks=100 markers=0 approaches=0");
            switch (MODE) {
                case "event" -> level.gameEvent(source, GameEvent.CONTAINER_CLOSE, point);
                case "attached" -> level.playSound(null, source, SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 1, 1);
                case "positional" -> level.playSound(null, source.getX(), source.getY(), source.getZ(),
                        SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 1, 1);
                default -> throw new IllegalStateException("AF_EXTERNAL ERROR signal mode");
            }
            long paths = group.stream().filter(m -> !m.getNavigation().isDone()).count();
            int live = level.getEntitiesOfClass(Entity.class, area, ExternalHearing::marker).size();
            LogUtils.getLogger().info("AF_EXTERNAL SIGNAL mode={} events={} attached={} positional={} immediatePaths={} joins={} live={}",
                    MODE, events, attached, positional, paths, markers, live);
            verifySignal();
            require(paths == 0 && markers == live && markers <= 1, "unexpected immediate response");
        }
        if (tick == 600) {
            LogUtils.getLogger().info("AF_EXTERNAL RESULT mode={} markers={} routed={} approaches={} arrivals={} skeleton={}",
                    MODE, markers, routed.size(), near.size(), arrived.size(), routed.contains(skeleton) || near.contains(skeleton));
            verifySignal();
            require(markers <= 1 && !routed.contains(skeleton) && !near.contains(skeleton),
                    "duplicate marker or wrong species");
            require(markers == 1 || (near.isEmpty() && routed.isEmpty()), "movement without provider evidence");
            require(!MODE.equals("positional") || (markers == 1 && arrived.size() >= 2),
                    "positional positive control inconclusive");
            LogUtils.getLogger().info("AF_EXTERNAL PASS mode={} markers={} arrivals={}/4 skeletonExcluded=true",
                    MODE, markers, arrived.size());
            done = true;
        }
    }
}
