package dev.afterfall;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.mojang.logging.LogUtils;
import com.simibubi.create.api.contraption.BlockMovementChecks;
import com.simibubi.create.api.contraption.BlockMovementChecks.CheckResult;
import com.simibubi.create.content.contraptions.AssemblyException;
import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.contraptions.bearing.BearingContraption;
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
import net.neoforged.neoforge.capabilities.Capabilities;

/** Hosted bearing pickup test. Standalone tanks only, no continuously moving entity. */
final class LaundryBearing {
    static final boolean ENABLED = "true".equals(System.getenv("AF_BEARING"));
    private static final String ID = "TrialMovableTank";
    private static final BlockPos NATIVE = LaundryPort.FEED.north(5), WET = NATIVE.east(16),
            HELD = WET.east(16), UNKNOWN = HELD.south(10), EMPTY = WET.south(10);
    private static final Set<BlockPos> refused = new HashSet<>();

    private static void register() {
        BlockMovementChecks.registerMovementAllowedCheck((state, world, pos) -> {
            if (!state.is(WaterRig.state("create:fluid_tank").getBlock())) return CheckResult.PASS;
            if (world instanceof ServerLevel level && level.hasChunkAt(pos)
                    && level.getBlockEntity(pos.below()) instanceof BarrelBlockEntity ledger
                    && ItemStack.matches(ledger.getItem(0), new ItemStack(Items.LIME_DYE))
                    && ledger.getPersistentData().hasUUID(ID)) {
                var tank = level.getBlockEntity(pos);
                var port = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, null);
                if (tank != null && tank.getPersistentData().hasUUID(ID)
                        && tank.getPersistentData().getUUID(ID).equals(ledger.getPersistentData().getUUID(ID))
                        && port != null && port.getTanks() == 1 && port.getTankCapacity(0) == 8000
                        && port.getFluidInTank(0).isEmpty()) return CheckResult.PASS;
            }
            refused.add(pos.immutable());
            return CheckResult.FAIL;
        });
    }

    private static void authorize(ServerLevel level, BlockPos pos) {
        UUID id = UUID.randomUUID();
        for (var p : new BlockPos[]{pos, pos.below()}) {
            var be = level.getBlockEntity(p);
            be.getPersistentData().putUUID(ID, id);
            be.setChanged();
        }
        LaundryPort.mark(level, pos, new ItemStack(Items.LIME_DYE));
    }

    private static void attempt(GameTestHelper h, BlockPos p, boolean allow) {
        var level = h.getLevel();
        var bearing = new BearingContraption(false, Direction.EAST);
        refused.clear();
        try {
            boolean assembled = bearing.assemble(level, p.west());
            h.assertTrue(assembled && allow && bearing.getBlocks().size() == 1
                    && bearing.getBlocks().containsKey(BlockPos.ZERO), "Unexpected pickup " + p);
        } catch (AssemblyException ex) {
            h.assertTrue(!allow && refused.contains(p), "Unrelated refusal " + p + " " + ex.getMessage());
            return;
        }
        var target = p.east(3);
        h.assertTrue(level.isEmptyBlock(target), "Destination occupied");
        bearing.removeBlocksFromWorld(level, BlockPos.ZERO);
        h.assertTrue(level.isEmptyBlock(p), "Source still present");
        bearing.getStorage().initialize();
        bearing.addBlocksToWorld(level, new StructureTransform(target, 0f, 0f, 0f));
        h.assertTrue(level.getBlockState(target).is(WaterRig.state("create:fluid_tank").getBlock()), "Missing arrival");
    }

    private static void audit(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        h.assertTrue(level.isEmptyBlock(NATIVE) && rig.stock(NATIVE.east(3), rig.marked("GREY", 790)),
                "Native movement changed grade or stock");
        h.assertTrue(level.isEmptyBlock(EMPTY) && rig.tank(EMPTY.east(3)).getFluidInTank(0).isEmpty(),
                "Empty movement duplicated");
        h.assertTrue(rig.stock(WET, ShelterInlet.pure(1)) && rig.tank(HELD).getFluidInTank(0).isEmpty()
                && rig.tank(UNKNOWN).getFluidInTank(0).isEmpty(), "Guard changed storage");
        for (var p : new BlockPos[]{NATIVE, WET, HELD, UNKNOWN, EMPTY})
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).expandTowards(3, 0, 0).inflate(2))
                    .isEmpty(), "Movement spill");
        LaundryMining.audit(h, rig);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{NATIVE, WET, HELD, UNKNOWN, EMPTY, rig.feed, rig.outlet}) {
                if (!p.equals(UNKNOWN)) level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                if (p.equals(rig.feed) || p.equals(rig.outlet)) {
                    level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
                    LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                }
            }
        }
        h.runAtTickTime(100, () -> {
            if (seed) {
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                for (var p : new BlockPos[]{WET, HELD, EMPTY}) authorize(level, p);
                LaundryPort.mark(level, HELD, rig.order(false));
                rig.fill(WET, ShelterInlet.pure(1));
                rig.fill(NATIVE, rig.marked("GREY", 790));
                attempt(h, NATIVE, true);
            } else audit(h, rig);
            register();
            for (var p : new BlockPos[]{WET, HELD, UNKNOWN}) attempt(h, p, false);
            if (seed) attempt(h, EMPTY, true);
            attempt(h, EMPTY.east(3), false);
        });
        h.runAtTickTime(940, () -> {
            audit(h, rig);
            LogUtils.getLogger().info("AF_BEARING PASS {} nativeGrey=790 wet=1 held=empty unknown=held emptyMoved=1", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
