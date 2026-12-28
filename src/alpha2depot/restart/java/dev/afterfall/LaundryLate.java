package dev.afterfall;

import java.util.HashSet;
import java.util.Set;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Hosted timing probe. Change real storage during Create's drop event, after drill approval. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class LaundryLate {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DRILL_LATE"));
    private static final BlockPos FILL = LaundryPort.FEED.north(5);
    private static final BlockPos LOCK = FILL.east(32);
    private static final BlockPos FREE = FILL.east(16).above(12);
    private static final BlockPos DONOR = FILL.east(5);
    private static final Set<BlockPos> initial = new HashSet<>(), changed = new HashSet<>(),
            stopped = new HashSet<>(), early = new HashSet<>(), delivered = new HashSet<>(), removed = new HashSet<>();

    public static void observe(BlockEntity drill, BlockState state, boolean refused) {
        if (!ENABLED || !state.is(WaterRig.state("create:fluid_tank").getBlock())) return;
        var pos = drill.getBlockPos().relative(drill.getBlockState().getValue(BlockStateProperties.FACING));
        if (refused) early.add(pos);
        else initial.add(pos);
    }

    @SubscribeEvent
    public static void change(BlockDropsEvent event) {
        if (!ENABLED || event.getLevel().isClientSide()) return;
        var level = (ServerLevel) event.getLevel();
        var p = event.getPos();
        if (!initial.contains(p) || !changed.add(p)) return;
        if (p.equals(FILL)) {
            var from = level.getCapability(Capabilities.FluidHandler.BLOCK, DONOR, Direction.UP);
            var to = level.getCapability(Capabilities.FluidHandler.BLOCK, FILL.above(), Direction.UP);
            var moved = from.drain(ShelterInlet.pure(1), FluidAction.EXECUTE);
            if (moved.getAmount() != 1 || !FluidStack.isSameFluidSameComponents(moved, ShelterInlet.pure(1))
                    || to.fill(moved, FluidAction.EXECUTE) != 1) throw new IllegalStateException("Late fill failed");
        } else if (p.equals(LOCK)) LaundryPort.mark(level, LOCK, new ItemStack(Items.PAPER));
    }

    public static boolean refuse(Level world, BlockPos p, boolean beforeDrop) {
        if (!ENABLED || !initial.contains(p) || !(world instanceof ServerLevel level)) return false;
        var state = level.getBlockState(p);
        var drill = level.getBlockEntity(p.east());
        if (!state.is(WaterRig.state("create:fluid_tank").getBlock()) || drill == null
                || !drill.getBlockPos().relative(drill.getBlockState().getValue(BlockStateProperties.FACING)).equals(p)
                || LaundrySelective.refuse(drill, state)) {
            if (beforeDrop) stopped.add(p);
            return true;
        }
        (beforeDrop ? delivered : removed).add(p);
        return false;
    }

    private static void protectedStock(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        h.assertTrue(rig.tank(DONOR).getFluidInTank(0).isEmpty(), "Donor replay");
        for (var p : new BlockPos[]{FILL, LOCK}) {
            for (var part : new BlockPos[]{p, p.above()})
                h.assertTrue(rig.tank(part).getTankCapacity(0) == 16000 && (p.equals(FILL)
                        ? rig.stock(part, ShelterInlet.pure(1)) : rig.tank(part).getFluidInTank(0).isEmpty()),
                        "Late state lost");
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).inflate(2)).isEmpty(), "Early drop");
        }
        h.assertTrue(((BarrelBlockEntity) level.getBlockEntity(LOCK.below())).getItem(0).is(Items.PAPER), "Lock lost");
        LaundryMining.audit(h, rig);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet, FILL, LOCK, FREE}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
                LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
            }
            level.setBlockAndUpdate(DONOR, WaterRig.state("create:fluid_tank"));
            level.setBlockAndUpdate(LaundryMining.WITNESS, Blocks.BARREL.defaultBlockState());
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                if (x != 0 || z != 0) level.setBlockAndUpdate(FREE.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        h.runAtTickTime(100, () -> {
            if (seed) {
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                rig.fill(DONOR, ShelterInlet.pure(1));
                LaundryDrill.drill(h, FREE);
            } else protectedStock(h, rig);
            for (var p : new BlockPos[]{FILL, LOCK}) {
                level.setBlockAndUpdate(p.east(), Blocks.AIR.defaultBlockState());
                LaundryDrill.drill(h, p);
            }
        });
        h.runAtTickTime(940, () -> {
            protectedStock(h, rig);
            var witness = (BarrelBlockEntity) level.getBlockEntity(LaundryMining.WITNESS);
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(FREE).inflate(2));
            if (seed) {
                h.assertTrue(initial.equals(Set.of(FILL, LOCK, FREE)) && changed.equals(initial), "Approval timing");
                h.assertTrue(stopped.equals(Set.of(FILL, LOCK)), "Late refusal " + stopped);
                h.assertTrue(delivered.equals(Set.of(FREE)) && removed.equals(delivered), "Unexpected handoff");
                h.assertTrue(drops.size() == 1 && witness.getItem(0).isEmpty(), "Control count");
                witness.setItem(0, drops.getFirst().getItem().copy());
                witness.setChanged();
                drops.getFirst().discard();
            } else h.assertTrue(drops.isEmpty() && initial.isEmpty() && early.containsAll(Set.of(FILL, LOCK)),
                    "Reopen replay");
            h.assertTrue(level.isEmptyBlock(FREE) && ItemStack.matches(witness.getItem(0),
                    new ItemStack(WaterRig.state("create:fluid_tank").getBlock())), "Control missing");
            LogUtils.getLogger().info("AF_LATE PASS {} fill=1 reserved=empty salvage=1 disputed=held", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
