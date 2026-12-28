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
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One stationary owner, one synthetic chest closure, no player controls or other hearing adapters. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ExternalHearing {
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
        if (point != null && event.getLevel() instanceof ServerLevel && event.getCause() instanceof ServerPlayer
                && event.getVanillaEvent().equals(GameEvent.CONTAINER_CLOSE)
                && point.equals(BlockPos.containing(event.getEventPosition()))) events++;
    }

    private static void setup(ServerLevel level, ServerPlayer player) {
        var mods = ModList.get();
        require(mods.isLoaded("coroutil") && mods.isLoaded("zombieawareness") && !mods.isLoaded("tacz")
                && Set.copyOf(ZombieAwareness.instance().getEnhancedMobs()).equals(
                        Set.of("minecraft:zombie", "minecraft:husk", "minecraft:zombie_villager")), "provider list");
        observer = player.blockPosition();
        var base = observer.offset(-21, -1, -6);
        // Cover from the public single-noise arena. A second wall isolates the motionless Survival owner.
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) for (int y = 0; y <= 4; y++) {
            var pos = base.offset(x, y, z);
            require(level.hasChunkAt(pos), "arena unloaded");
            boolean wall = y == 0 || y == 4 || x == 0 || x == 22 || z == 0 || z == 12 || x == 20
                    || (x == 11 && z >= 3 && z <= 9);
            level.setBlock(pos, (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
        }
        point = base.offset(19, 1, 6);
        for (int z : new int[]{4, 5, 7, 8}) add(level, EntityType.ZOMBIE.create(level), base.offset(3, 1, z));
        skeleton = EntityType.SKELETON.create(level);
        add(level, skeleton, base.offset(3, 1, 6));
        setupTick = level.getGameTime();
        LogUtils.getLogger().info("AF_EXTERNAL READY integrated=true allowlist=3 zombies=4 skeleton=1");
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
        for (var mob : group) {
            require(mob.isAlive() && mob.getTarget() == null && !mob.hasLineOfSight(player), "combat or sight");
            double distance = mob.position().distanceToSqr(point.getCenter());
            if (distance < 144) near.add(mob);
            if (distance < 25) arrived.add(mob);
        }
        if (tick == 100) {
            var area = new AABB(point).inflate(2);
            require(near.isEmpty() && events == 0 && markers == 0
                    && level.getEntitiesOfClass(Entity.class, area, ExternalHearing::marker).isEmpty()
                    && group.stream().allMatch(m -> m.onGround() && !m.isNoAi() && m.getNavigation().isDone()
                            && m.position().distanceToSqr(point.getCenter()) <= 18 * 18), "invalid quiet control");
            LogUtils.getLogger().info("AF_EXTERNAL QUIET ticks=100 markers=0 approaches=0");
            level.gameEvent(player, GameEvent.CONTAINER_CLOSE, point);
            long paths = group.stream().filter(m -> !m.getNavigation().isDone()).count();
            LogUtils.getLogger().info("AF_EXTERNAL EVENT closures={} immediatePaths={} markers={}", events, paths, markers);
            require(events == 1 && paths == 0 && markers == 0, "unexpected local response");
            level.playSound(null, point, SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 1, 1);
            int live = level.getEntitiesOfClass(Entity.class, area, ExternalHearing::marker).size();
            LogUtils.getLogger().info("AF_EXTERNAL SOUND joins={} live={}", markers, live);
            require(markers == 1 && live == 1, "expected one external sound marker");
        }
        if (tick == 600) {
            LogUtils.getLogger().info("AF_EXTERNAL RESULT approaches={} arrivals={} skeleton={} markers={}",
                    near.size(), arrived.size(), near.contains(skeleton), markers);
            require(events == 1 && markers == 1 && !near.contains(skeleton) && arrived.size() >= 2,
                    "duplicate hearing, wrong species or insufficient arrivals");
            LogUtils.getLogger().info("AF_EXTERNAL PASS arrivals={}/4 skeletonExcluded=true markers=1", arrived.size());
            done = true;
        }
    }
}
