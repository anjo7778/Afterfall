package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Disposable vertical line. Only the source and FE supply are seeded. */
record WaterRig(ServerLevel level, BlockPos base) {
    static BlockState state(String id) {
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
        if (block == Blocks.AIR) throw new IllegalStateException("Missing " + id);
        return block.defaultBlockState();
    }

    static BlockState verticalPipe() {
        return state("create:fluid_pipe")
                .setValue(BlockStateProperties.UP, true).setValue(BlockStateProperties.DOWN, true)
                .setValue(BlockStateProperties.NORTH, false).setValue(BlockStateProperties.SOUTH, false)
                .setValue(BlockStateProperties.WEST, false).setValue(BlockStateProperties.EAST, false);
    }

    private IFluidHandler port(int height, Direction face) {
        var handler = level.getCapability(Capabilities.FluidHandler.BLOCK, base.above(height), face);
        if (handler == null) throw new IllegalStateException("Missing port " + height + " " + face);
        return handler;
    }

    private int volume(int height, Direction face) {
        return port(height, face).getFluidInTank(0).getAmount();
    }

    void motor(int height, boolean on) {
        level.setBlockAndUpdate(base.above(height - 1).east(), on
                ? state("create:creative_motor").setValue(BlockStateProperties.FACING, Direction.UP)
                : Blocks.AIR.defaultBlockState());
    }

    void install() {
        install(true);
    }

    @SuppressWarnings("unchecked")
    void install(boolean seedCharge) {
        level.setBlockAndUpdate(base, ShelterInlet.BLOCK.get().defaultBlockState());
        level.setBlockAndUpdate(base.above(4), state("create:fluid_tank"));
        level.setBlockAndUpdate(base.above(2), state("thirstwastaken2:sand_filter"));
        for (int height : new int[]{1, 3}) {
            level.setBlockAndUpdate(base.above(height),
                    state("create:mechanical_pump").setValue(BlockStateProperties.FACING, Direction.DOWN));
            level.setBlockAndUpdate(base.above(height).east(),
                    state("create:cogwheel").setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        }
        var raw = ShelterInlet.pure(500);
        raw.set((DataComponentType<Integer>) BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.parse("thirstwastaken2:water_purity")), 2);
        require(port(4, Direction.DOWN).fill(raw, EXECUTE) == 500, "source rejected water");
        if (seedCharge) {
            require(level.getCapability(Capabilities.EnergyStorage.BLOCK, base, Direction.WEST)
                    .receiveEnergy(800, false) == 800, "FE disabled");
        }
        level.setBlockAndUpdate(base.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        motor(3, true);
    }

    void check(int tick) {
        int raw = volume(4, Direction.DOWN);
        int input = volume(2, Direction.UP);
        int filtered = volume(2, Direction.DOWN);
        int stored = volume(0, Direction.DOWN);
        int fe = level.getCapability(Capabilities.EnergyStorage.BLOCK, base, Direction.WEST).getEnergyStored();
        LogUtils.getLogger().info("AF_RIG tick={} raw={} input={} filtered={} stored={} FE={}",
                tick, raw, input, filtered, stored, fe);
        require(raw + input + filtered + stored == 500 && fe + stored == 800, "volume or charge mismatch");
        if (tick == 160) {
            require(filtered == 500 && stored == 0, "closed service admitted water or filtration stalled");
            level.setBlockAndUpdate(base.west(), Blocks.AIR.defaultBlockState());
        }
        if (tick == 240) {
            boolean gravity = net.neoforged.fml.ModList.get().isLoaded("pipesnphysics");
            require(gravity ? stored > 0 : stored == 0, "unexpected flow with lower motor stopped");
            motor(1, true);
        }
        if (tick >= 400) {
            require(stored == 500 && FluidStack.matches(port(0, Direction.DOWN).getFluidInTank(0),
                    ShelterInlet.pure(500)), "incomplete delivery");
        }
    }

    void drainAfterRestart() {
        require(level.isEmptyBlock(base.east()) && level.isEmptyBlock(base.above(2).east()), "power restored early");
        var outlet = port(0, Direction.DOWN);
        for (int draw = 0; draw < 2; draw++) {
            require(FluidStack.matches(outlet.drain(250, EXECUTE),
                    ShelterInlet.pure(250)), "wrong draw");
        }
        require(outlet.drain(1, EXECUTE).isEmpty(), "extra water after restart");
        LogUtils.getLogger().info("AF_RIG restart two Pure draws of 250 mB, outlet empty");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_RIG " + message);
    }
}
