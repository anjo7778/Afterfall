package dev.afterfall.daycheck;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Separates vanilla placement, mob initialization and actual admission. No natural spawn cycle. */
@GameTestHolder("afterfall")
@EventBusSubscriber(modid = "afterfall")
public final class SunlitSite {
    private enum Mode { DIRECT, ALLOW, SKIP_INIT, DENY, BOTH }

    private static Zombie subject;
    private static Mode mode;
    private static int events;

    @SubscribeEvent
    public static void onSpawn(FinalizeSpawnEvent event) {
        if (subject == null || event.getEntity() != subject) return;
        if (event.getSpawnType() != MobSpawnType.NATURAL) throw new IllegalStateException("Wrong reason");
        events++;
        if (mode == Mode.DENY || mode == Mode.BOTH) event.setSpawnCancelled(true);
        if (mode == Mode.SKIP_INIT || mode == Mode.BOTH) event.setCanceled(true);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void openSky(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer && world.players().isEmpty()
                && world.getDifficulty() != Difficulty.PEACEFUL, "requires isolated non-peaceful server");
        world.setDayTime(6000);
        var at = h.absolutePos(new BlockPos(4, 18, 4));
        var floor = at.below();
        world.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        world.setBlockAndUpdate(floor.east(), Blocks.STONE_SLAB.defaultBlockState());
        h.runAfterDelay(10, () -> {
            h.assertTrue(world.isDay() && world.canSeeSky(at) && world.getMaxLocalRawBrightness(at) == 15
                    && world.getBrightness(LightLayer.BLOCK, at) == 0 && world.getFluidState(at).isEmpty()
                    && !world.isVillage(at) && world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at).equals(at),
                    "expected dry open surface without block light");
            h.assertTrue(world.getBlockState(floor).isValidSpawn(world, floor, EntityType.ZOMBIE)
                    && !world.getBlockState(floor.east()).isValidSpawn(world, floor.east(), EntityType.ZOMBIE),
                    "full stone and bottom slab must differ");
            h.assertTrue(!SpawnPlacements.checkSpawnRules(EntityType.ZOMBIE, world, MobSpawnType.NATURAL, at,
                    world.getRandom()), "vanilla allowed a full-sky noon zombie");
            for (Mode choice : Mode.values()) check(h, at, choice);
            LogUtils.getLogger().info("AF_SUN_SITE vanilla=false direct=1 directEvents=0 hookEvents=4 admitted=2 vetoed=2");
            h.succeed();
        });
    }

    private static void check(GameTestHelper h, BlockPos at, Mode choice) {
        var world = h.getLevel();
        var mob = EntityType.ZOMBIE.create(world);
        h.assertTrue(mob != null && mob.getSpawnType() == null, "expected uninitialized zombie");
        mob.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        h.assertTrue(mob.checkSpawnObstruction(world) && world.noCollision(mob), "obstructed site");
        mode = choice;
        subject = mob;
        events = 0;
        try {
            var difficulty = world.getCurrentDifficultyAt(at);
            if (choice == Mode.DIRECT) {
                mob.finalizeSpawn(world, difficulty, MobSpawnType.NATURAL, null);
            } else {
                EventHooks.finalizeMobSpawn(mob, world, difficulty, MobSpawnType.NATURAL, null);
            }
            boolean joined = world.addFreshEntity(mob);
            LogUtils.getLogger().info("AF_SUN_CASE mode={} events={} reason={} joined={}",
                    choice, events, mob.getSpawnType(), joined);
            boolean skip = choice == Mode.SKIP_INIT || choice == Mode.BOTH;
            boolean deny = choice == Mode.DENY || choice == Mode.BOTH;
            h.assertTrue(events == (choice == Mode.DIRECT ? 0 : 1), "event count " + choice);
            h.assertTrue(mob.getSpawnType() == (skip ? null : MobSpawnType.NATURAL), "reason " + choice);
            h.assertTrue(joined != deny && world.getEntity(mob.getUUID()) == (joined ? mob : null)
                    && world.getEntity(mob.getId()) == (joined ? mob : null), "admission " + choice);
        } finally {
            subject = null;
            mob.discard();
        }
    }
}
