package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A known street, stepped descent and isolated deck. No city, player or automatic scheduler here. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ReachControls {
    @PrefixGameTestTemplate(false)
    @GameTest(template = "hearing", timeoutTicks = 100)
    public static void roofCapacity(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer && world.players().isEmpty()
                && !AfterfallConfig.ALPHA1_OUTBREAK.get(), "isolated default-off test required");
        var zero = h.absolutePos(BlockPos.ZERO).above(44);
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) {
            var base = zero.offset(x, 0, z);
            h.assertTrue(world.hasChunkAt(base), "unloaded platform");
            world.setBlockAndUpdate(base, Blocks.STONE.defaultBlockState());
            if (x >= 17 && x <= 19 && (Math.abs(z - 2) <= 1 || Math.abs(z - 10) <= 1)) {
                world.setBlockAndUpdate(base.above(9), Blocks.STONE.defaultBlockState());
            }
            if (x >= 8 && x <= 16 && Math.abs(z - 10) <= 1) {
                for (int y = 1; y <= x - 7; y++) world.setBlockAndUpdate(base.above(y), Blocks.STONE.defaultBlockState());
            }
        }
        h.runAfterDelay(12, () -> examine(h, zero));
    }

    private static void examine(GameTestHelper h, BlockPos zero) {
        var world = h.getLevel();
        var street = zero.offset(18, 1, 6);
        var stair = zero.offset(18, 10, 10);
        var roof = zero.offset(18, 10, 2);
        var target = zero.offset(2, 1, 6);
        var lo = zero.below(5);
        var hi = zero.offset(22, 16, 12);
        // Model the existing observer AABB at the same height as the street, 30 blocks west.
        var observer = new AABB(street.west(30));
        var area = observer.inflate(64, 32, 64);
        h.assertTrue(world.getEntitiesOfClass(Zombie.class, area).isEmpty(), "unexpected neighbors");
        if (Boolean.getBoolean("afterfall.choiceControls")) {
            PreferenceControl.run(h, zero, target, street, stair, roof);
            return;
        }
        var flat = candidate(h, street);
        var stairs = candidate(h, stair);
        var isolated = candidate(h, roof);
        var a = ReachSearch.measure("flat", world, flat, lo, hi, target, Set.of(target));
        var b = ReachSearch.measure("stairs", world, stairs, lo, hi, target, Set.of(target));
        var c = ReachSearch.measure("isolated", world, isolated, lo, hi, target, Set.of(target));
        h.assertTrue(a.direct() && b.direct() && a.outcome() == ReachSearch.Outcome.TARGET
                && b.outcome() == ReachSearch.Outcome.TARGET && !c.direct()
                && c.outcome() == ReachSearch.Outcome.CLOSED && c.minY() == roof.getY()
                && c.visits() == 9, "walking controls failed");

        var neighbors = new ArrayList<Zombie>();
        try {
            for (int i = 0; i < 5; i++) {
                var z = candidate(h, zero.offset(2 + i, 1, 2));
                h.assertTrue(world.addFreshEntity(z), "missing population control");
                neighbors.add(z);
            }
            var admission = new DaylightAdmission(world, observer);
            h.assertTrue(admission.available() && admission.admit(isolated)
                    && isolated.isAlive() && isolated.getSpawnType() == MobSpawnType.NATURAL
                    && world.getEntity(isolated.getUUID()) == isolated, "expected final roof admission");
            var next = new DaylightAdmission(world, observer);
            var local = world.getEntitiesOfClass(Zombie.class, area, Zombie::isAlive);
            h.assertTrue(!next.available() && !next.admit(flat) && !flat.isAddedToLevel()
                    && local.size() == 6 && local.stream().allMatch(z -> world.canSeeSky(z.blockPosition())),
                    "sixth exposed place was not binding");
            LogUtils.getLogger().info("AF_REACH CAP isolatedKept=true exposed=6 streetDenied=true");
            isolated.discard();
            h.assertTrue(!admission.available() && new DaylightAdmission(world, observer).available(),
                    "slot did not reopen on the next independent cycle");
            LogUtils.getLogger().info("AF_REACH PASS controls=3 capacity=6");
            h.succeed();
        } finally {
            if (isolated.isAddedToLevel()) isolated.discard();
            neighbors.forEach(Zombie::discard);
        }
    }

    static Zombie candidate(GameTestHelper h, BlockPos at) {
        var w = h.getLevel();
        var z = EntityType.ZOMBIE.create(w);
        h.assertTrue(z != null && w.canSeeSky(at) && w.getBrightness(LightLayer.BLOCK, at) == 0
                && w.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at).equals(at)
                && w.getBlockState(at.below()).isValidSpawn(w, at.below(), EntityType.ZOMBIE)
                && w.getFluidState(at).isEmpty() && w.getFluidState(at.above()).isEmpty(), "bad top");
        z.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, 0, 0);
        z.setOnGround(true);
        h.assertTrue(w.noCollision(z) && z.checkSpawnObstruction(w), "obstruction");
        return z;
    }
}
