package dev.afreach;

import com.mojang.logging.LogUtils;
import dev.afreach.mixin.SunQuery;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Disposable subscriber in the external observer jar. Samples the existing provider without spawning entities. */
@Mod("af_reach_day")
@EventBusSubscriber(modid = "af_reach_day", value = Dist.CLIENT)
public final class ArrivalObserver {
    private static final int SLOTS = 12, LAST = (SLOTS - 1) * 100, END = LAST + 210;
    // 2,401 loading ticks after first arrival, up to 65 search steps, one final recheck.
    private static final int MAX_HANDOFF = 1 + 2401 + 65 + 1;
    private static final int MAX_WARMUP = MAX_HANDOFF + 99;
    private static final StackWalker WALKER = StackWalker.getInstance();
    private static final Set<UUID> seen = new HashSet<>();
    private static final Trace[] cohort = new Trace[SLOTS];
    private static final boolean HOSTED = "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
            && "Linux".equals(System.getenv("RUNNER_OS"))
            && "anjo7778/Afterfall".equals(System.getenv("GITHUB_REPOSITORY"))
            && "refs/heads/codex/ci-alpha03-combined".equals(System.getenv("GITHUB_REF"));
    private static List<BlockPos> lane;
    private static UUID ownerId;
    private static double startX, startZ;
    private static long lastTick = -1;
    private static boolean unavailable;
    private static volatile long armedAt;
    private static boolean closing, clientBound, inSurvey;
    private static ServerLevel world;
    private static ServerPlayer owner;
    private static BlockPos anchor, spawn;
    private static long first = -1, boundary = -1;
    private static int warmup, overlap, early, extra, tail, frames;
    private static volatile boolean done;

    private static Counts before;
    private static Zombie pending;
    private static UUID identity;
    private static BlockPos candidate, origin;
    private static int flags;

    public ArrivalObserver() {
        check(HOSTED, "observer outside approved job");
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_CURB ERROR " + reason);
    }

    private static void emit(String row) {
        LogUtils.getLogger().info("AF_CURB {}", row);
    }

    // Use the same first Post tick, owner object and block as the frozen ArrivalHost.
    private static void bind(ServerLevel level, ServerPlayer player) {
        world = level;
        owner = player;
        ownerId = player.getUUID();
        anchor = player.blockPosition().immutable();
        spawn = level.getSharedSpawnPos().immutable();
        startX = player.getX();
        startZ = player.getZ();
    }

    // The build-only host copy has no registration annotations.
    // This is the sole server forwarding point. Do not register ArrivalHost manually.
    @SubscribeEvent
    public static void survey(ServerTickEvent.Post event) {
        if (!HOSTED || done || first >= 0) return;
        check(!inSurvey, "nested host");
        inSurvey = true;
        try {
            ArrivalHost.server(event);
        } finally {
            inSurvey = false;
        }
    }

    static boolean accepting() {
        return HOSTED && inSurvey && !done && first < 0;
    }

    private static boolean stationary() {
        return owner.getUUID().equals(ownerId) && owner.blockPosition().equals(anchor)
                && owner.getX() == startX && owner.getZ() == startZ && spawn.equals(world.getSharedSpawnPos());
    }

    static void arm(ServerLevel level, ServerPlayer player, List<BlockPos> cells, int inRange, List<String> city) {
        check(accepting() && !unavailable && world == level && owner == player && stationary()
                && level.getGameTime() == lastTick && player.tickCount >= 20, "first owner");
        long next = lastTick - lastTick % 100 + 100;
        check(warmup <= MAX_HANDOFF && warmup + next - lastTick - 1 <= MAX_WARMUP, "arm deadline");
        lane = cells;
        overlap = inRange;
        first = next;
        LogUtils.getLogger().info("AF_ARRIVAL ARMED tick={} seen={} overlap={} owner_city={}",
                lastTick, warmup, overlap, city);
        armedAt = System.nanoTime();
    }

