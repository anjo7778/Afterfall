package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Zombie;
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
    public static void investigateThenPursue(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated hearing trial only");
        if (ModList.get().isLoaded("zombieawareness")) {
            helper.succeed();
            return;
        }
        // The civilian test in this placement batch first checks that its room is quiet.
        helper.runAfterDelay(30, () -> start(helper));
    }

    @SuppressWarnings("removal")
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
        var level = helper.getLevel();
        var point = helper.absolutePos(new BlockPos(19, 1, 6));
        var player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(point.getX() + 0.5, point.getY(), point.getZ() + 0.5);
        var group = new ArrayList<Zombie>();
        for (int z : new int[] {4, 6, 8}) {
            var zombie = helper.spawn(EntityType.ZOMBIE, 3, 1, z);
            zombie.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
            zombie.setPersistenceRequired();
            helper.assertTrue(!zombie.hasLineOfSight(player), "open sight before sound");
            group.add(zombie);
        }
        // Ground navigation cannot start until the spawned mobs have landed.
        helper.runAfterDelay(5, () -> investigate(helper, player, point, group));
    }

    private static void investigate(GameTestHelper helper, ServerPlayer player,
                                    BlockPos point, ArrayList<Zombie> group) {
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
        } finally {
            flag.set(old);
        }
        // Remove the player from combat until the group has independently rounded the wall.
        player.setGameMode(GameType.CREATIVE);
        var arrivals = new HashSet<Zombie>();
        for (int tick = 5; tick <= 395; tick += 5) {
            int elapsed = tick;
            helper.runAfterDelay(tick, () -> {
                for (Zombie zombie : group) {
                    if (zombie.position().distanceToSqr(point.getCenter()) <= 25) arrivals.add(zombie);
                }
                if (arrivals.size() >= 2 && player.isCreative()) {
                    helper.assertTrue(group.stream().allMatch(z -> z.getTarget() == null), "unexpected combat");
                    player.setGameMode(GameType.SURVIVAL);
                    player.moveTo(point.getX() + 1.5, point.getY(), point.getZ() + 0.5);
                }
                if (group.stream().anyMatch(z -> z.getTarget() == player && z.hasLineOfSight(player)
                        && z.distanceToSqr(player) < 9)) {
                    LogUtils.getLogger().info("AF_HEARING arrivals={} visible pursuit at tick={}", arrivals.size(), elapsed);
                    group.forEach(Zombie::discard);
                    player.discard();
                    helper.succeed();
                } else if (elapsed == 395) {
                    group.forEach(Zombie::discard);
                    player.discard();
                    helper.fail("no visual pursuit, arrivals=" + arrivals.size());
                }
            });
        }
    }
}
