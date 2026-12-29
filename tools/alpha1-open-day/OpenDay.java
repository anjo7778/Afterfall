package dev.afreach;

import com.mojang.logging.LogUtils;
import dev.afterfall.AfterfallConfig;
import dev.afterfall.DaylightCycle;
import dev.afreach.mixin.SunQuery;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One ordinary scheduler and a passive observer in a fresh, open, integrated world. */
@Mod("af_reach_day")
@EventBusSubscriber(modid = "af_reach_day", value = Dist.CLIENT)
public final class OpenDay {
    private enum Phase { TITLE, OPEN, WATCH, QUIT, DONE }
    private static volatile Phase phase = Phase.TITLE;
    private static final long START = System.nanoTime();
    private static final long SEED = 7246L;
    private static final StackWalker WALKER = StackWalker.getInstance();
    // Ten opportunities with a full 210-tick follow-up, plus the two intervening boundaries.
    private static final int END = 9 * 100 + 210;
    private static final Set<UUID> seen = new HashSet<>();
    private static final Trace[] cohort = new Trace[12];
    private static ServerLevel world;
    private static ServerPlayer owner;
    private static BlockPos home, spawn, candidate, origin;
    private static double x, z;
    private static long first = -1, last = -1, boundary = -1;
    private static int flags, frames, slots;
    private static Counts before;
    private static Zombie pending;
    private static UUID identity;

