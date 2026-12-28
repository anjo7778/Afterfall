package dev.afterfall;

import java.util.HashSet;
import java.util.Set;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;

/** Trial limited to verified vertical pairs. Anything without affirmative release stays held. */
public final class LaundrySelective {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DRILL_SELECT"));
    private static final BlockPos WET = LaundryPort.FEED.north(5);
    private static final BlockPos HELD = WET.east(16), UNKNOWN = WET.east(32);
    // Keep the expected salvage outside the reserved inventory's five-block no-drop zone.
    private static final BlockPos FREE = HELD.south(10).above(12), STONE = WET.south(10);
    static final Set<BlockPos> denied = new HashSet<>();
    static int admitted;

    private static boolean empty(ServerLevel level, BlockPos p) {
        var access = level.getCapability(Capabilities.FluidHandler.BLOCK, p, null);
        return access != null && access.getTanks() == 1 && access.getTankCapacity(0) == 16000
                && access.getFluidInTank(0).isEmpty();
    }

    static boolean releasedPair(ServerLevel level, BlockPos base) {
        var tank = WaterRig.state("create:fluid_tank").getBlock();
        return level.getBlockState(base).is(tank) && level.getBlockState(base.above()).is(tank) && !level.getBlockState(base.above(2)).is(tank)
                && !level.getBlockState(base.below()).is(tank)
                && level.getBlockEntity(base.below()) instanceof BarrelBlockEntity ledger
                && ItemStack.matches(ledger.getItem(0), new ItemStack(Items.LIME_DYE))
                && empty(level, base) && empty(level, base.above());
    }

    public static boolean refuse(BlockEntity drill, BlockState state) {
        var tank = WaterRig.state("create:fluid_tank").getBlock();
        if (!state.is(tank)) return false;
        if (!(drill.getLevel() instanceof ServerLevel level)) return true;
        var target = drill.getBlockPos().relative(drill.getBlockState().getValue(BlockStateProperties.FACING));
        if (!level.hasChunkAt(target) || !level.getBlockState(target).equals(state)) return true;
        var base = level.getBlockState(target.below()).is(tank) ? target.below() : target;
        if (releasedPair(level, base) && (!LaundryBinding.ENABLED
                || LaundryBinding.bound(level, base, (BarrelBlockEntity) level.getBlockEntity(base.below())))) {
            admitted++;
            return false;
        }
        denied.add(target);
        return true;
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        var guarded = new BlockPos[]{WET, HELD.above(), UNKNOWN, rig.feed, rig.outlet.above()};
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet, WET, HELD, UNKNOWN, FREE}) {
                level.setBlockAndUpdate(p.below(), p.equals(UNKNOWN)
                        ? Blocks.STONE.defaultBlockState() : Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
            }
            level.setBlockAndUpdate(LaundryMining.WITNESS, Blocks.BARREL.defaultBlockState());
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                if (x != 0 || z != 0) level.setBlockAndUpdate(FREE.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        h.runAtTickTime(100, () -> {
            h.assertTrue(!level.getBlockState(WET).is(TagKey.create(Registries.BLOCK,
                    ResourceLocation.parse("create:non_breakable"))), "Blanket guard active");
            if (seed) {
                for (var p : new BlockPos[]{rig.feed, rig.outlet, WET, FREE})
                    LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                rig.fill(WET, ShelterInlet.pure(8500));
                for (var p : new BlockPos[]{rig.feed, rig.outlet, HELD}) LaundryPort.mark(level, p, rig.order(false));
            }
            LaundryMining.audit(h, rig);
            denied.clear();
            admitted = 0;
            for (var p : guarded) {
                level.setBlockAndUpdate(p.east(), Blocks.AIR.defaultBlockState());
                LaundryDrill.drill(h, p);
            }
            level.setBlockAndUpdate(STONE, Blocks.STONE.defaultBlockState());
            LaundryDrill.drill(h, STONE);
            if (seed) LaundryDrill.drill(h, FREE);
        });
        h.runAtTickTime(940, () -> {
            LaundryDrill.spinning(h, STONE);
            h.assertTrue(level.isEmptyBlock(STONE), "Stone control failed");
            for (var p : guarded) {
                LaundryDrill.spinning(h, p);
                h.assertTrue(denied.contains(p), "No denial at " + p);
                h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).inflate(2)).isEmpty(),
                        "Guarded drop " + p);
            }
            for (var p : new BlockPos[]{WET, HELD, UNKNOWN}) for (var member : new BlockPos[]{p, p.above()})
                h.assertTrue(p.equals(WET) ? rig.stock(member, ShelterInlet.pure(8500)) : empty(level, member),
                        "Protected pair changed " + member);
            LaundryMining.audit(h, rig);
            var witness = (BarrelBlockEntity) level.getBlockEntity(LaundryMining.WITNESS);
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(FREE).inflate(2));
            if (seed) {
                h.assertTrue(drops.size() == 1 && witness.getItem(0).isEmpty(), "Salvage count " + drops.size());
                witness.setItem(0, drops.getFirst().getItem().copy());
                witness.setChanged();
                drops.getFirst().discard();
            } else h.assertTrue(drops.isEmpty(), "Duplicate salvage");
            h.assertTrue(admitted == (seed ? 1 : 0) && level.isEmptyBlock(FREE)
                    && rig.tank(FREE.above()).getTankCapacity(0) == 8000
                    && rig.tank(FREE.above()).getFluidInTank(0).isEmpty()
                    && ItemStack.matches(witness.getItem(0), new ItemStack(WaterRig.state("create:fluid_tank").getBlock())),
                    "Empty control");
            LogUtils.getLogger().info("AF_SELECT PASS {} wet=8500 reserved=empty unknown=held disputed=held salvage=1", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
