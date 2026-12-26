package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Identical client-free assay for both profiles. No link to either candidate JAR at compile time. */
@GameTestHolder(Afterfall.MOD_ID)
public final class SingleNoiseProbe {
    private SingleNoiseProbe() {}

    @SuppressWarnings("removal")
    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 640)
    public static void oneChestClosure(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "disposable GameTest only");
        boolean external = ModList.get().isLoaded("zombieawareness");
        String profile = external ? "awareness" : "fallback";
        helper.assertTrue(profile.equals(System.getProperty("afterfall.singleProfile"))
                && ModList.get().isLoaded("coroutil") == external, "incorrect classpath");
        for (int x = 0; x <= 22; x++) {
            for (int z = 0; z <= 12; z++) {
                for (int y = 0; y <= 4; y++) {
                    boolean solid = y == 0 || y == 4 || x == 0 || x == 22 || z == 0 || z == 12
                            || (x == 11 && z >= 3 && z <= 9);
                    helper.setBlock(new BlockPos(x, y, z), solid ? Blocks.STONE : Blocks.AIR);
                }
            }
        }
        BlockPos point = helper.absolutePos(new BlockPos(19, 1, 6));
        // Creative listener for the sound hook. Detached Survival source for the game event.
        // Neither becomes a combat target or is moved after the silent interval begins.
        var listener = helper.makeMockServerPlayerInLevel();
        listener.setGameMode(GameType.CREATIVE);
        listener.moveTo(point.getX() + 1.5, point.getY(), point.getZ() + 0.5);
        var source = helper.makeMockPlayer(GameType.SURVIVAL);
        source.moveTo(point.getX() + 0.5, point.getY(), point.getZ() + 0.5);
        var group = new ArrayList<Mob>();
        for (int z : new int[]{4, 5, 7, 8}) group.add(helper.spawn(EntityType.ZOMBIE, 3, 1, z));
        var skeleton = helper.spawn(EntityType.SKELETON, 3, 1, 6);
        group.add(skeleton);
        for (var mob : group) {
            mob.setPersistenceRequired();
            mob.setSilent(true);
            mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
            helper.assertTrue(!mob.hasLineOfSight(source), "unobstructed noise source");
        }
        var approaches = new HashSet<Mob>();
        var arrivals = new HashSet<Mob>();
        long[] times = new long[2];
        helper.runAfterDelay(1, () -> times[0] = System.nanoTime());
        for (int t = 10; t <= 600; t += 10) {
            final int tick = t;
            helper.runAfterDelay(t, () -> {
                for (var mob : group) {
                    helper.assertTrue(mob.isAlive() && mob.getTarget() == null, "mob died or entered combat");
                    double distance = mob.position().distanceToSqr(point.getCenter());
                    if (distance < 144) approaches.add(mob);
                    if (distance < 25) arrivals.add(mob);
                }
                if (tick == 100) {
                    times[1] = System.nanoTime();
                    helper.assertTrue(approaches.isEmpty() && group.stream().allMatch(m -> m.getNavigation().isDone()),
                            "movement during quiet control");
                    var area = new AABB(point).inflate(2);
                    java.util.function.Predicate<Entity> scent = entity -> BuiltInRegistries.ENTITY_TYPE
                            .getKey(entity.getType()).toString().equals("zombieawareness:scent");
                    helper.assertTrue(level.getEntitiesOfClass(Entity.class, area, scent).isEmpty(), "pre-existing marker");
                    var flag = AfterfallConfig.ALPHA1_OUTBREAK;
                    boolean previous = flag.get();
                    try {
                        flag.set(true);
                        // One close has both a vibration and audible sound. Sample before pathfinding can tick.
                        level.gameEvent(source, GameEvent.CONTAINER_CLOSE, point);
                        long routes = group.stream().filter(m -> !m.getNavigation().isDone()).count();
                        level.playSound(null, point, SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 1, 1);
                        int markers = level.getEntitiesOfClass(Entity.class, area, scent).size();
                        LogUtils.getLogger().info("AF_SINGLE profile={} quiet=100 paths={} markers={}", profile, routes, markers);
                        helper.assertTrue(routes == (external ? 0 : 4), "unexpected immediate paths " + routes);
                        helper.assertTrue(markers == (external ? 1 : 0), "unexpected sound markers " + markers);
                    } finally {
                        flag.set(previous);
                    }
                }
                if (tick == 600) {
                    long elapsed = System.nanoTime() - times[1];
                    boolean excluded = !approaches.contains(skeleton);
                    long count = arrivals.stream().filter(m -> m.getType() == EntityType.ZOMBIE).count();
                    LogUtils.getLogger().info("AF_SINGLE end profile={} arrivals={}/4 approaches={} skeletonExcluded={} quietNsPerTick={} postNsPerTick={}",
                            profile, count, approaches.size(), excluded, (times[1] - times[0]) / 99, elapsed / 500);
                    group.forEach(Mob::discard);
                    listener.discard();
                    helper.assertTrue(excluded, "skeleton approached");
                    // A single external marker can be ignored by individual zombies. Log that outcome as evidence.
                    if (!external) helper.assertTrue(count >= 2, "fallback did not lead zombies around the wall");
                    helper.succeed();
                }
            });
        }
    }
}