    private static void emit(String row) {
        LogUtils.getLogger().info("AF_OPEN {}", row);
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_OPEN ERROR " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        check(System.nanoTime() - START < 480_000_000_000L, "deadline");
        if (mc.getOverlay() != null) return;
        if (phase == Phase.TITLE && mc.screen instanceof TitleScreen title) {
            check("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT")) && mc.level == null
                    && mc.getSingleplayerServer() == null && System.getProperty("afterfall.preferReachableDaylight") == null
                    && ModList.get().getModFileById("afterfall").getFile().getFileName().equals("afterfall-day.jar")
                    && ModList.get().getModFileById("af_reach_day").getFile().getFileName().equals("observer.jar"),
                    "package");
            var settings = new LevelSettings("OpenDay", GameType.CREATIVE, false, Difficulty.NORMAL, false,
                    new GameRules(), WorldDataConfiguration.DEFAULT);
            phase = Phase.OPEN;
            mc.createWorldOpenFlows().createFreshLevel("OpenDay", settings, new WorldOptions(SEED, true, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), title);
        } else if (phase == Phase.QUIT && mc.level != null) {
            check(mc.getSingleplayerServer() == world.getServer() && mc.player != null
                    && mc.player.getUUID().equals(owner.getUUID()), "client owner");
            phase = Phase.DONE;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            check(mc.getSingleplayerServer() == null, "disconnect");
            emit("CLOSED");
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void opened(ServerStartedEvent event) {
        check(phase == Phase.OPEN && world == null && !event.getServer().isDedicatedServer(), "second world");
        world = event.getServer().overworld();
        phase = Phase.WATCH;
    }

    // A NATURAL reason by itself is insufficient. Require the real selector and admission on both event stacks.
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
        if (phase != Phase.WATCH || !(event.getEntity() instanceof Zombie z) || !(z.level() instanceof ServerLevel)
                || owner == null || !scheduled()) return;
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
        if (phase != Phase.WATCH || !(event.getLevel() instanceof ServerLevel) || !(event.getEntity() instanceof Zombie z)
                || owner == null) return;
        check(!seen.contains(z.getUUID()), "rejoin");
        if (!scheduled()) return;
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

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void begin(ServerTickEvent.Post event) {
        if (phase != Phase.WATCH) return;
        var server = event.getServer();
        var players = server.getPlayerList().getPlayers();
        if (owner == null && players.isEmpty()) return;
        check(server.isSingleplayer() && !server.isPublished() && server.overworld() == world
                && players.size() == 1 && world.players().size() == 1 && world.getSeed() == SEED
                && world.getForcedChunks().isEmpty() && world.getDifficulty() == Difficulty.NORMAL
                && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)
                && world.isDay() && !world.isRaining(), "session");
        if (owner == null) {
            owner = players.getFirst();
            home = owner.blockPosition().immutable();
            spawn = world.getSharedSpawnPos().immutable();
            x = owner.getX();
            z = owner.getZ();
            emit("READY");
        }
        check(players.getFirst() == owner && world.players().getFirst() == owner && owner.isAlive()
                && owner.serverLevel() == world && server.isSingleplayerOwner(owner.getGameProfile())
                && owner.gameMode.getGameModeForPlayer() == GameType.CREATIVE
                && owner.blockPosition().equals(home) && spawn.equals(world.getSharedSpawnPos())
                && x == owner.getX() && z == owner.getZ(), "owner");
        check(AfterfallConfig.SPEC.isLoaded() && DaylightCycle.enabled(world)
                && AfterfallConfig.SPEC.getValues().get("preferReachableDaylight")
                instanceof ModConfigSpec.BooleanValue pref && pref.get(), "settings");
        long now = world.getGameTime();
        check(before == null && pending == null && (first < 0 || now == last + 1), "continuity");
        last = now;
        if (now % 100 != 0 || owner.tickCount < 20) return;
        if (first < 0) first = now;
        check(slots < cohort.length && now == first + slots * 100L, "cadence");
        before = counts(owner, null);
        boundary = now;
    }

    private static void resolve(long now) {
        check(boundary == now, "boundary");
        boolean live = pending != null && world.getEntity(identity) == pending;
        var after = counts(owner, live ? pending : null);
        String status;
        if (pending == null) {
            // No finalization gives no per-column reason. Never replay the selector or read its RNG.
            status = before.total() >= 24 ? "TOTAL_CAP" : before.sky() >= 6 ? "SKY_CAP" : "NO_FINALIST";
        } else if (!live) {
            check(!before.full() && world.getEntity(identity) == null && !pending.isAddedToLevel(), "ambiguous");
            status = (flags & 2) != 0 ? "SPAWN_VETO" : (flags & 4) != 0 ? "JOIN_VETO"
                    : origin == null ? "NO_JOIN" : "NOT_ADDED";
        } else {
            check(!before.full() && (flags & 6) == 0 && candidate.equals(origin)
                    && pending.isAlive() && pending.isAddedToLevel() && pending.getUUID().equals(identity)
                    && world.getEntity(pending.getId()) == pending && pending.blockPosition().equals(origin)
                    && pending.getSpawnType() == MobSpawnType.NATURAL && seen.add(identity), "identity");
            double dx = origin.getX() + 0.5 - x, dz = origin.getZ() + 0.5 - z;
            double radius2 = dx * dx + dz * dz;
            check(radius2 >= 27 * 27 && radius2 <= 46 * 46 && world.hasChunkAt(origin)
                    && world.isPositionEntityTicking(origin) && world.canSeeSky(origin)
                    && world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, origin).equals(origin)
                    && world.getBrightness(LightLayer.BLOCK, origin) == 0 && !world.isVillage(origin)
                    && !origin.closerToCenterThan(owner.position(), 24)
                    && Math.abs(origin.getY() - owner.getY()) <= 12, "open origin");
            cohort[slots] = new Trace(pending);
            status = "LIVE";
        }
        emit("SLOT " + slots + " " + now + " " + before.total() + " " + before.sky() + " "
                + after.total() + " " + after.sky() + " " + status + " " + flags);
        slots++;
        pending = null;
        candidate = origin = null;
        identity = null;
        before = null;
        flags = 0;
    }

    // One row per live admission. Missing bodies or tick gaps cannot contribute to a streak.
    private static final class Trace {
        final Zombie mob;
        final UUID id;
        final int number;
        final boolean adult, bare;
        int age, streak, best, intervals, lost, unsuitable, shaded, gaps;
        boolean burned, sensitive;

        Trace(Zombie mob) {
            this.mob = mob;
            id = mob.getUUID();
            number = mob.getId();
            adult = !mob.isBaby() && !mob.isPassenger();
            bare = mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
            age = mob.tickCount;
            inspect();
        }

        void inspect() {
            burned |= mob.isOnFire() || mob.getRemainingFireTicks() > 0;
            sensitive |= ((SunQuery) mob).invokeIsSunSensitive();
        }

        void sample() {
            intervals++;
            if (world.getEntity(id) != mob || world.getEntity(number) != mob || !id.equals(mob.getUUID())
                    || !mob.isAlive() || !mob.isAddedToLevel()) {
                lost++;
            } else {
                inspect();
                boolean advanced = mob.tickCount == age + 1;
                age = mob.tickCount;
                var pos = mob.blockPosition();
                if (!advanced) gaps++;
                else if (!adult || !bare || mob.isBaby() || mob.isPassenger() || mob.isNoAi()
                        || mob.isInvulnerable() || mob.fireImmune() || mob.hasEffect(MobEffects.FIRE_RESISTANCE)
                        || !mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty() || mob.isInWaterRainOrBubble()
                        || mob.isInLava() || mob.getHealth() != mob.getMaxHealth() || burned || sensitive) unsuitable++;
                else if (!world.hasChunkAt(pos) || !world.canSeeSky(pos)
                        || world.getMaxLocalRawBrightness(pos) != 15 || world.getBrightness(LightLayer.SKY, pos) != 15) shaded++;
                else {
                    best = Math.max(best, ++streak);
                    return;
                }
            }
            streak = 0;
        }

        void report(int i) {
            emit("LIGHT " + i + " " + intervals + " " + (adult ? 1 : 0) + " " + (bare ? 1 : 0)
                    + " " + best + " " + (burned ? 1 : 0) + " " + (sensitive ? 1 : 0)
                    + " " + lost + " " + gaps + " " + unsuitable + " " + shaded);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void end(ServerTickEvent.Post event) {
        if (phase != Phase.WATCH || first < 0) return;
        long now = world.getGameTime();
        check(now == first + frames && now == last, "clock");
        // Process existing bodies first so admission itself cannot count as an elapsed tick.
        for (var trace : cohort) if (trace != null) trace.sample();
        if (before != null) resolve(now);
        if (++frames != END + 1) return;
        check(slots == cohort.length, "samples");
        for (int i = 0; i < slots; i++) if (cohort[i] != null) cohort[i].report(i);
        emit("END " + frames + " " + seen.size());
        phase = Phase.QUIT;
    }
}
