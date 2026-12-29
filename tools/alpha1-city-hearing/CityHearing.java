package dev.afcity;

import com.mojang.logging.LogUtils;
import dev.afterfall.Investigation;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Separate observation mod. The gameplay JAR contains no test callbacks. */
@Mod("af_city_hearing")
@EventBusSubscriber(modid = "af_city_hearing", value = Dist.CLIENT)
public final class CityHearing {
    private enum Step { TITLE, START, LOAD, SETTLE, READY, STILL, HIDDEN, BACK, COOLDOWN, WAIT, MOVE, PAVED, EXIT, DONE }
    private static volatile Step step = Step.TITLE;
    private static final BlockPos STREET = new BlockPos(3188, 68, -1901);
    private static final BlockPos SHOP = new BlockPos(3186, 68, -1934);
    private static final ChunkPos CENTER = new ChunkPos(STREET);
    private static ChunkPos cell = CENTER;
    private static BlockPos sourceSite;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("af_city_hearing", Comparator.comparingLong(ChunkPos::toLong));
    private static Zombie fixed, ordinary;
    private static List<Zombie> witnesses = List.of();
    private static Villager source;
    private static BlockPos point, second, from, other;
    private static long start;
    private static int leaves, joins, ticks, breaks;
    private static double initial;

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_URBAN ERROR " + step + " " + why);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        var screen = mc.screen;
        if (step == Step.TITLE && (screen instanceof TitleScreen || screen != null &&
                screen.getClass().getName().equals("com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen"))) {
            var mods = ModList.get();
            require(mc.level == null && mc.getSingleplayerServer() == null && mods.isLoaded("zct_cities")
                    && mods.isLoaded("tacz") && mods.isLoaded("lrtactical") && !mods.isLoaded("zombieawareness")
                    && mods.getModFileById("afterfall").getFile().getFileName().equals("afterfall-city.jar"), "package");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings("CityHearing", GameType.CREATIVE, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            step = Step.START;
            mc.createWorldOpenFlows().createFreshLevel("CityHearing", settings, new WorldOptions(3770L, true, false),
                    a -> a.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                            .createWorldDimensions(), screen);
        } else if (step == Step.EXIT && mc.level != null) {
            step = Step.DONE;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        var level = event.getServer().overworld();
        require(step == Step.START && level.getSeed() == 3770L && event.getServer().isSingleplayer(), "session");
        level.setDayTime(18000);
        // The owner must be far away so only the fixture can hold the city chunk.
        level.setDefaultSpawnPos(level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.ZERO), 0);
    }

    private static boolean owned(Zombie z) { return ((Investigation) z.getNavigation()).afterfall$owns(); }