    // The only shutdown path after handoff. CLOSED reports a disconnect, never a positive street result.
    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        long start = armedAt;
        if (!HOSTED || closing) return;
        var mc = Minecraft.getInstance();
        if (start == 0) {
            if (!clientBound) {
                var mods = ModList.get();
                check(mc.level == null && mc.getSingleplayerServer() == null
                        && mods.getModFileById("afterfall").getFile().getFileName().equals("afterfall-day.jar")
                        && mods.getModFileById("af_reach_day").getFile().getFileName().equals("observer.jar"),
                        "observer packaging");
                clientBound = true;
            }
            ArrivalHost.client(event);
            return;
        }
        check(System.nanoTime() - start < 480_000_000_000L, "armed timeout");
        check(mc.getSingleplayerServer() == world.getServer(), "client server changed");
        if (!done || mc.getOverlay() != null) return;
        check(mc.level != null && mc.player != null && mc.player.getUUID().equals(ownerId)
                && mc.level.dimension().equals(world.dimension()), "client identity");
        closing = true;
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        check(mc.getSingleplayerServer() == null, "disconnect");
        LogUtils.getLogger().info("AF_ARRIVAL CLOSED");
        mc.stop();
    }

    private static boolean onLane(BlockPos pos) {
        if (!lane.contains(pos)) return false;
        check(ArrivalHandoff.paved(world, pos), "lost pavement");
        return true;
    }

    private static String surface(BlockPos pos) {
        if (onLane(pos)) return "LANE";
        int dy = pos.getY() - anchor.getY();
        return dy < -1 ? "LOW" : dy > 1 ? "HIGH" : "BAND";
    }

    // Ignore other spawn sources. If the provider appears, require the ranked branch on both event stacks.
    private static boolean scheduled() {
        var calls = WALKER.walk(stack -> stack.filter(f -> switch (f.getClassName()) {
            case "dev.afterfall.DaylightAdmission", "dev.afterfall.DaylightChoice", "dev.afterfall.DaylightCycle" -> true;
            default -> false;
        }).map(f -> f.getClassName() + "." + f.getMethodName()).toList());
        if (calls.isEmpty()) return false;
        check(calls.equals(List.of("dev.afterfall.DaylightAdmission.admit", "dev.afterfall.DaylightChoice.finish",
                "dev.afterfall.DaylightCycle.offer", "dev.afterfall.DaylightCycle.tick")), "selector stack");
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        if (!HOSTED || done || !(event.getEntity() instanceof Zombie z) || !(z.level() instanceof ServerLevel)
                || unavailable || owner == null || !scheduled()) return;
        check(world == z.level() && before != null && boundary == world.getGameTime() && pending == null
                && z.getType() == EntityType.ZOMBIE && event.getSpawnType() == MobSpawnType.NATURAL
                && !seen.contains(z.getUUID()), "finalization");
        pending = z;
        identity = z.getUUID();
        candidate = z.blockPosition().immutable();
        // Cancelled initialization does not by itself veto insertion.
        flags = (event.isCanceled() ? 1 : 0) | (event.isSpawnCancelled() ? 2 : 0);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void joining(EntityJoinLevelEvent event) {
        if (!HOSTED || done || !(event.getLevel() instanceof ServerLevel) || !(event.getEntity() instanceof Zombie z)
                || unavailable || owner == null || !scheduled()) return;
        // A join callback can precede chunk promotion. No world reads here.
        check(event.getLevel() == world && z == pending && origin == null && !event.loadedFromDisk()
                && identity.equals(z.getUUID()), "join");
        origin = z.blockPosition().immutable();
        if (event.isCanceled()) flags |= 4;
    }

    private record Counts(int total, int sky) {
        boolean full() { return total >= 24 || sky >= 6; }
    }

    private static Counts counts(ServerPlayer player, Zombie admitted) {
        // 25 is an overflow sentinel. The provider never needs a larger count.
        var nearby = new ArrayList<Zombie>(25);
        world.getEntities(EntityTypeTest.forClass(Zombie.class), player.getBoundingBox().inflate(64, 32, 64),
                z -> z.isAlive(), nearby, 25);
        int sky = 0;
        for (var z : nearby) {
            check(world.hasChunkAt(z.blockPosition()), "unloaded census");
            if (world.canSeeSky(z.blockPosition())) sky++;
        }
        if (admitted != null) check(nearby.contains(admitted) && nearby.size() <= 24 && sky > 0 && sky <= 6, "cap");
        return new Counts(nearby.size(), sky);
    }

    // Observe before the ordinary scheduler and the frozen host's search step.
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void begin(ServerTickEvent.Post event) {
        if (!HOSTED || done || unavailable) return;
        var server = event.getServer();
        var level = server.overworld();
        var players = server.getPlayerList().getPlayers();
        if (owner == null) {
            if (players.isEmpty()) return;
            if (players.size() != 1) {
                unavailable = true;
                return;
            }
            bind(level, players.getFirst());
        }
        long now = level.getGameTime();
        boolean valid = level == world && players.size() == 1 && players.getFirst() == owner
                && before == null && pending == null && stationary()
                && ArrivalHandoff.session(level, owner) && (lastTick < 0 || now == lastTick + 1);
        if (first < 0 && (!valid || warmup >= MAX_HANDOFF)) {
            unavailable = true;
            return; // ArrivalHost still owns its no_site and incomplete paths.
        }
        check(valid, "continuity");
        lastTick = now;
        if (first < 0 || now < first) {
            check(++warmup <= MAX_WARMUP, "arm deadline");
        } else {
            check(now == first + frames, "observation clock");
            if (frames == 0) {
                // Keep the original first 900 ticks in BEGIN. Account separately for all later pre-window births.
                LogUtils.getLogger().info("AF_ARRIVAL WAIT ticks={} extra={}", warmup, extra);
                emit("BEGIN " + first + " " + lane.size() + " " + overlap + " " + early);
            }
        }
        if (now % 100 == 0) {
            boundary = now;
            before = counts(owner, null);
        }
    }

    // Re-evaluate the admitted body once. A partial path says nothing about other destinations.
    private static String route(Zombie z, BlockPos from) {
        var lo = new BlockPos(Math.min(from.getX(), anchor.getX()) - 6, Math.min(from.getY(), anchor.getY()) - 6,
                Math.min(from.getZ(), anchor.getZ()) - 6);
        var hi = new BlockPos(Math.max(from.getX(), anchor.getX()) + 6, Math.max(from.getY(), anchor.getY()) + 6,
                Math.max(from.getZ(), anchor.getZ()) + 6);
        for (int x = lo.getX() >> 4; x <= (hi.getX() >> 4); x++) {
            for (int zc = lo.getZ() >> 4; zc <= (hi.getZ() >> 4); zc++) {
                if (world.getChunkSource().getChunkNow(x, zc) == null) return "UNKNOWN";
            }
        }
        var region = new PathNavigationRegion(world, lo, hi);
        var nav = z.getNavigation();
        var original = nav.getPath();
        var target = z.getTarget();
        var path = new PathFinder(new WalkNodeEvaluator(), 160).findPath(region, z, Set.of(anchor), 72, 1, 1);
        check(nav.getPath() == original && z.getTarget() == target && z.blockPosition().equals(from), "route mutation");
        if (path == null || !path.canReach() || path.getNodeCount() < 2 || !path.getNodePos(0).equals(from)
                || path.getNodePos(path.getNodeCount() - 1).distManhattan(anchor) > 1) return "PARTIAL";
        for (int i = 0; i < path.getNodeCount(); i++) {
            var p = path.getNodePos(i);
            if (p.getX() < lo.getX() || p.getX() > hi.getX() || p.getY() < lo.getY() || p.getY() >= hi.getY()
                    || p.getZ() < lo.getZ() || p.getZ() > hi.getZ()) return "UNKNOWN";
            if (!region.getFluidState(p).isEmpty() || !region.getFluidState(p.above()).isEmpty()) return "PARTIAL";
        }
        return "DRY";
    }

    private static void resolve(long now) {
        check(now == boundary, "missed census");
        boolean live = pending != null && world.getEntity(identity) == pending;
        if (live) {
            check(candidate.equals(origin) && (flags & 6) == 0 && pending.isAlive() && pending.isAddedToLevel()
                    && world.getEntity(pending.getId()) == pending && pending.getUUID().equals(identity)
                    && pending.getSpawnType() == MobSpawnType.NATURAL && origin.equals(pending.blockPosition())
                    && seen.add(identity) && !before.full(), "admission");
        } else if (pending != null) {
            check(world.getEntity(identity) == null && !pending.isAddedToLevel(), "ambiguous insertion");
        }
        var after = counts(world.players().getFirst(), live ? pending : null);
        if (first >= 0 && now >= first) {
            check(ArrivalHandoff.verifyLane(world, owner, lane) == overlap, "lane changed");
        }
        if (first < 0 || now < first) {
            if (live) {
                if (warmup <= 900) early++;
                else extra++;
            }
        } else if (now > first + LAST) {
            if (live) tail++;
        } else {
            int i = (int) ((now - first) / 100);
            String state = pending == null ? (before.full() ? "FULL" : "QUIET")
                    : live ? "LIVE" : (flags & 6) != 0 ? "VETO" : origin == null ? "NO_JOIN" : "MISSING";
            String birth = "NONE", reach = "NONE";
            if (live) {
                double dx = origin.getX() + 0.5 - owner.getX(), dz = origin.getZ() + 0.5 - owner.getZ();
                double radiusSquared = dx * dx + dz * dz;
                check(radiusSquared >= 27 * 27 && radiusSquared <= 46 * 46
                        && world.hasChunkAt(origin) && world.isPositionEntityTicking(origin) && world.canSeeSky(origin)
                        && world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, origin).equals(origin)
                        && world.getBrightness(LightLayer.BLOCK, origin) == 0 && !world.isVillage(origin)
                        && !origin.closerToCenterThan(owner.position(), 24)
                        && Math.abs(origin.getY() - anchor.getY()) <= 12, "site");
                birth = surface(origin);
                reach = route(pending, origin);
                cohort[i] = new Trace(pending);
            }
            emit("SLOT " + i + " " + now + " " + before.total() + " " + before.sky() + " "
                    + after.total() + " " + after.sky() + " " + state + " " + flags + " " + birth + " " + reach);
        }
        before = null;
        pending = null;
        identity = null;
        candidate = origin = null;
        flags = 0;
    }

    private static final class Trace {
        final Zombie zombie;
        final UUID uuid;
        final int id;
        int age, streak, best, observed;
        boolean fire;

        Trace(Zombie z) {
            zombie = z;
            uuid = z.getUUID();
            id = z.getId();
            age = z.tickCount;
        }

        boolean watch() {
            var z = zombie;
            if (world.getEntity(uuid) != z || world.getEntity(id) != z || !z.isAlive()) {
                streak = 0;
                return false;
            }
            check(!((SunQuery) z).invokeIsSunSensitive(), "solar predicate");
            observed++;
            fire |= z.isOnFire() || z.getRemainingFireTicks() > 0;
            var at = z.blockPosition();
            boolean bright = !fire && age + 1 == z.tickCount && !z.isBaby() && !z.isPassenger()
                    && !z.isNoAi() && !z.isInvulnerable() && !z.fireImmune() && !z.hasEffect(MobEffects.FIRE_RESISTANCE)
                    && z.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && !z.isInWaterRainOrBubble() && !z.isInLava()
                    && z.getHealth() == z.getMaxHealth() && world.hasChunkAt(at) && world.canSeeSky(at)
                    && world.getMaxLocalRawBrightness(at) == 15 && world.getBrightness(LightLayer.SKY, at) == 15;
            age = z.tickCount;
            streak = bright ? streak + 1 : 0;
            best = Math.max(best, streak);
            return true;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void end(ServerTickEvent.Post event) {
        if (!HOSTED || done || unavailable || owner == null) return;
        long now = world.getGameTime();
        if (before != null) resolve(now);
        if (first < 0 || now < first) return;
        check(now == first + frames && lastTick == now, "sample clock");
        int active = 0, occupied = 0;
        for (int i = 0; i < SLOTS; i++) {
            var t = cohort[i];
            if (t == null || !t.watch()) continue;
            active |= 1 << i;
            if (frames % 20 == 0 && t.zombie.onGround()) {
                if (onLane(t.zombie.blockPosition())) occupied |= 1 << i;
            }
        }
        // The pinned checker expects two masks. Only the six selected street cells are in either mask.
        if (frames % 20 == 0) emit("AT " + frames + " " + active + " " + occupied + " " + occupied);
        if (++frames != END + 1) return;
        check(ArrivalHandoff.verifyLane(world, owner, lane) == overlap, "final lane");
        for (int i = 0; i < SLOTS; i++) {
            var t = cohort[i];
            if (t != null) emit("LIGHT " + i + " " + t.observed + " " + t.best + " " + (t.fire ? 1 : 0));
        }
        emit("END " + frames + " " + tail);
        done = true;
    }
}
