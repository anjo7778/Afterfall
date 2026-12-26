package dev.afterfall;

import com.mojang.logging.LogUtils;
import de.devin.pipesnphysics.engine.EngineTickHandler;
import de.devin.pipesnphysics.engine.graph.GraphCache;
import de.devin.pipesnphysics.engine.store.PipeStore;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Read the pinned trial's flow diagnostics only. No player, draw, pressure source or forced solve. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class WaterBalance {
    private static final int PASS = Integer.getInteger("afterfall.balancePass", 0);
    private static final int STOP = 160;
    private static int tick;
    private static final Line[] LINES = {
        new Line("spout", 3, 1), new Line("tank", 7, 1), new Line("moving", 11, STOP - 10)
    };

    private WaterBalance() {}

    private record Line(String id, int x, int start) {
        BlockPos pipe() { return new BlockPos(x, -56, 4); }

        void install(ServerLevel level) {
            var pipe = pipe();
            level.setBlockAndUpdate(pipe.below(3), WaterRig.state("create:depot"));
            level.setBlockAndUpdate(pipe.below(), WaterRig.state(id.equals("tank") ? "create:fluid_tank" : "create:spout"));
            level.setBlockAndUpdate(pipe.above(), WaterRig.state("create:fluid_tank"));
            level.setBlockAndUpdate(pipe, WaterRig.state("create:fluid_pipe")
                    .setValue(BlockStateProperties.UP, true).setValue(BlockStateProperties.DOWN, true));
            if (source(level).fill(ShelterInlet.pure(1000), FluidAction.EXECUTE) != 1000) {
                throw new IllegalStateException("Supply rejected");
            }
        }

        IFluidHandler source(ServerLevel level) {
            return level.getCapability(Capabilities.FluidHandler.BLOCK, pipe().above(), Direction.DOWN);
        }

        void sample(ServerLevel level, String phase) {
            int age = PASS == 1 ? tick - start : tick;
            if (age < 0 || (age > 48 && tick != 80 && tick != 120 && tick != STOP)) return;
            var pipe = pipe();
            var sink = level.getCapability(Capabilities.FluidHandler.BLOCK, pipe.below(), Direction.UP);
            int top = amount(source(level).getFluidInTank(0));
            int middle = amount(PipeStore.at(level, pipe).fluid());
            int bottom = amount(sink.getFluidInTank(0));
            long now = level.getGameTime();
            var graph = GraphCache.get(level, pipe, now);
            var plan = graph == null ? null : GraphCache.recentSolution(level, graph, now, 0);
            // A solve describes a proposed move, never extra inventory. Missing samples remain explicit.
            int proposed = plan == null ? -1 : plan.transfers().stream().mapToInt(t -> t.fluid().getAmount()).sum();
            int moved = plan == null ? -1 : Arrays.stream(plan.actualFlow()).sum();
            boolean urgent = EngineTickHandler.hasPendingUrgent(level, pipe);
            LogUtils.getLogger().info("AF_BALANCE pass={} line={} tick={} phase={} top={} pipe={} bottom={} total={} urgent={} plan={} moved={}",
                    PASS, id, tick, phase, top, middle, bottom, top + middle + bottom, urgent, proposed, moved);
        }

        private int amount(FluidStack fluid) {
            if (fluid.isEmpty()) return 0;
            if (!FluidStack.isSameFluidSameComponents(fluid, ShelterInlet.pure(1))) {
                throw new IllegalStateException("Grade changed in " + id);
            }
            return fluid.getAmount();
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void before(ServerTickEvent.Post event) {
        if (PASS == 0) return;
        var level = event.getServer().overworld();
        tick++;
        if (tick == 1) level.setChunkForced(0, 0, true);
        for (var line : LINES) {
            if (PASS == 1 && tick == line.start()) line.install(level);
            line.sample(level, "before");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void after(ServerTickEvent.Post event) {
        if (PASS == 0) return;
        var level = event.getServer().overworld();
        for (var line : LINES) line.sample(level, "after");
        if (tick == STOP) {
            LogUtils.getLogger().info("AF_BALANCE completed {}", PASS);
            event.getServer().halt(false);
        }
    }
}
