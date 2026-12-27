package dev.afterfall.guard;

import com.mojang.logging.LogUtils;
import dev.afterfall.AfterfallConfig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Exercise the loaded listener through vanilla events, including when testing the packaged mod. */
@GameTestHolder("afterfall")
public final class CrowdHearingTest {
    private CrowdHearingTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 560)
    public static void simultaneousCrowd(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "disposable server only");
        if (ModList.get().isLoaded("zombieawareness")) {
            helper.succeed();
            return;
        }
        // Use the same placement batch as the chunk guard. Let the other hearing trial finish first.
        helper.runAfterDelay(500, () -> start(helper));
    }

    private static void start(GameTestHelper helper) {
        for (int x = 0; x <= 22; x++) {
            for (int z = 0; z <= 12; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
                if (x == 11 && z >= 2 && z <= 10) {
                    for (int y = 1; y <= 3; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
        var group = new ArrayList<Zombie>();
        // More than three full searches. Some eligible listeners must stay idle.
        for (int x = 4; x <= 8; x++) {
            for (int z = 4; z <= 8; z++) {
                Zombie mob = switch (z % 3) {
                    case 0 -> helper.spawn(EntityType.HUSK, x, 1, z);
                    case 1 -> helper.spawn(EntityType.ZOMBIE_VILLAGER, x, 1, z);
                    default -> helper.spawn(EntityType.ZOMBIE, x, 1, z);
                };
                mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
                mob.setPersistenceRequired();
                mob.setSilent(true);
                group.add(mob);
            }
        }
        helper.runAfterDelay(5, () -> compare(helper, group));
    }

    private static void compare(GameTestHelper helper, List<Zombie> group) {
        var level = helper.getLevel();
        var a = helper.absolutePos(new BlockPos(20, 1, 4));
        var b = helper.absolutePos(new BlockPos(20, 1, 9));
        var first = helper.makeMockPlayer(GameType.SURVIVAL);
        var second = helper.makeMockPlayer(GameType.SURVIVAL);
        first.moveTo(a.getX() + 0.5, a.getY(), a.getZ() + 0.5);
        second.moveTo(b.getX() + 0.5, b.getY(), b.getZ() + 0.5);
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = flag.get();
        try {
            helper.assertTrue(group.stream().allMatch(mob -> mob.onGround() && !mob.hasLineOfSight(first)
                    && !mob.hasLineOfSight(second)), "crowd must start grounded behind cover");
            count(helper, group, 0);
            flag.set(true);
            level.gameEvent(first, GameEvent.CONTAINER_CLOSE, a);
            count(helper, group, 8);
            level.gameEvent(first, GameEvent.CONTAINER_CLOSE, a);
            count(helper, group, 8);
            level.gameEvent(second, GameEvent.CONTAINER_CLOSE, b);
            count(helper, group, 16);
            // A larger radius at the first position is admissible even in the same tick.
            level.gameEvent(first, GameEvent.EXPLODE, a);
            count(helper, group, 24);
            level.gameEvent(first, GameEvent.EXPLODE, a);
            count(helper, group, 24);
            LogUtils.getLogger().info("AF_CROWD listeners=25 paths=8,8,16,24,24 targets=0");
        } finally {
            flag.set(previous);
            group.forEach(Zombie::discard);
        }
        helper.succeed();
    }

    private static void count(GameTestHelper helper, List<Zombie> group, int expected) {
        long active = group.stream().filter(mob -> !mob.getNavigation().isDone()).count();
        helper.assertTrue(active == expected, "expected " + expected + " paths, got " + active);
        helper.assertTrue(group.stream().allMatch(mob -> mob.isAlive() && mob.getTarget() == null),
                "a sound must not directly assign a combat target");
    }
}
