package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A loaded husk becomes live during the candidate's join. Never query or load chunks in the listener. */
@GameTestHolder(Afterfall.MOD_ID)
public final class PopulationJoin {
    private PopulationJoin() {}

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void limitsAtJoin(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer && world.players().isEmpty(),
                "empty isolated GameTest world required");
        var at = h.absolutePos(new BlockPos(4, 70, 1));
        world.setBlockAndUpdate(at.below(), Blocks.STONE.defaultBlockState());
        for (int i = 0; i < 26; i++) {
            var pos = slot(at, i);
            world.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            if (i < 20) world.setBlockAndUpdate(pos.above(3), Blocks.STONE.defaultBlockState());
        }
        h.runAfterDelay(10, () -> {
            h.assertTrue(world.canSeeSky(at), "candidate must be exposed");
            run(h, at, false, 0, 6, true);
            run(h, at, false, 20, 4, true);
            run(h, at, true, 0, 6, false);
            run(h, at, true, 20, 4, false);
            run(h, at, true, 18, 5, true);
            LogUtils.getLogger().info("AF_POP PASS controls=7,25 corrected=6,24 exact=6/24");
            h.succeed();
        });
    }

    private static BlockPos slot(BlockPos at, int i) {
        return at.offset(i % 5 - 2, 0, 1 + i / 5);
    }

    private static void run(GameTestHelper h, BlockPos at, boolean patched, int covered, int sky,
                            boolean shouldKeep) {
        var world = h.getLevel();
        var observer = new AABB(at.west(30));
        var area = observer.inflate(64, 32, 64);
        var others = new ArrayList<Zombie>();
        var candidate = EntityType.ZOMBIE.create(world);
        h.assertTrue(candidate != null && world.getEntitiesOfClass(Zombie.class, area).isEmpty(),
                "unexpected population before case");
        candidate.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        var before = new BeforeAdmission(world, observer);
        var after = new DaylightAdmission(world, observer);
        try {
            for (int i = 0; i < covered + sky; i++) {
                var pos = slot(at, i < covered ? i : 20 + i - covered);
                var mob = EntityType.HUSK.create(world);
                h.assertTrue(mob != null && world.canSeeSky(pos) == (i >= covered), "wrong sky exposure");
                mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
                mob.setNoAi(true);
                h.assertTrue(world.addFreshEntity(mob), "neighbor setup");
                others.add(mob);
            }
            var returning = others.getLast();
            // All steps run within one tick. The last neighbor stays registered while ineligible.
            returning.setHealth(0);
            h.assertTrue(!returning.isAlive() && world.getEntity(returning.getUUID()) == returning
                    && before.available() && after.available(), "last place was not available");
            int[] callbacks = new int[2];
            Consumer<FinalizeSpawnEvent> start = event -> {
                if (event.getEntity() == candidate) {
                    h.assertTrue(event.getSpawnType() == MobSpawnType.NATURAL && !returning.isAlive()
                            && ++callbacks[0] == 1, "wrong finalization order");
                }
            };
            Consumer<EntityJoinLevelEvent> join = event -> {
                if (event.getEntity() == candidate) {
                    h.assertTrue(!event.loadedFromDisk() && callbacks[0] == 1 && ++callbacks[1] == 1,
                            "wrong join order");
                    returning.setHealth(returning.getMaxHealth());
                }
            };
            NeoForge.EVENT_BUS.addListener(FinalizeSpawnEvent.class, start);
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
            boolean kept;
            try {
                kept = patched ? after.admit(candidate) : before.admit(candidate);
            } finally {
                NeoForge.EVENT_BUS.unregister(join);
                NeoForge.EVENT_BUS.unregister(start);
            }
            var live = world.getEntitiesOfClass(Zombie.class, area, Zombie::isAlive);
            long exposed = live.stream().filter(z -> world.canSeeSky(z.blockPosition())).count();
            LogUtils.getLogger().info("AF_POP patched={} live={} sky={} kept={}", patched, live.size(), exposed, kept);
            h.assertTrue(callbacks[1] == 1 && kept == shouldKeep && candidate.isRemoved() != kept
                    && world.getEntity(candidate.getUUID()) == (kept ? candidate : null)
                    && world.getEntity(candidate.getId()) == (kept ? candidate : null), "wrong candidate identity");
            h.assertTrue(live.size() == covered + sky + (kept ? 1 : 0) && exposed == sky + (kept ? 1 : 0)
                    && live.containsAll(others), "unrelated zombie lost or population mismatch");
            for (var mob : others) {
                h.assertTrue(mob.isAlive() && world.getEntity(mob.getUUID()) == mob, "neighbor replaced");
            }
            returning.discard();
            if (kept) candidate.discard();
            h.assertTrue(!(patched ? after.available() : before.available()), "join reopened the spent cycle");
        } finally {
            if (!candidate.isRemoved()) candidate.discard();
            for (var other : others) if (!other.isRemoved()) other.discard();
        }
    }
}
