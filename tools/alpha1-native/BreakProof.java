package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.VanillaGameEvent;

/** Real block destruction in a disposable world. Only observe events, except for the explicit cancellation controls. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class BreakProof {
    private enum Result { CANCEL, START, MERGE, QUIET }
    private static LivingEntity expected;
    private static BlockPos block;
    private static Result result;
    private static int events, requests, starts, stopsAt410;
    private static boolean preplaced, originalExpiry;
    private static BlockPos ordinaryDestination;

    private static void check(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_BREAK ERROR " + result + " " + why);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void incoming(VanillaGameEvent event) {
        if (expected == null || event.getLevel() != expected.level()
                || !event.getVanillaEvent().equals(GameEvent.BLOCK_DESTROY)) return;
        check(event.getCause() == expected && block.equals(BlockPos.containing(event.getEventPosition()))
                && event.getContext().affectedState() != null && event.getContext().affectedState().is(Blocks.STONE),
                "wrong source, position or material");
        events++;
        if (result == Result.CANCEL) event.setCanceled(true);
    }

    private static void hit(ServerLevel level, LivingEntity actor, Zombie listener, BlockPos at,
            boolean rain, int walls, Result outcome) {
        result = outcome;
        block = at;
        check(level.isRainingAt(at) == rain && listener.onGround() && NativeHearing.source(actor)
                && NativeHearing.Cue.BREAK.blocks.get() == 16, "weather, eligibility or radius");
        var old = NativeHearing.search(listener);
        int prior = events;
        check((old != null) == (outcome == Result.MERGE), "stale route");
        if (preplaced && outcome == Result.MERGE) {
            check(level.getBlockState(at).is(Blocks.STONE), "missing preplaced neighbor");
        } else {
            check(level.setBlockAndUpdate(at, Blocks.STONE.defaultBlockState()), "place stone");
        }
        if (outcome == Result.MERGE) RouteTrace.change(preplaced ? "already_present" : "after_place");
        if (preplaced) {
            var point = at.getCenter();
            int obstacles = NativeHearing.obstacles(level, listener, point);
            int radius = NativeHearing.Cue.BREAK.blocks.get() - 4 * obstacles;
            check(!rain && obstacles == walls && listener.position().distanceToSqr(point) <= radius * radius,
                    "preplaced neighbor changed audible range");
        }
        expected = actor;
        try {
            check(level.destroyBlock(at, false, actor), "destroy stone");
        } finally {
            expected = null;
        }
        if (outcome != Result.CANCEL) requests++;
        if (outcome == Result.START) starts++;
        var route = NativeHearing.search(listener);
        int reports = NativeCheck.count(NativeHearing.Cue.BREAK);
        LogUtils.getLogger().info("AF_BREAK CASE actor={} rain={} walls={} distance={} result={} events={} reports={} routes={}",
                actor instanceof ServerPlayer ? "owner" : "soldier", rain, walls,
                listener.getBlockX() - at.getX(), outcome, events, reports, NativeCheck.routeCount());
        check(events == prior + 1 && reports == requests && NativeCheck.routeCount() == starts
                && NativeCheck.count(NativeHearing.Cue.GLASS) == 0, "duplicate or missing response");
        if (outcome == Result.START) {
            check(route != null && at.equals(BlockPos.containing(route.point())), "wrong fixed point");
            check(((Investigation) listener.getNavigation()).afterfall$owns(), "unclaimed new route");
            if (starts <= 5) RouteTrace.start(listener, starts);
        } else {
            check(route == old, "unexpected route or redirected listener");
            if (outcome == Result.MERGE) RouteTrace.change("after_break");
        }
    }

    private static void takeover(Zombie listener, BlockPos other) {
        var nav = listener.getNavigation();
        var original = nav.getPath();
        var search = NativeHearing.search(listener);
        check(search != null && original != null && search.path() == original, "missing initial investigation");
        ordinaryDestination = other == null ? original.getTarget() : other;
        check(other == null ? nav.moveTo(original, 1.0)
                : nav.moveTo(other.getX() + 0.5, other.getY(), other.getZ() + 0.5, 1.0), "ordinary command");
        check(!nav.isDone() && !((Investigation) nav).afterfall$owns()
                && (other == null ? original == nav.getPath() : !original.getTarget().equals(other))
                && ordinaryDestination.equals(nav.getPath().getTarget()), "command did not take ownership");
    }

    private static void verifyOrdinary(Zombie listener, boolean same) {
        var nav = listener.getNavigation();
        check(NativeHearing.search(listener) == null && !((Investigation) nav).afterfall$owns()
                && NativeCheck.expiryCount() == 5 && !nav.isDone() && ordinaryDestination.equals(nav.getPath().getTarget()),
                "ordinary route interrupted");
        LogUtils.getLogger().info("AF_BREAK ORDINARY same={} active=true expired={}", same, NativeCheck.expiryCount());
        nav.stop();
    }

    static boolean tick(int age, ServerLevel level, ServerPlayer owner, Responder soldier, Zombie listener, BlockPos base) {
        var outer = base.offset(1, 0, 0);
        var inner = base.offset(3, 0, 0);
        switch (age) {
            case 1 -> level.setWeatherParameters(6000, 0, false, false);
            case 10 -> hit(level, owner, listener, outer, false, 1, Result.CANCEL);
            case 15 -> hit(level, soldier, listener, outer, false, 1, Result.CANCEL);
            case 30 -> {
                hit(level, owner, listener, outer, false, 1, Result.START);
                hit(level, soldier, listener, outer.east(), false, 1, Result.MERGE);
            }
            case 100 -> hit(level, soldier, listener, outer, false, 1, Result.START);
            case 145, 205 -> {
                for (int y = 0; y < 3; y++) for (int z = -3; z <= 6; z++) {
                    level.setBlockAndUpdate(base.offset(6, y, z),
                            (age == 145 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
            case 170 -> hit(level, owner, listener, outer, false, 2, Result.QUIET);
            case 190 -> hit(level, soldier, listener, outer, false, 2, Result.QUIET);
            case 210 -> level.setWeatherParameters(0, 6000, true, false);
            case 270 -> hit(level, owner, listener, outer, true, 1, Result.QUIET);
            case 290 -> hit(level, soldier, listener, outer, true, 1, Result.QUIET);
            case 310 -> hit(level, soldier, listener, inner, true, 1, Result.START);
            case 380 -> hit(level, owner, listener, inner, true, 1, Result.START);
            case 410 -> {
                RouteTrace.summary("original", listener);
                check(events == 11 && requests == 9 && starts == 4, "original response totals");
                stopsAt410 = NativeCheck.expiryCount();
                // Preserve the exact verdict at the original deadline. Report it after the paired control.
                originalExpiry = stopsAt410 == 4 && NativeHearing.search(listener) == null
                        && listener.getNavigation().isDone();
                level.setWeatherParameters(6000, 0, false, false);
            }
            case 509 -> {
                // Lateral placement keeps the original one-wall geometry for both events.
                check(level.setBlockAndUpdate(outer.south(), Blocks.STONE.defaultBlockState()), "preplace second stone");
                preplaced = true;
            }
            case 510 -> {
                hit(level, owner, listener, outer, false, 1, Result.START);
                hit(level, soldier, listener, outer.south(), false, 1, Result.MERGE);
            }
            case 540 -> {
                RouteTrace.summary("preplaced", listener);
                check(originalExpiry, "original expiry totals at tick 410");
                check(events == 13 && requests == 11 && starts == 5 && NativeCheck.expiryCount() == stopsAt410 + 1
                        && NativeHearing.search(listener) == null && listener.getNavigation().isDone()
                        && RouteTrace.clean(), "preplaced expiry or ownership");
                preplaced = false;
            }
            case 580 -> {
                hit(level, owner, listener, outer, false, 1, Result.START);
                takeover(listener, null);
            }
            case 610 -> verifyOrdinary(listener, true);
            case 650 -> {
                hit(level, soldier, listener, outer, false, 1, Result.START);
                takeover(listener, base.offset(7, 0, 2));
            }
            case 680 -> {
                verifyOrdinary(listener, false);
                check(events == 15 && requests == 13 && starts == 7, "takeover response totals");
                return true;
            }
        }
        return false;
    }
}
