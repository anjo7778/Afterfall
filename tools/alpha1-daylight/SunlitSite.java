package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Separates vanilla placement, mob initialization and actual admission. No natural spawn cycle. */
@GameTestHolder("afterfall")
@EventBusSubscriber(modid = "afterfall")
public final class SunlitSite {
    private enum Mode { ALLOW, SKIP_INIT, DENY, BOTH, REJECT_JOIN, BLOCKED, FILL }

    private static Zombie subject;
    private static Mode mode;
    private static int events;
    private static Zombie arrival;
    private static DaylightAdmission active;

    @SubscribeEvent
    public static void onJoin(EntityJoinLevelEvent event) {
        if (subject != null && event.getEntity() == subject && mode == Mode.REJECT_JOIN) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onSpawn(FinalizeSpawnEvent event) {
        if (subject == null || event.getEntity() != subject) return;
        if (event.getSpawnType() != MobSpawnType.NATURAL) throw new IllegalStateException("Wrong reason");
        events++;
        if (active.available()) throw new IllegalStateException("Reservation open during finalization");
        if (mode == Mode.FILL && !event.getLevel().addFreshEntity(arrival)) {
            throw new IllegalStateException("Failed to fill last place");
        }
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
        var at = h.absolutePos(new BlockPos(4, 70, 4));
        var floor = at.below();
        world.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        world.setBlockAndUpdate(floor.east(), Blocks.STONE_SLAB.defaultBlockState());
        for (int i = 0; i < 24; i++) {
            var pos = site(at, i);
            world.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            if (i < 19) world.setBlockAndUpdate(pos.above(3), Blocks.STONE.defaultBlockState());
        }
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
            exercise(h, at);
            LogUtils.getLogger().info("AF_SUN_SITE veto=2 joinVeto=1 skip=1 sunny=2 skyCap=6 totalCap=24 callbackFull=1");
            h.succeed();
        });
    }

    private static BlockPos site(BlockPos origin, int index) {
        return origin.offset(index % 6 - 3, 0, 1 + index / 6);
    }

    private static Zombie place(ServerLevel world, BlockPos pos) {
        var mob = EntityType.HUSK.create(world);
        mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        mob.setNoAi(true);
        return mob;
    }

    private static void exercise(GameTestHelper h, BlockPos at) {
        var world = h.getLevel();
        var observer = new AABB(at.west(30));
        var neighbors = new Zombie[24];
        try {
            // Both explicit vetoes and a late join cancellation allow a different attempt.
            var cycle = new DaylightAdmission(world, observer);
            check(h, at, cycle, Mode.DENY);
            check(h, at, cycle, Mode.BOTH);
            check(h, at, cycle, Mode.REJECT_JOIN);
            check(h, at, cycle, Mode.SKIP_INIT).discard();
            check(h, at, cycle, Mode.BLOCKED);

            // Six visible with plenty of space under the total cap.
            for (int i = 19; i < 24; i++) {
                var pos = site(at, i);
                neighbors[i] = place(world, pos);
                h.assertTrue(world.canSeeSky(pos) && world.addFreshEntity(neighbors[i]), "open neighbor");
            }
            var sixth = check(h, at, new DaylightAdmission(world, observer), Mode.ALLOW);
            check(h, at.west(), new DaylightAdmission(world, observer), Mode.BLOCKED);
            sixth.discard();
            neighbors[23].discard();

            // Nineteen covered and four exposed. The next admission fills only the total cap.
            for (int i = 0; i < 19; i++) {
                var pos = site(at, i);
                neighbors[i] = place(world, pos);
                h.assertTrue(!world.canSeeSky(pos) && world.addFreshEntity(neighbors[i]), "covered neighbor");
            }
            var last = check(h, at, new DaylightAdmission(world, observer), Mode.ALLOW);
            check(h, at.west(), new DaylightAdmission(world, observer), Mode.BLOCKED);
            last.discard();

            // A finalization listener admits a different entity into the last space.
            arrival = place(world, site(at, 23));
            check(h, at, new DaylightAdmission(world, observer), Mode.FILL);
            h.assertTrue(world.getEntity(arrival.getUUID()) == arrival, "lost listener admission");
        } finally {
            if (arrival != null) arrival.discard();
            arrival = null;
            for (var mob : neighbors) if (mob != null) mob.discard();
        }
    }

    private static Zombie check(GameTestHelper h, BlockPos at, DaylightAdmission cycle, Mode choice) {
        var world = h.getLevel();
        var mob = EntityType.ZOMBIE.create(world);
        h.assertTrue(mob != null && mob.getSpawnType() == null, "expected uninitialized zombie");
        mob.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        h.assertTrue(mob.checkSpawnObstruction(world) && world.noCollision(mob), "obstructed site");
        mode = choice;
        subject = mob;
        active = cycle;
        events = 0;
        try {
            h.assertTrue(cycle.available() == (choice != Mode.BLOCKED), "wrong initial gate " + choice);
            boolean joined = cycle.admit(mob);
            LogUtils.getLogger().info("AF_SUN_CASE mode={} events={} reason={} joined={}",
                    choice, events, mob.getSpawnType(), joined);
            boolean skip = choice == Mode.SKIP_INIT || choice == Mode.BOTH || choice == Mode.BLOCKED;
            boolean expected = choice == Mode.ALLOW || choice == Mode.SKIP_INIT;
            h.assertTrue(events == (choice == Mode.BLOCKED ? 0 : 1), "event count " + choice);
            h.assertTrue(mob.getSpawnType() == (skip ? null : MobSpawnType.NATURAL), "reason " + choice);
            h.assertTrue(joined == expected && world.getEntity(mob.getUUID()) == (joined ? mob : null)
                    && world.getEntity(mob.getId()) == (joined ? mob : null), "admission " + choice);
            return mob;
        } finally {
            subject = null;
            active = null;
        }
    }
}
