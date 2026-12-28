package dev.afterfall;

import java.util.HashSet;
import java.util.Set;

import com.mojang.logging.LogUtils;
import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.api.contraption.BlockMovementChecks.CheckResult;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.bearing.BearingContraption;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;

/** Only a glued, approved pair may leave its recorded origin. Native rules can still veto it. */
final class LaundryPair {
    static final boolean ENABLED = "true".equals(System.getenv("AF_PAIR"));
    private static final BlockPos WET = LaundryPort.FEED.north(5), HELD = WET.east(16), LOOSE = WET.east(32);
    private static final BlockPos SOURCE = HELD.south(9).above(12), TARGET = SOURCE.east(4);
    static final String ORIGIN = "ApprovedBearingOrigin";
    private static final Set<BlockPos> checked = new HashSet<>();

    static BarrelBlockEntity ledger(ServerLevel level, BlockPos p) {
        return (BarrelBlockEntity) level.getBlockEntity(p.below());
    }

    static void register() {
        BlockMovementChecks.registerMovementAllowedCheck((state, world, p) -> {
            if (!state.is(WaterRig.state("create:fluid_tank").getBlock())) return CheckResult.PASS;
            if (!(world instanceof ServerLevel level) || !level.hasChunkAt(p)) return CheckResult.FAIL;
            checked.add(p.immutable());
            var base = level.getBlockState(p.below()).is(state.getBlock()) ? p.below() : p;
            if (LaundrySelective.releasedPair(level, base) && SuperGlueEntity.isGlued(level, base, Direction.UP, null)) {
                var record = ledger(level, base);
                var data = record.getPersistentData();
                if (data.contains(ORIGIN) && data.getLong(ORIGIN) == base.asLong()
                        && LaundryBinding.bound(level, base, record)
                        && (!LaundryReplay.ENABLED || LaundryReplay.valid(level, base))) return CheckResult.PASS;
            }
            return CheckResult.FAIL;
        });
    }

    static void glue(GameTestHelper h, BlockPos from, BlockPos to) {
        var level = h.getLevel();
        h.assertTrue(level.addFreshEntity(new SuperGlueEntity(level, new AABB(from).minmax(new AABB(to)))),
                "Glue not spawned");
    }

    static void blocked(GameTestHelper h, BlockPos p) {
        for (var part : new BlockPos[]{p, p.above()}) {
            checked.clear();
            try {
                new BearingContraption(false, Direction.EAST).assemble(h.getLevel(), part.west());
                h.assertTrue(false, "Missing assembly veto " + part);
            } catch (AssemblyException expected) {
                h.assertTrue(checked.contains(part), "Unrelated assembly failure");
            }
        }
    }

    private static void support(GameTestHelper h) {
        var level = h.getLevel();
        var support = WET.west();
        h.assertTrue(SuperGlueEntity.isGlued(level, support, Direction.EAST, null), "Support not attached");
        checked.clear();
        var bearing = new BearingContraption(false, Direction.EAST);
        try {
            h.assertTrue(bearing.assemble(level, support.west()) && checked.contains(WET)
                    && bearing.getBlocks().keySet().equals(Set.of(BlockPos.ZERO)), "Partial tank capture");
        } catch (AssemblyException ex) {
            throw new IllegalStateException("Support control failed", ex);
        }
    }

    static void move(GameTestHelper h, BlockPos source, BlockPos target) {
        var level = h.getLevel();
        var bearing = new BearingContraption(false, Direction.EAST);
        checked.clear();
        try {
            h.assertTrue(bearing.assemble(level, source.west()) && checked.containsAll(Set.of(source, source.above()))
                    && bearing.getBlocks().keySet().equals(Set.of(BlockPos.ZERO, BlockPos.ZERO.above())),
                    "Expected both members");
        } catch (AssemblyException ex) {
            throw new IllegalStateException("Pair control failed", ex);
        }
        h.assertTrue(level.isEmptyBlock(target) && level.isEmptyBlock(target.above()), "Occupied destination");
        if (LaundryReplay.ENABLED) LaundryReplay.consume(h, source);
        if (LaundryFence.ENABLED && !LaundryFence.enter(h, source, target)) return;
        bearing.removeBlocksFromWorld(level, BlockPos.ZERO);
        h.assertTrue(level.isEmptyBlock(source) && level.isEmptyBlock(source.above()), "Source duplication");
        bearing.getStorage().initialize();
        bearing.addBlocksToWorld(level, new StructureTransform(target, 0f, 0f, 0f));
        var copy = ledger(level, target);
        copy.getPersistentData().merge(ledger(level, source).getPersistentData().copy());
        copy.setItem(0, ledger(level, source).getItem(0).copy());
        copy.setChanged();
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet, WET, HELD, LOOSE, SOURCE}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
                LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                if (!p.equals(LOOSE) && !p.equals(rig.feed) && !p.equals(rig.outlet)) glue(h, p, p.above());
            }
            level.setBlockAndUpdate(WET.west(), Blocks.STONE.defaultBlockState());
            glue(h, WET.west(), WET);
            level.setBlockAndUpdate(TARGET.below(), Blocks.BARREL.defaultBlockState());
        }
        h.runAtTickTime(100, () -> {
            register();
            if (seed) {
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                rig.fill(WET, rig.marked("GREY", 8500));
                for (var p : new BlockPos[]{WET, HELD, LOOSE, SOURCE}) {
                    LaundryBinding.issue(level, p);
                    ledger(level, p).getPersistentData().putLong(ORIGIN, p.asLong());
                    ledger(level, p).setChanged();
                }
                for (var p : new BlockPos[]{rig.feed, rig.outlet, HELD}) LaundryPort.mark(level, p, rig.order(false));
            }
            for (var p : new BlockPos[]{WET, HELD, LOOSE}) blocked(h, p);
            support(h);
            if (seed) move(h, SOURCE, TARGET);
        });
        h.runAtTickTime(940, () -> {
            LaundryMining.audit(h, rig);
            h.assertTrue(level.isEmptyBlock(SOURCE) && level.isEmptyBlock(SOURCE.above())
                    && LaundrySelective.releasedPair(level, TARGET)
                    && ledger(level, TARGET).getPersistentData().getLong(ORIGIN) == SOURCE.asLong()
                    && SuperGlueEntity.isGlued(level, TARGET, Direction.UP, null), "Arrival or replay setup");
            blocked(h, TARGET);
            for (var p : new BlockPos[]{WET, HELD, LOOSE, TARGET}) {
                for (var part : new BlockPos[]{p, p.above()})
                    h.assertTrue(rig.tank(part).getTankCapacity(0) == 16000 && (p.equals(WET)
                            ? rig.stock(part, rig.marked("GREY", 8500)) : rig.tank(part).getFluidInTank(0).isEmpty()),
                            "Unexpected stock " + part);
                h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).inflate(2)).isEmpty(), "Extra salvage");
            }
            LogUtils.getLogger().info("AF_PAIR PASS {} moved=2 grey=8500 replay=denied identities={}", phase,
                    LaundryBinding.bound(level, TARGET, ledger(level, TARGET)));
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
