package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.function.BooleanSupplier;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.npc.Villager;

/** Observe two native three-round volleys through the existing NPC post audit. */
final class BurstCheck {
    static final int LOADED = 8;
    private final GameTestHelper h;
    private final Villager gunner;
    private final Responder medic;
    private final Husk early, late;
    private BooleanSupplier unchanged;
    private long firstTick, volleyTick;
    private int verified;

    BurstCheck(GameTestHelper h, Villager gunner, Responder medic, Husk early, Husk late) {
        this.h = h;
        this.gunner = gunner;
        this.medic = medic;
        this.early = early;
        this.late = late;
    }

    void start() {
        var level = h.getLevel();
        var data = RegionalOutbreak.get(level);
        var district = medic.district();
        var before = data.report(level.getSeed(), district);
        unchanged = () -> before.equals(data.report(level.getSeed(), district));
        h.assertTrue(!early.hasLineOfSight(gunner) && !late.hasLineOfSight(gunner)
                && !late.isNoAi(), "burst lane not obstructed");
        // Both settle on the floor. The second becomes eligible only after the first search.
        late.setNoAi(true);
    }

    void observe(long tick, int posts, int triggers, int cycles, int paid, int joins, int admitted, int rounds) {
        if (posts == 1) firstTick = volleyTick = tick;
        if (posts == 4) {
            h.assertTrue(tick - firstTick >= 5, "second burst inside the first window");
            volleyTick = tick;
        }
        LogUtils.getLogger().info("AF_BURST round={} age={} triggers={} cycles={} paid={} admitted={} rounds={} requests={}/{} searches={}/{} routes={} staff={}",
                posts, tick - firstTick, triggers, cycles, paid, admitted, rounds, NpcShot.requests,
                ShotListener.staffRequests, NpcShot.searches, ShotListener.staffSearches,
                ShotListener.paths, ShotListener.alerted);
        h.assertTrue(posts == verified + 1 && posts <= 6 && triggers == (posts + 2) / 3
                && tick - volleyTick < 5 && tick - firstTick < 60, "unexpected native burst cadence");
        counts(posts, cycles, paid, joins, admitted, rounds);
        if (posts == 1 || posts == 4) {
            var routed = posts == 1 ? early : late;
            var path = routed.getNavigation().getPath();
            h.assertTrue(path != null && path.canReach() && !routed.getNavigation().isDone()
                    && path.getTarget().equals(gunner.blockPosition()), "wrong listener or destination");
            // Stop each verified path so any replay or reroute is observable.
            routed.getNavigation().stop();
        }
        if (posts == 1) {
            h.assertTrue(late.isNoAi() && late.getNavigation().isDone(), "late husk heard the first round");
            late.setNoAi(false);
        }
        idle();
        verified++;
    }

    void checkGap(int expected, int posts, int cycles, int paid, int joins, int admitted, int distinct, int rounds) {
        h.assertTrue(expected == posts && verified == posts && distinct == posts && unchanged.getAsBoolean(),
                "missing round, duplicate projectile or changed supplies");
        counts(posts, cycles, paid, joins, admitted, rounds);
        idle();
        LogUtils.getLogger().info("AF_BURST gap={} {}", expected, ShotListener.audit.summary());
    }

    private void counts(int posts, int cycles, int paid, int joins, int admitted, int rounds) {
        int windows = (posts + 2) / 3;
        h.assertTrue(cycles == posts && paid == posts && joins == posts && admitted == posts
                && rounds == LOADED - posts && ShotListener.audit.matches(posts, posts,
                NpcShot.requests, ShotListener.staffRequests, admitted, posts), "round accounting mismatch");
        h.assertTrue(NpcShot.searches == windows && ShotListener.staffSearches == windows
                && ShotListener.paths == windows && ShotListener.alerted == windows
                && medic.onDuty() && medic.alerted() == (posts > 0), "burst response mismatch");
    }

    private void idle() {
        h.assertTrue(still(early) && still(late) && !early.isNoAi() && late.isNoAi() == (NpcShot.requests == 0),
                "unexpected movement, target or listener eligibility");
    }

    private static boolean still(Husk husk) {
        return husk.isAlive() && husk.onGround() && !husk.isPassenger()
                && husk.getTarget() == null && husk.getNavigation().isDone();
    }

    void discard() {
        early.discard();
        late.discard();
        medic.discard();
    }
}
