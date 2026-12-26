package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class NoiseGameTest {
    private NoiseGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 480)
    public static void investigateBehindCover(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated hearing trial only");
        if (ModList.get().isLoaded("zombieawareness")) {
            helper.succeed();
            return;
        }
        // The civilian test in this placement batch first checks that its room is quiet.
        helper.runAfterDelay(30, () -> start(helper));
    }

    private static void start(GameTestHelper helper) {
        for (int x = 0; x <= 22; x++) {
            for (int z = 0; z <= 12; z++) {
                for (int y = 0; y <= 4; y++) {
                    boolean wall = x == 11 && z >= 3 && z <= 9;
                    if (wall || y == 0 || y == 4 || x == 0 || x == 22 || z == 0 || z == 12) {
                        helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                    }
                }
            }
        }
        var point = helper.absolutePos(new BlockPos(19, 1, 6));
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.moveTo(point.getX() + 0.5, point.getY(), point.getZ() + 0.5);
        var group = new ArrayList<Zombie>();
        for (int z : new int[] {4, 6, 8}) {
            var zombie = helper.spawn(EntityType.ZOMBIE, 3, 1, z);
            zombie.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
            zombie.setPersistenceRequired();
            helper.assertTrue(!zombie.hasLineOfSight(player), "open sight before sound");
            group.add(zombie);
        }
        // A second listener is too close to investigate the first noise. It must still
        // react to a different player closing a container across the wall in the same tick.
        var other = helper.spawn(EntityType.HUSK, 19, 1, 6);
        other.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
        other.setPersistenceRequired();
        // Ground navigation cannot start until the spawned mobs have landed.
        helper.runAfterDelay(5, () -> investigate(helper, player, point, group, other));
    }

    private static void investigate(GameTestHelper helper, Player player,
                                    BlockPos point, ArrayList<Zombie> group, Zombie other) {
        var level = helper.getLevel();
        helper.assertTrue(group.stream().allMatch(Zombie::onGround), "zombies have not landed");
        helper.assertTrue(!player.isCreative() && !player.isSpectator(), "mock is not in Survival");
        helper.assertTrue(group.stream().allMatch(z -> z.getTarget() == null), "target acquired through cover");
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean old = flag.get();
        try {
            flag.set(false);
            level.gameEvent(player, GameEvent.CONTAINER_CLOSE, point);
            helper.assertTrue(group.stream().allMatch(z -> z.getNavigation().isDone()), "disabled hearing");
            flag.set(true);
            level.gameEvent(player, GameEvent.STEP, point);
            helper.assertTrue(group.stream().allMatch(z -> z.getNavigation().isDone()), "walking alerted zombies");
            level.gameEvent(player, GameEvent.CONTAINER_CLOSE, point);
            LogUtils.getLogger().info("AF_HEARING source={} first={} path={} active={}", point,
                    group.getFirst().position(), group.getFirst().getNavigation().getPath(), flag.get());
            long routes = group.stream().filter(z -> !z.getNavigation().isDone()).count();
            helper.assertTrue(routes == 3 && group.stream().allMatch(z -> z.getTarget() == null),
                    "expected three investigations without a combat target, got " + routes);
            helper.assertTrue(ZombieHearing.investigate(level, point.getCenter(), 18) == 0, "duplicate search");
            helper.assertTrue(other.onGround() && other.getNavigation().isDone(), "nearby listener moved too early");
            var second = helper.makeMockPlayer(GameType.SURVIVAL);
            var opposite = helper.absolutePos(new BlockPos(3, 1, 6));
            second.moveTo(opposite.getX() + 0.5, opposite.getY(), opposite.getZ() + 0.5);
            level.gameEvent(second, GameEvent.CONTAINER_CLOSE, opposite);
            helper.assertTrue(!other.getNavigation().isDone() && other.getTarget() == null,
                    "first player muted the second player's noise across the wall");
            LogUtils.getLogger().info("AF_HEARING simultaneous sources=2 paths=4");
        } finally {
            other.discard();
            flag.set(old);
        }
        // A detached player can produce sound but is not in the targeting list.
        // The separate client check verifies pursuit of a connected Survival player.
        helper.succeedWhen(() -> {
            long arrivals = group.stream().filter(z -> z.position().distanceToSqr(point.getCenter()) <= 25
                    && z.hasLineOfSight(player)).count();
            helper.assertTrue(arrivals >= 2, "did not round the wall, arrivals=" + arrivals);
            helper.assertTrue(group.stream().allMatch(z -> z.getTarget() == null), "unexpected combat");
            LogUtils.getLogger().info("AF_HEARING arrivals={} without a target", arrivals);
            group.forEach(Zombie::discard);
        });
    }
}