    private static boolean moving(Zombie z) {
        var nav = z.getNavigation();
        return !nav.isDone() && nav.getPath() != null && nav.getPath().getTarget().equals(point);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void leaving(EntityLeaveLevelEvent event) {
        if (step != Step.HIDDEN) return;
        for (var mob : witnesses) if (mob == event.getEntity()) {
            require(!mob.isRemoved() && moving(mob) && owned(mob) == (mob == fixed), "departure");
            leaves++;
        }
    }

    @SubscribeEvent
    public static void join(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel) || step.ordinal() < Step.STILL.ordinal()) return;
        for (var mob : witnesses) if (mob.getUUID().equals(event.getEntity().getUUID())) joins++;
    }

    private static boolean ready(ServerLevel level) {
        if (!level.isPositionEntityTicking(from == null ? STREET : from)) return false;
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++)
            if (!level.getChunkSource().hasChunk(cell.x + x, cell.z + z)) return false;
        return true;
    }

    private static boolean open(ServerLevel level, ChunkPos candidate, BlockPos pos) {
        return new ChunkPos(pos).equals(candidate) && level.hasChunkAt(pos) && level.getBlockState(pos).isAir()
                && level.getBlockState(pos.above()).isAir()
                && level.getBlockState(pos.below()).isCollisionShapeFullBlock(level, pos.below())
                && level.canSeeSky(pos);
    }

    // Read only. Do not clear roads, open containers or build a test platform.
    private static boolean lane(ServerLevel level) {
        int examined = 0;
        // The validated shop stays in the original area. Search only the already loaded 7x7 margin.
        for (int height : new int[]{0, 1, -1, 2, -2}) {
            for (int ring = 0; ring <= 3; ring++) {
                for (int dx = -ring; dx <= ring; dx++) for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    var candidate = new ChunkPos(CENTER.x + dx, CENTER.z + dz);
                    if (!level.getChunkSource().hasChunk(candidate.x, candidate.z)) continue;
                    examined++;
                    if (!laneIn(level, candidate, STREET.getY() + height)) continue;
                    if (!candidate.equals(CENTER)) {
                        var chunks = level.getChunkSource();
                        chunks.addRegionTicket(TICKET, candidate, 4, candidate);
                        chunks.removeRegionTicket(TICKET, CENTER, 4, CENTER);
                        cell = candidate;
                    }
                    LogUtils.getLogger().info("AF_SITE lane={} cell={} floorsChecked={} material={}",
                            from, cell, examined, level.getBlockState(from.below()));
                    return true;
                }
            }
        }
        LogUtils.getLogger().info("AF_SITE no lane floorsChecked={}", examined);
        return false;
    }

    private static boolean laneIn(ServerLevel level, ChunkPos candidate, int y) {
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) {
            var p = candidate.getBlockAt(x, y, z);
            if (!open(level, candidate, p)) continue;
            for (var dir : Direction.Plane.HORIZONTAL) {
                var side = dir.getClockWise();
                var goal = p.relative(dir, 6).relative(side);
                if (!new ChunkPos(goal.relative(side)).equals(candidate)
                        || !level.getBlockState(goal).is(Blocks.AIR)
                        || !level.getBlockState(goal.relative(side)).is(Blocks.AIR)) continue;
                boolean clear = true;
                for (int i = 0; i <= 6 && clear; i++) for (int j = 0; j <= 2; j++) {
                    if (!open(level, candidate, p.relative(dir, i).relative(side, j))) { clear = false; break; }
                }
                if (!clear) continue;
                from = p;
                other = p.relative(side, 2);
                point = goal;
                second = point.relative(side);
                sourceSite = point.relative(side.getOpposite());
                return true;
            }
        }
        return false;
    }

    private static Zombie witness(ServerLevel level, BlockPos site) {
        var mob = EntityType.ZOMBIE.create(level);
        mob.goalSelector.removeAllGoals(g -> true);
        mob.targetSelector.removeAllGoals(g -> true);
        mob.moveTo(site.getBottomCenter());
        mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        mob.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(35);
        mob.setPersistenceRequired();
        require(level.addFreshEntity(mob), "witness");
        return mob;
    }

    private static void disturb(ServerLevel level, BlockPos at) {
        // Only a temporary test stone, placed in empty air and removed by the villager event.
        require(level.getEntity(source.getUUID()) == source && source.isAlive() && open(level, cell, at) && level.getBlockState(at).is(Blocks.AIR)
                && level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState())
                && level.destroyBlock(at, false, source) && level.getBlockState(at).is(Blocks.AIR), "break");
        breaks++;
    }

    private static void await(ServerLevel level, BooleanSupplier done) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!done.getAsBoolean()) {
            require(System.nanoTime() - end < 0, "ticket transition timeout leaves=" + leaves);
            if (!level.getChunkSource().pollTask()) LockSupport.parkNanos(100_000);
        }
    }

    private static void hide(ServerLevel level) {
        var chunks = level.getChunkSource();
        long before = level.getGameTime();
        step = Step.HIDDEN;
        chunks.removeRegionTicket(TICKET, cell, 0, cell);
        await(level, () -> witnesses.stream().allMatch(h -> level.getEntity(h.getUUID()) == null));
        require(leaves == 2 && witnesses.stream().allMatch(h -> !h.isRemoved() && !owned(h)), "hidden");
        chunks.addRegionTicket(TICKET, cell, 4, cell);
        await(level, () -> level.isPositionEntityTicking(from == null ? STREET : from)
                && witnesses.stream().allMatch(h -> level.getEntity(h.getUUID()) == h));
        require(level.getGameTime() == before && leaves == 2 && joins == 0 && fixed.getNavigation().isDone()
                && moving(ordinary) && !owned(ordinary) && witnesses.stream().allMatch(h -> !h.isRemoved()), "return");
        LogUtils.getLogger().info("AF_URBAN RETURN same=2 leaves=2 joins=0 removed=0 stale=0 ordinary=1");
        step = Step.BACK;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (step == Step.TITLE || step == Step.EXIT || step == Step.DONE) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        long now = level.getGameTime();
        require(level.players().size() == 1 && !event.getServer().isPublished() && ++ticks < 4000 && joins == 0
                && !STREET.closerThan(player.blockPosition(), 512) && level.getDayTime() == 18000, "isolation or deadline");
        switch (step) {
            case START -> {
                if (player.tickCount < 60) return;
                level.getChunkSource().addRegionTicket(TICKET, cell, 4, cell);
                step = Step.LOAD;
            }
            case LOAD -> {
                if (!ready(level) || !level.hasChunkAt(SHOP)) return;
                require(level.getBlockEntity(SHOP) instanceof RandomizableContainerBlockEntity box
                        && box.getLootTable() != null && box.getLootTable().location().toString().equals("zct:tier/common/shop"),
                        "missing original ZCT shop");
                if (Boolean.getBoolean("afterfall.streetSurvey")) {
                    StreetSurvey.record(level, CENTER, STREET.getY() - 1);
                    step = Step.EXIT;
                    level.getChunkSource().removeRegionTicket(TICKET, cell, 4, cell);
                    return;
                }
                if (Boolean.getBoolean("afterfall.pavedStreet")) {
                    PavedProof.begin(level, player, CENTER, TICKET);
                    step = Step.PAVED;
                    return;
                }
                require(lane(level), "no clear lane");
                step = Step.SETTLE;
            }
            case PAVED -> {
                if (PavedProof.tick()) step = Step.EXIT;
            }
            case SETTLE -> {
                // Wait for the actual test chunk, including both full navigation margins, before adding actors.
                if (!ready(level) || !level.areEntitiesLoaded(cell.toLong())) return;
                require(open(level, cell, from) && open(level, cell, other) && open(level, cell, sourceSite),
                        "changed surface");
                source = EntityType.VILLAGER.create(level);
                source.moveTo(sourceSite.getBottomCenter());
                source.setNoAi(true);
                source.setPersistenceRequired();
                require(level.addFreshEntity(source), "villager");
                fixed = witness(level, from);
                ordinary = witness(level, other);
                witnesses = List.of(fixed, ordinary);
                LogUtils.getLogger().info("AF_URBAN CITY name=Calvale shop=zct:tier/common/shop at={} package=afterfall-city.jar", from);
                step = Step.READY;
            }
            case READY -> {
                if (!witnesses.stream().allMatch(Entity::onGround)) return;
                disturb(level, point);
                require(witnesses.stream().allMatch(h -> owned(h) && moving(h)), "first investigation");
                var nav = ordinary.getNavigation();
                var path = nav.getPath();
                require(nav.moveTo(path, 1) && path == nav.getPath() && !owned(ordinary), "ordinary takeover");
                start = now;
                level.getChunkSource().addRegionTicket(TICKET, cell, 0, cell);
                level.getChunkSource().removeRegionTicket(TICKET, cell, 4, cell);
                step = Step.STILL;
            }
            case STILL -> {
                if (now - start < 8) return;
                require(!level.isPositionEntityTicking(from == null ? STREET : from) && now < start + 40, "not standing still");
                hide(level);
            }
            case BACK -> {
                require(fixed.getNavigation().isDone() && !((Investigation) fixed.getNavigation()).afterfall$pending()
                        && moving(ordinary) && !owned(ordinary), "stale investigation or lost ordinary order");
                if (now - start < 45 || !ready(level)) return;
                require(now - start < 60, "missed cooldown interval");
                disturb(level, second);
                require(!owned(fixed) && fixed.getNavigation().isDone() && moving(ordinary) && !owned(ordinary), "early restart");
                LogUtils.getLogger().info("AF_URBAN COOLDOWN age={} accepted=0 ordinary=1", now - start);
                step = Step.COOLDOWN;
            }
            case COOLDOWN -> {
                if (now - start < 70) return;
                require(fixed.getNavigation().isDone() && moving(ordinary), "order changed");
                ordinary.getNavigation().stop();
                disturb(level, point);
                require(owned(fixed) && moving(fixed), "new investigation");
                start = now;
                step = Step.WAIT;
            }
            case WAIT -> {
                if (now - start < 40) {
                    require(owned(fixed) && moving(fixed), "early expiry");
                    return;
                }
                require(!owned(fixed) && fixed.getNavigation().isDone()
                        && !((Investigation) fixed.getNavigation()).afterfall$pending(), "late expiry");
                if (now - start < 65) return;
                LogUtils.getLogger().info("AF_URBAN EXPIRE ticks=40 quiet=25");
                fixed.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.23);
                initial = fixed.position().distanceTo(point.getBottomCenter());
                disturb(level, point);
                require(owned(fixed) && moving(fixed), "mobile hearing");
                start = now;
                step = Step.MOVE;
            }
            case MOVE -> {
                double closed = initial - fixed.position().distanceTo(point.getBottomCenter());
                require(fixed.isAlive() && fixed.getTarget() == null && now - start <= 40, "movement");
                if (closed < 2.0) return;
                require(breaks == 4 && owned(fixed) && moving(fixed), "wrong movement owner");
                LogUtils.getLogger().info("AF_URBAN PASS events={} same=2 closed={} ticks={} target=none", breaks, closed, now-start);
                step = Step.EXIT;
                level.getChunkSource().removeRegionTicket(TICKET, cell, 4, cell);
            }
            default -> throw new IllegalStateException("AF_URBAN ERROR phase");
        }
    }
}
