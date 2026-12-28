package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the real search and route cooldowns independently of any weapon or event bridge. */
@GameTestHolder(Afterfall.MOD_ID)
public final class BurstWindowGameTest {
    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 1050)
    public static void lateListenerNeedsAnotherReport(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server required");
        // Leave the shared level window clear of the earlier noise and crowd tests.
        h.runAfterDelay(900, () -> {
            for (int x = 1; x <= 20; x++) for (int z = 1; z <= 11; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
            var first = h.spawnWithNoFreeWill(EntityType.HUSK, 4, 1, 4);
            h.runAfterDelay(8, () -> reports(h, first));
        });
    }

    private static void reports(GameTestHelper h, Zombie first) {
        var level = h.getLevel();
        var point = h.absolutePos(new BlockPos(14, 1, 6)).getCenter();
        long start = level.getGameTime();
        h.assertTrue(first.onGround() && first.getNavigation().isDone()
                && ZombieHearing.investigate(level, point, 16) == 1
                && !first.getNavigation().isDone(), "initial route missing");
        first.getNavigation().stop();
        var late = h.spawnWithNoFreeWill(EntityType.HUSK, 4, 1, 8);
        // A report at age four is coalesced, even though the second listener is now eligible.
        h.runAfterDelay(4, () -> check(h, start, 4, first, late, 16, null));
        h.runAfterDelay(5, () -> check(h, start, 5, first, late, 16, late));
        h.runAfterDelay(59, () -> check(h, start, 59, first, late, 16, null));
        // A larger radius admits this search even though the preceding search is one tick old.
        h.runAfterDelay(60, () -> check(h, start, 60, first, late, 17, first));
        h.runAfterDelay(65, () -> {
            check(h, start, 65, first, late, 17, late);
            first.discard();
            late.discard();
            LogUtils.getLogger().info("AF_BURST_WINDOW PASS first=0,60 late=5,65 silent=4,59 replay=0");
            h.succeed();
        });
    }

    private static void check(GameTestHelper h, long start, int age, Zombie first, Zombie late,
                              int range, Zombie expected) {
        var level = h.getLevel();
        var point = h.absolutePos(new BlockPos(14, 1, 6)).getCenter();
        h.assertTrue(level.getGameTime() == start + age && idle(first) && idle(late),
                "unexpected timing or deferred route at " + age);
        int count = ZombieHearing.investigate(level, point, range);
        h.assertTrue(count == (expected == null ? 0 : 1)
                && first.getNavigation().isDone() == (expected != first)
                && late.getNavigation().isDone() == (expected != late), "incorrect listener at " + age);
        if (expected != null) expected.getNavigation().stop();
    }

    private static boolean idle(Zombie mob) {
        return mob.isAlive() && mob.onGround() && !mob.isNoAi()
                && mob.getTarget() == null && mob.getNavigation().isDone();
    }
}
