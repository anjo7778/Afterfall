package dev.afterfall;

import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;

/** Hosted identity trial for one release per fixed pair. A visible marker alone grants nothing. */
final class LaundryBinding {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DRILL_BIND"));
    private static final String ID = "TrialSection", LOWER = "ReleasedLower", UPPER = "ReleasedUpper";
    private static final BlockPos SWAP_BASE = LaundryPort.FEED.north(5), SWAP_TOP = SWAP_BASE.east(32);
    private static final BlockPos ORIGINAL = SWAP_BASE.east(16).above(12), LEGACY = ORIGINAL.south(9);
    private static final BlockPos[] PAIRS = {SWAP_BASE, SWAP_TOP, ORIGINAL, LEGACY};

    private static UUID stamp(ServerLevel level, BlockPos pos) {
        var be = level.getBlockEntity(pos);
        var id = UUID.randomUUID();
        be.getPersistentData().putUUID(ID, id);
        be.setChanged();
        return id;
    }

    private static void issue(ServerLevel level, BlockPos p) {
        var ledger = level.getBlockEntity(p.below());
        var data = ledger.getPersistentData();
        data.putUUID(LOWER, stamp(level, p));
        data.putUUID(UPPER, stamp(level, p.above()));
        ledger.setChanged();
    }

    static boolean bound(ServerLevel level, BlockPos p, BarrelBlockEntity ledger) {
        var a = level.getBlockEntity(p);
        var b = level.getBlockEntity(p.above());
        if (a == null || b == null || a.isRemoved() || b.isRemoved()) return false;
        var data = ledger.getPersistentData();
        return data.hasUUID(LOWER) && data.hasUUID(UPPER)
                && a.getPersistentData().hasUUID(ID) && b.getPersistentData().hasUUID(ID)
                && data.getUUID(LOWER).equals(a.getPersistentData().getUUID(ID))
                && data.getUUID(UPPER).equals(b.getPersistentData().getUUID(ID));
    }

    private static void replace(ServerLevel level, BlockPos pos) {
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos, WaterRig.state("create:fluid_tank"));
        stamp(level, pos);
    }

    private static void inspect(GameTestHelper h, BlockPos p, boolean valid) {
        var level = h.getLevel();
        var ledger = (BarrelBlockEntity) level.getBlockEntity(p.below());
        h.assertTrue(LaundrySelective.releasedPair(level, p) && bound(level, p, ledger) == valid,
                "Release witness mismatch " + p);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block"), release = phase.equals("release");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet, SWAP_BASE, SWAP_TOP, ORIGINAL, LEGACY}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
                LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
            }
            level.setBlockAndUpdate(LaundryMining.WITNESS, Blocks.BARREL.defaultBlockState());
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                if (x != 0 || z != 0) level.setBlockAndUpdate(ORIGINAL.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        h.runAtTickTime(100, () -> {
            if (seed) {
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                for (var p : new BlockPos[]{SWAP_BASE, SWAP_TOP, ORIGINAL}) {
                    issue(level, p);
                    inspect(h, p, true);
                }
                replace(level, SWAP_BASE);
                replace(level, SWAP_TOP.above());
            } else if (!release) {
                h.assertTrue(level.isEmptyBlock(ORIGINAL), "Expected prior salvage");
                level.setBlockAndUpdate(ORIGINAL.east(), Blocks.AIR.defaultBlockState());
                replace(level, ORIGINAL);
            }
            LaundryMining.audit(h, rig);
        });
        h.runAtTickTime(220, () -> {
            LaundrySelective.denied.clear();
            LaundrySelective.admitted = 0;
            for (var p : PAIRS) {
                inspect(h, p, p.equals(ORIGINAL) && (seed || release));
                if (seed && p.equals(ORIGINAL)) continue;
                level.setBlockAndUpdate(p.east(), Blocks.AIR.defaultBlockState());
                LaundryDrill.drill(h, p);
            }
        });
        h.runAtTickTime(940, () -> {
            var witness = (BarrelBlockEntity) level.getBlockEntity(LaundryMining.WITNESS);
            for (var p : PAIRS) {
                if (seed && p.equals(ORIGINAL)) continue;
                LaundryDrill.spinning(h, p);
                var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(p).inflate(2));
                if (release && p.equals(ORIGINAL)) {
                    h.assertTrue(level.isEmptyBlock(p) && drops.size() == 1 && witness.getItem(0).isEmpty(),
                            "Original not salvaged once");
                    witness.setItem(0, drops.getFirst().getItem().copy());
                    witness.setChanged();
                    drops.getFirst().discard();
                } else {
                    h.assertTrue(LaundrySelective.denied.contains(p) && drops.isEmpty(), "Stale authorization " + p);
                    inspect(h, p, false);
                }
            }
            h.assertTrue(LaundrySelective.admitted == (release ? 1 : 0), "Unexpected admission");
            h.assertTrue(seed ? witness.getItem(0).isEmpty() : ItemStack.matches(witness.getItem(0),
                    new ItemStack(WaterRig.state("create:fluid_tank").getBlock())), "Wrong recovery count");
            LaundryMining.audit(h, rig);
            LogUtils.getLogger().info("AF_BIND PASS {} denied={} admitted={} disputed=held", phase,
                    LaundrySelective.denied.size(), LaundrySelective.admitted);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
