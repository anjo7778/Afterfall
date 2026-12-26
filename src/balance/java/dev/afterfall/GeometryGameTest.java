package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.motor.CreativeMotorBlockEntity;
import de.devin.pipesnphysics.engine.boundary.OpenEndPipes;
import de.devin.pipesnphysics.engine.graph.GraphCache;
import de.devin.pipesnphysics.engine.store.PipeStore;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class GeometryGameTest {
    private GeometryGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 440)
    public static void compareVertical(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server only");
        var chunk = new ChunkPos(h.absolutePos(BlockPos.ZERO).offset(-1024, 0, 1024));
        var start = chunk.getMiddleBlockPosition(-55).offset(-4, 0, -4);
        var lines = new Line[]{new Line(start, false, false, 0), new Line(start.east(7), false, true, 0),
                new Line(start.south(7), true, true, 16), new Line(start.south(7).east(7), true, true, 64),
                new Line(start.south(4), true, true, 32), new Line(start.south(4).east(7), true, true, 48),
                new Line(start.south(10), true, true, 128), new Line(start.south(10).east(7), true, true, 256)};
        h.runAtTickTime(20, () -> {
            h.assertTrue(level.setChunkForced(chunk.x, chunk.z, true), "chunk already held");
            for (var line : lines) line.install(level);
        });
        for (int age : new int[]{1, 20, 25, 26, 27, 28, 29, 30, 40, 45, 60, 100, 160, 280, 380}) {
            h.runAtTickTime(20 + age, () -> {
                boolean complete = true;
                for (var line : lines) {
                    if (age == 40 && line.up) {
                        level.setBlockAndUpdate(line.pipe.east(),
                            WaterRig.state("create:creative_motor").setValue(BlockStateProperties.FACING, Direction.UP));
                        ((CreativeMotorBlockEntity) level.getBlockEntity(line.pipe.east())).generatedSpeed.setValue(line.rpm);
                    }
                    complete &= line.sample(level, age);
                }
                h.assertTrue(complete, "vertical inventory at age " + age);
                if (age == 380) {
                    level.setChunkForced(chunk.x, chunk.z, false);
                    LogUtils.getLogger().info("AF_GEOMETRY PASS");
                    h.succeed();
                }
            });
        }
    }

    private record Line(BlockPos pipe, boolean up, boolean straight, int rpm) {
        void install(ServerLevel level) {
            var tank = WaterRig.state("create:fluid_tank");
            if (up) {
                var pool = pipe.below();
                for (var face : Direction.values()) {
                    if (face != Direction.UP) level.setBlockAndUpdate(pool.relative(face), Blocks.GLASS.defaultBlockState());
                }
                level.setBlockAndUpdate(pipe.above(2), tank);
                level.setBlockAndUpdate(pipe.above(), WaterRig.state("create:mechanical_pump")
                        .setValue(BlockStateProperties.FACING, Direction.UP));
                level.setBlockAndUpdate(pipe.above().east(), WaterRig.state("create:cogwheel")
                        .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
            } else {
                level.setBlockAndUpdate(pipe.below(), WaterRig.state("create:spout"));
                level.setBlockAndUpdate(pipe.above(), tank);
            }
            // Reproduce the old junction explicitly beside the intended straight run.
            var state = WaterRig.verticalPipe();
            if (!straight) state = state.setValue(BlockStateProperties.EAST, true)
                    .setValue(BlockStateProperties.WEST, true).setValue(BlockStateProperties.NORTH, true)
                    .setValue(BlockStateProperties.SOUTH, true);
            level.setBlockAndUpdate(pipe, state);
            if (up) level.setBlockAndUpdate(pipe.below(), Blocks.WATER.defaultBlockState());
            else if (level.getCapability(Capabilities.FluidHandler.BLOCK, pipe.above(), Direction.DOWN)
                    .fill(ShelterInlet.pure(1000), FluidAction.EXECUTE) != 1000) {
                throw new IllegalStateException("source rejected");
            }
        }

        boolean sample(ServerLevel level, int age) {
            int source = up ? (level.getFluidState(pipe.below()).isSource() ? 1000 : 0)
                    : level.getCapability(Capabilities.FluidHandler.BLOCK, pipe.above(), Direction.DOWN)
                            .getFluidInTank(0).getAmount();
            int middle = PipeStore.at(level, pipe).fluid().getAmount();
            var sink = level.getCapability(Capabilities.FluidHandler.BLOCK, up ? pipe.above(2) : pipe.below(),
                    up ? Direction.DOWN : Direction.UP).getFluidInTank(0);
            int ends = 0;
            for (var face : Direction.values()) {
                var port = OpenEndPipes.existing(level, pipe.relative(face));
                if (port != null) ends += port.getFluidInTank(0).getAmount();
            }
            int buffered = OpenEndPipes.bufferedIntake(level, pipe.below()).getAmount();
            long now = level.getGameTime();
            var graph = GraphCache.get(level, pipe, now);
            var plan = graph == null ? null : GraphCache.recentSolution(level, graph, now, 10);
            if (age == 25 || age == 60) LogUtils.getLogger().info("AF_LAYOUT up={} straight={} state={} nodes={}",
                    up, straight, level.getBlockState(pipe), graph == null ? "-" : graph.nodes());
            LogUtils.getLogger().info("AF_GEOMETRY age={} up={} straight={} rpm={} source={} pipe={} sink={} ends={} buffered={} grade={} flow={} settle={} reasons={} pumps={}",
                    age, up, straight, rpm, source, middle, sink.getAmount(), ends, buffered, sink.getComponents(),
                    plan == null ? "-" : Arrays.toString(plan.actualFlow()),
                    plan == null ? "-" : Arrays.toString(plan.settleNotes()),
                    plan == null ? "-" : plan.edgeReasons(), plan == null ? "-" : plan.pumpLoads());
            // bufferedIntake is a view into an existing open end. Count that inventory only once.
            if (source + middle + sink.getAmount() + ends != 1000 || buffered > ends) return false;
            if (age <= 40 && up) return source == 1000;
            if (age != 380) return true;
            if (!up) return straight ? sink.getAmount() == 1000 : sink.getAmount() + ends == 1000;
            // This diagnostic checks priming and conservation. The separate intake gate still
            // requires a full bucket in the tank, twice, with the exact source grade.
            if (rpm >= 48) return source == 0 && !sink.isEmpty();
            return source == 1000 || !sink.isEmpty();
        }
    }
}
