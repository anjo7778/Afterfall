package dev.afterfall;

import com.corosus.zombieawareness.ZombieAwareness;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class HearingGameTest {
    private HearingGameTest() {}

    @SuppressWarnings("removal")
    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", batch = "afterfall_hearing", timeoutTicks = 920)
    public static void chestBehindCover(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "Run this trial in runGameTestServer only");
        // Read through the mod API after config normalization, before spawning anything.
        var enhanced = ZombieAwareness.instance().getEnhancedMobs();
        LogUtils.getLogger().info("AF_HEARING effective mob list={}", enhanced);
        helper.assertTrue(Set.copyOf(enhanced).equals(Set.of("minecraft:zombie", "minecraft:husk",
                "minecraft:zombie_villager")), "unexpected effective enhancedMobs list");
        // Opaque roof, empty floor, and a short wall with two routes around it.
        for (int x = 0; x <= 22; x++) {
            for (int z = 0; z <= 12; z++) {
                for (int y = 0; y <= 4; y++) {
                    boolean stone = y == 0 || y == 4 || x == 0 || x == 22 || z == 0 || z == 12
                            || (x == 11 && z >= 3 && z <= 9);
                    helper.setBlock(new BlockPos(x, y, z), stone ? Blocks.STONE : Blocks.AIR);
                }
            }
        }
        BlockPos source = helper.absolutePos(new BlockPos(19, 1, 6));
        var observer = helper.makeMockServerPlayerInLevel();
        observer.setGameMode(GameType.CREATIVE);
        observer.moveTo(source.getX() + 1.5, source.getY(), source.getZ() + 0.5);
        helper.assertTrue(level.players().contains(observer), "sound has no nearby listener");
        var group = new ArrayList<Mob>();
        for (int i = 0; i < 5; i++) {
            Mob mob = i == 4 ? helper.spawn(EntityType.SKELETON, 3, 1, 6)
                    : helper.spawn(EntityType.ZOMBIE, 3, 1, new int[]{4, 5, 7, 8}[i]);
            mob.setPersistenceRequired();
            mob.setSilent(true);
            // Disable random strolls, leaving targeting, pathfinding and mod hooks intact.
            mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
            helper.assertTrue(!mob.hasLineOfSight(observer), "cover does not block line of sight");
            group.add(mob);
        }
        for (Mob mob : group) {
            helper.assertTrue(ZombieAwareness.canProcessEntity(mob) == (mob.getType() == EntityType.ZOMBIE),
                    "mob enablement differs from effective config");
        }
        var arrivals = new HashSet<Mob>();
        var departures = new HashSet<Mob>();
        for (int t = 10; t <= 850; t += 10) {
            final int tick = t;
            helper.runAfterDelay(t, () -> {
                sample(helper, group, source, departures, arrivals);
                if (tick == 100) {
                    LogUtils.getLogger().info("AF_HEARING quiet ticks=100 moved={} arrived={}",
                            departures.size(), arrivals.size());
                    helper.assertTrue(departures.isEmpty(), "mobs moved toward source during silent control");
                }
                if (tick >= 100 && tick <= 700 && (tick - 100) % 120 == 0) {
                    level.playSound(null, source, SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 1, 1);
                    int markers = level.getEntitiesOfClass(net.minecraft.world.entity.Entity.class,
                            new AABB(source).inflate(2), entity -> BuiltInRegistries.ENTITY_TYPE
                                    .getKey(entity.getType()).toString().equals("zombieawareness:scent")).size();
                    LogUtils.getLogger().info("AF_HEARING tick={} markers={} moved={} arrived={}",
                            tick, markers, departures.size(), arrivals.size());
                }
                if (tick == 850) {
                    long zombies = arrivals.stream().filter(m -> m.getType() == EntityType.ZOMBIE).count();
                    LogUtils.getLogger().info("AF_HEARING end zombie_arrivals={}/4 skeleton_arrived={}",
                            zombies, arrivals.contains(group.get(4)));
                    group.forEach(Mob::discard);
                    observer.discard();
                    helper.assertTrue(zombies >= 2, "fewer than two zombies reached the sound");
                    helper.assertTrue(!departures.contains(group.get(4)), "excluded skeleton approached the sound");
                    helper.succeed();
                }
            });
        }
    }

    private static void sample(GameTestHelper helper, List<Mob> group, BlockPos source,
                               Set<Mob> departures, Set<Mob> arrivals) {
        for (Mob mob : group) {
            helper.assertTrue(mob.isAlive() && mob.getTarget() == null, "death or combat invalidated trial");
            double squared = mob.position().distanceToSqr(source.getCenter());
            if (squared < 12 * 12) departures.add(mob);
            if (squared < 5 * 5) arrivals.add(mob);
        }
    }
}
