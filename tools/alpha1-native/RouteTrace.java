package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.pathfinder.Path;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Observe navigation on either side of the hearing tick. Never create, replace or stop a path. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RouteTrace {
    private static Zombie subject;
    private static NativeHearing.Search initial;
    private static int number, stoppedBefore, closed;
    private static boolean beforeActive, beforeDone, beforeOwned, independent, overdue, replanned, queued;
    private static Path beforePath, lastPath;

    private static String tag(Path path) {
        return path == null ? "none" : Integer.toHexString(System.identityHashCode(path));
    }

    private static void print(String phase) {
        var nav = subject.getNavigation();
        var path = nav.getPath();
        var current = NativeHearing.search(subject);
        LogUtils.getLogger().info("AF_TRACE route={} phase={} now={} until={} initial={} path={} same={} " +
                        "wanted={} destination={} active={} done={} busy={} stops={} owned={} pending={}",
                number, phase, subject.level().getGameTime(), initial.until(), tag(initial.path()), tag(path),
                initial.path() == path, net.minecraft.core.BlockPos.containing(initial.point()),
                path == null ? "-" : path.getTarget(), current == initial, nav.isDone(),
                subject.getTarget() != null, NativeCheck.expiryCount(),
                ((Investigation) nav).afterfall$owns(), ((Investigation) nav).afterfall$pending());
    }

    static void start(Zombie mob, int routes) {
        if (subject != null) throw new IllegalStateException("AF_BREAK ERROR overlapping trace");
        subject = mob;
        number = routes;
        initial = NativeHearing.search(mob);
        lastPath = initial.path();
        print("begin");
    }

    static void change(String phase) {
        if (subject != null) print(phase);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void before(EntityTickEvent.Post event) {
        if (event.getEntity() != subject) return;
        var nav = subject.getNavigation();
        stoppedBefore = NativeCheck.expiryCount();
        beforeActive = NativeHearing.search(subject) == initial;
        beforePath = nav.getPath();
        beforeDone = nav.isDone();
        beforeOwned = ((Investigation) nav).afterfall$owns();
        if (beforeActive && beforeOwned) {
            if (beforePath != initial.path()) replanned = true;
            if (((Investigation) nav).afterfall$pending()) queued = true;
        }
        if (beforePath != lastPath) print("navigation_changed");
        lastPath = beforePath;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void after(EntityTickEvent.Post event) {
        if (event.getEntity() != subject) return;
        var nav = subject.getNavigation();
        boolean stopped = NativeCheck.expiryCount() != stoppedBefore;
        boolean released = beforeActive && NativeHearing.search(subject) != initial;
        if (released || stopped) {
            String why = stopped ? "explicit_stop" : beforeDone ? "finished"
                    : beforePath != initial.path() ? "replacement" : "other_release";
            print(why);
            if (released) closed++;
        }
        if (beforeActive && !beforeOwned && !beforeDone
                && (stopped || nav.getPath() != beforePath || nav.isDone())) independent = true;
        long now = subject.level().getGameTime();
        if (now == initial.until()) print("deadline");
        // Only the five isolated searches use this observer. No other goal can claim the listener here.
        if (now >= initial.until() && (NativeHearing.search(subject) != null || !nav.isDone()
                || ((Investigation) nav).afterfall$pending() || ((Investigation) nav).afterfall$owns())) overdue = true;
        if (now >= initial.until() + 5) {
            print("window_end");
            subject = null;
            initial = null;
            beforePath = lastPath = null;
        }
    }

    static void summary(String label, Zombie listener) {
        LogUtils.getLogger().info("AF_TRACE END mode={} routes={} stops={} closed={} active={} done={} " +
                        "path={} stoppedReplacement={} overdue={} replanned={} queued={}",
                label, NativeCheck.routeCount(), NativeCheck.expiryCount(), closed,
                NativeHearing.search(listener) != null, listener.getNavigation().isDone(),
                tag(listener.getNavigation().getPath()), independent, overdue, replanned, queued);
    }

    static boolean clean() {
        return subject == null && !independent && !overdue && replanned && queued && closed == 5;
    }
}
