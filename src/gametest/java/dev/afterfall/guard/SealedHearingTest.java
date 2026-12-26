package dev.afterfall.guard;

import com.mojang.logging.LogUtils;
import dev.afterfall.AfterfallConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Check the same idle listener with a sealed divider and then an offset opening. */
@GameTestHolder("afterfall")
public final class SealedHearingTest {
    private static final int OBSERVE = 120;

    private SealedHearingTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 3450)
    public static void sprintAcrossSealedWall(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "disposable server only");
        if (ModList.get().isLoaded("zombieawareness")) {
            helper.succeed();
            return;
        }
        // Stay in the guarded placement batch, after the last shelter trial and its villagers.
        helper.runAfterDelay(3020, () -> prepare(helper));
    }

    private static void prepare(GameTestHelper helper) {
        for (int x = 0; x <= 22; x++) {
            for (int z = 0; z <= 12; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
                if (x == 0 || x == 11 || x == 22 || z == 0 || z == 12) {
                    for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        var source = helper.absolutePos(new BlockPos(16, 1, 6));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(source.getX() + 0.5, source.getY(), source.getZ() + 0.5);
        var mob = helper.spawn(EntityType.HUSK, 7, 1, 6);
        mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
        mob.setPersistenceRequired();
        var doorway = helper.absolutePos(new BlockPos(11, 1, 4));
        boolean[] crossed = {false};
        helper.startSequence()
                .thenExecuteAfter(5, () -> signal(helper, player, mob, false))
                .thenExecuteFor(OBSERVE, () -> {
                    helper.assertTrue(mob.isAlive() && mob.getTarget() == null, "lost listener or assigned target");
                    helper.assertTrue(mob.getBlockX() < doorway.getX() && !mob.hasLineOfSight(player),
                            "crossed sealed wall");
                })
                .thenExecute(() -> {
                    helper.assertTrue(mob.getBlockX() == doorway.getX() - 1 && mob.getNavigation().isDone(),
                            "partial route did not stop at wall " + mob.position());
                    open(helper);
                    signal(helper, player, mob, true);
                })
                .thenExecuteFor(OBSERVE, () -> {
                    helper.assertTrue(mob.isAlive() && mob.getTarget() == null, "lost listener or assigned target");
                    if (mob.getBlockX() == doorway.getX()) {
                        helper.assertTrue(mob.getBlockZ() == doorway.getZ(), "crossed outside opening");
                        crossed[0] = true;
                    }
                })
                .thenExecute(() -> {
                    helper.assertTrue(crossed[0] && mob.hasLineOfSight(player) && mob.distanceToSqr(player) <= 4,
                            "did not reach source through opening " + mob.position());
                    LogUtils.getLogger().info("AF_SEALED walk=0 sprint=partial blockedTicks={} reopened=arrived targets=0",
                            OBSERVE);
                    mob.discard();
                })
                .thenSucceed();
    }

    private static void open(GameTestHelper helper) {
        for (int z = 1; z <= 11; z++) {
            for (int y = 1; y <= 3; y++) {
                var pos = helper.absolutePos(new BlockPos(11, y, z));
                helper.assertTrue(helper.getLevel().getBlockState(pos).is(Blocks.STONE), "damaged divider");
            }
        }
        helper.setBlock(new BlockPos(11, 1, 4), Blocks.AIR);
        helper.setBlock(new BlockPos(11, 2, 4), Blocks.AIR);
    }

    private static void signal(GameTestHelper helper, Player player, Husk mob, boolean reachable) {
        var nav = mob.getNavigation();
        helper.assertTrue(mob.onGround() && nav.isDone() && !mob.hasLineOfSight(player)
                && mob.getTarget() == null, "expected an idle, hidden listener");
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = flag.get();
        try {
            flag.set(true);
            player.setSprinting(false);
            helper.getLevel().gameEvent(player, GameEvent.STEP, player.blockPosition());
            helper.assertTrue(nav.isDone(), "ordinary step started a route");
            player.setSprinting(true);
            helper.getLevel().gameEvent(player, GameEvent.STEP, player.blockPosition());
            var path = nav.getPath();
            helper.assertTrue(!nav.isDone() && path != null && path.canReach() == reachable
                    && mob.getTarget() == null, "wrong sprint response, reachable=" + reachable);
        } finally {
            player.setSprinting(false);
            flag.set(previous);
        }
    }
}
