package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;

/** The engine owns timing, location, population, placement, creation, initialization and addition. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class CityNoon {
    private static final boolean ACTIVE = Boolean.getBoolean("afterfall.cityNoon");
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static ServerPlayer observer;
    private static BlockPos start, proposal, accepted;
    private static long firstTick, firstDay, offeredAt, admittedAt;
    private static int checks, offers, positions, initializations, otherOpen, covered, streetY, high;
    private static float rawScore;
    private static boolean eligibleForAdjustment, adjusted;
    private static Zombie positioned, initialized, born;
    private static UUID uuid;

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent
        public static void register(RegisterSpawnPlacementsEvent event) {
            if (!ACTIVE) return;
            // OR is consulted after the original test fails. No location is selected here.
            event.register(EntityType.ZOMBIE, (type, access, reason, pos, random) -> {
                if (reason != MobSpawnType.NATURAL || !(access instanceof ServerLevel world)
                        || !observing(world) || !fromChunkSpawner()) return false;
                checks++;
                if (CityStreet.ACTIVE && (pos.getY() > streetY || pos.getY() < streetY - 1)) {
                    if (world.canSeeSky(pos)) high++;
                    return false;
                }
                if (!eligible(world, pos) || !Monster.checkAnyLightMonsterSpawnRules(type, access, reason, pos, random)
                        || !new DaylightAdmission(world, observer.getBoundingBox()).available()) return false;
                proposal = pos.immutable();
                offeredAt = world.getGameTime();
                // The preceding unmodified control rejected a sunny site. Here measure both gates at one site.
                if (++offers == 1) {
                    LogUtils.getLogger().info("AF_CITY DEFAULT originalPredicate=false at={} checks={} time={}",
                            proposal, checks, world.getDayTime());
                }
                return true;
            }, RegisterSpawnPlacementsEvent.Operation.OR);
        }
    }

    private static boolean observing(ServerLevel world) {
        return ACTIVE && born == null && observer != null && observer.level() == world
                && world.getServer().isSameThread() && AfterfallConfig.ALPHA1_OUTBREAK.get();
    }

    // A NATURAL label alone is insufficient. Direct additions and scripted finalizations must not qualify.
    private static boolean fromChunkSpawner() {
        return WALKER.walk(frames -> frames.anyMatch(frame -> frame.getDeclaringClass() == NaturalSpawner.class
                && frame.getMethodName().equals("spawnForChunk")));
    }

    private static boolean eligible(ServerLevel world, BlockPos pos) {
        return world.isDay() && !world.isRaining() && world.hasChunkAt(pos)
                && world.getWorldBorder().isWithinBounds(pos) && world.canSeeSky(pos)
                && world.getMaxLocalRawBrightness(pos) == 15 && world.getBrightness(LightLayer.BLOCK, pos) == 0
                && pos.closerToCenterThan(observer.position(), 64) && !pos.closerToCenterThan(observer.position(), 24)
                && Math.abs(pos.getY() - observer.getY()) <= 24 && !world.isVillage(pos)
                && world.getFluidState(pos).isEmpty() && world.getBlockState(pos.below())
                        .isValidSpawn(world, pos.below(), EntityType.ZOMBIE);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void placement(MobSpawnEvent.SpawnPlacementCheck event) {
        if (event.getEntityType() != EntityType.ZOMBIE || event.getSpawnType() != MobSpawnType.NATURAL
                || !(event.getLevel() instanceof ServerLevel world) || !observing(world)) return;
        accepted = null;
        positioned = initialized = null;
        eligibleForAdjustment = adjusted = false;
        if (!event.getPos().equals(proposal) || offeredAt != world.getGameTime() || !fromChunkSpawner()) return;
        proposal = null;
        require(event.getResult() == MobSpawnEvent.SpawnPlacementCheck.Result.DEFAULT
                && event.getDefaultResult(), "unexpected placement override");
        accepted = event.getPos().immutable();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void position(MobSpawnEvent.PositionCheck event) {
        if (!(event.getEntity() instanceof Zombie mob) || mob.getType() != EntityType.ZOMBIE
                || !(mob.level() instanceof ServerLevel world) || !observing(world) || event.getSpawner() != null
                || event.getSpawnType() != MobSpawnType.NATURAL || !mob.blockPosition().equals(accepted)
                || offeredAt != world.getGameTime() || !fromChunkSpawner()) return;
        require(event.getResult() == MobSpawnEvent.PositionCheck.Result.DEFAULT, "position override");
        require(positioned == null && !mob.isAddedToLevel(), "position checked twice");
        rawScore = mob.getWalkTargetValue(mob.blockPosition(), world);
        boolean rawRule = mob.checkSpawnRules(world, MobSpawnType.NATURAL);
        boolean clear = mob.checkSpawnObstruction(world);
        LogUtils.getLogger().info("AF_CITY RULES at={} rawScore={} rawRule={} clear={}",
                accepted, rawScore, rawRule, clear);
        eligibleForAdjustment = !rawRule && rawScore < 0 && clear;
        positioned = mob;
        positions++;
    }

    // Only the engine's subsequent rule evaluation can use the neutral value. Obstructions still veto.
    public static float walkScore(Monster mob, float score) {
        if (!ACTIVE || mob != positioned || !eligibleForAdjustment || adjusted || score != rawScore
                || !(mob.level() instanceof ServerLevel world) || !observing(world) || mob.isAddedToLevel()
                || offeredAt != world.getGameTime() || !mob.blockPosition().equals(accepted)
                || !fromChunkSpawner() || !WALKER.walk(frames -> frames.anyMatch(frame ->
                        frame.getDeclaringClass() == PathfinderMob.class && frame.getMethodName().equals("checkSpawnRules"))))
            return score;
        adjusted = true;
        LogUtils.getLogger().info("AF_CITY SCORE at={} original={} neutral=0", accepted, score);
        return 0.0F;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        if (positioned == null || event.getEntity() != positioned) return;
        var world = (ServerLevel) positioned.level();
        require(event.getSpawnType() == MobSpawnType.NATURAL && offeredAt == world.getGameTime()
                && positioned.blockPosition().equals(accepted) && fromChunkSpawner(), "wrong origin");
        require(eligibleForAdjustment == adjusted, "unexplained position success");
        initialized = positioned;
        initializations++;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel world) || !observing(world)
                || !(event.getEntity() instanceof Zombie mob) || mob.getType() != EntityType.ZOMBIE
                || mob.getSpawnType() != MobSpawnType.NATURAL || !fromChunkSpawner()) return;
        if (mob != initialized) {
            if (world.canSeeSky(mob.blockPosition())) otherOpen++;
            else covered++;
            return;
        }
        require(mob == positioned && mob.blockPosition().equals(accepted)
                && offeredAt == world.getGameTime() && eligible(world, accepted), "wrong join");
        if (CityStreet.ACTIVE && !CityStreet.candidate(world, observer, mob)) return;
        born = mob;
        uuid = mob.getUUID();
        admittedAt = world.getGameTime();
        LogUtils.getLogger().info("AF_CITY {} chunkSpawner=true fresh=true uuid={} at={} time={} sky=15 adjusted={} checks={} offers={} positions={} finalizations={}",
                CityStreet.ACTIVE ? "CANDIDATE" : "NATURAL", uuid, accepted, world.getDayTime(), adjusted, checks, offers, positions, initializations);
    }

    static boolean observe(MinecraftServer server, BlockPos shop) {
        var world = server.overworld();
        if (world.players().isEmpty() || world.players().getFirst().tickCount < 2) return false;
        var player = world.players().getFirst();
        require(ACTIVE && !server.isDedicatedServer() && !server.isPublished() && world.players().size() == 1
                && player.isCreative() && !player.isSpectator() && player.isAlive() && world.isDay() && !world.isRaining()
                && world.getDifficulty() == Difficulty.NORMAL && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT) && AfterfallConfig.ALPHA1_OUTBREAK.get(),
                "wrong session");
        if (observer == null) {
            observer = player;
            start = player.blockPosition();
            firstTick = world.getGameTime();
            firstDay = world.getDayTime();
            streetY = shop.getY();
            int expected = CityStreet.ACTIVE ? 1700 : 4200;
            require(firstDay >= expected && firstDay < expected + 400 && shop.closerToCenterThan(player.position(), CityStreet.ACTIVE ? 48 : 24)
                    && world.getBlockEntity(shop) instanceof RandomizableContainerBlockEntity box
                    && box.getLootTable() != null && box.getLootTable().location().toString().equals("zct:tier/common/shop"),
                    "wrong start");
            if (CityStreet.ACTIVE) CityStreet.describe(world, player);
            LogUtils.getLogger().info("AF_CITY NOON Calvale observer={} time={} spawning=true", start, firstDay);
        }
        long elapsed = world.getGameTime() - firstTick;
        require(player == observer && player.getBlockX() == start.getX() && player.getBlockZ() == start.getZ()
                && world.getDayTime() == firstDay + elapsed, "moved or skipped time");
        if (born != null) {
            require(born.isAlive() && born.isAddedToLevel() && born.getUUID().equals(uuid)
                    && world.getEntity(uuid) == born && world.getEntity(born.getId()) == born,
                    "unconfirmed daytime spawn");
            if (CityStreet.ACTIVE) {
                int result = CityStreet.observe(world, player, world.getGameTime() - admittedAt);
                if (result < 0) {
                    born = null;
                } else if (result > 0) {
                    LogUtils.getLogger().info("AF_CITY NATURAL uuid={} chunkSpawner=true fresh=true admitted={} streetY={}",
                            uuid, admittedAt, streetY);
                    LogUtils.getLogger().info("AF_CITY CONFIRMED uuid={} age={} otherOpen={} covered={} offControlFire={}",
                            uuid, born.tickCount, otherOpen, covered, born.isOnFire());
                    return true;
                }
            } else if (world.getGameTime() - admittedAt >= 20) {
                require(born.tickCount >= 19, "not ticking");
                LogUtils.getLogger().info("AF_CITY CONFIRMED uuid={} age={} otherOpen={} covered={} onFire={}",
                        uuid, born.tickCount, otherOpen, covered, born.isOnFire());
                return true;
            }
        }
        if (elapsed > 0 && elapsed % 600 == 0) {
            LogUtils.getLogger().info("AF_CITY WAIT ticks={} checks={} offers={} positions={} finalizations={} otherOpen={} covered={} outsideHeight={}",
                    elapsed, checks, offers, positions, initializations, otherOpen, covered, high);
        }
        require(elapsed < (CityStreet.ACTIVE ? (born == null ? 8100 : 8900) : 5200), "no confirmed automatic daytime birth");
        proposal = accepted = null;
        positioned = initialized = null;
        return false;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_CITY NOON_ERROR " + reason);
    }
}
