package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class InletUnloadGameTest {
    private InletUnloadGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void unloadedReserve(GameTestHelper h) {
        var world = h.getLevel();
        h.assertTrue(world.getServer() instanceof GameTestServer, "disposable server only");
        // Outside the batch's forced margin. Use only temporary tickets from ordinary block access.
        var origin = h.absolutePos(new BlockPos(1, 2, 1));
        var remote = new ChunkPos(origin.offset(origin.getX() > 0 ? -1024 : 1024, 0, 0));
        var pos = remote.getMiddleBlockPosition(origin.getY());
        h.assertTrue(world.getChunkSource().getChunkNow(remote.x, remote.z) == null, "remote fixture already loaded");
        world.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
        var inlet = (ShelterInlet) world.getBlockEntity(pos);
        var ledger = MunicipalWater.get(world.getDataStorage());
        var district = District.at(pos.getX(), pos.getZ());
        h.assertTrue(ledger.remaining(district) == MunicipalWater.RESERVE, "expected fresh district");
        h.assertTrue(inlet.receiveEnergy(625, false) == 625
                && ledger.transfer(district, District.Stage.OPEN, inlet) == 625
                && inlet.receiveEnergy(300, false) == 300, "initial import");
        world.setBlockAndUpdate(pos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        var probe = new Probe(h, pos, inlet);
        for (int tick = 10; tick <= 1100; tick += 10) {
            int at = tick;
            h.runAtTickTime(at, () -> probe.check(at));
        }
    }

    private static final class Probe {
        private final GameTestHelper h;
        private final BlockPos pos;
        private final ChunkPos chunk;
        private ShelterInlet old;
        private IFluidHandler input;
        private IFluidHandler output;
        private IEnergyStorage power;
        private int detachedAt;
        private int pass;

        Probe(GameTestHelper h, BlockPos pos, ShelterInlet inlet) {
            this.h = h;
            this.pos = pos;
            chunk = new ChunkPos(pos);
            capture(inlet);
        }

        private void capture(ShelterInlet inlet) {
            var world = h.getLevel();
            old = inlet;
            input = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
            output = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
            power = world.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.EAST);
            detachedAt = 0;
            pass++;
        }

        void check(int tick) {
            var world = h.getLevel();
            var chunks = world.getChunkSource();
            if (chunks.getChunkNow(chunk.x, chunk.z) != null || !old.isRemoved()) {
                if (detachedAt != 0) LogUtils.getLogger().info("AF_UNLOAD transient reload tick={}", tick);
                detachedAt = 0;
                h.assertTrue(tick < 1100, "inlet failed to unload on pass " + pass);
                return;
            }
            if (detachedAt == 0) {
                detachedAt = tick;
                LogUtils.getLogger().info("AF_UNLOAD detached pass={} tick={}", pass, tick);
            }
            h.assertTrue(power.receiveEnergy(1, false) == 0 && output.drain(1, EXECUTE).isEmpty()
                    && input.fill(ShelterInlet.pure(1), EXECUTE) == 0, "stale capability accepted transfer");
            h.assertTrue(chunks.getChunkNow(chunk.x, chunk.z) == null, "stale port woke chunk");
            if (tick - detachedAt < 40) return;
            LogUtils.getLogger().info("AF_UNLOAD restoring pass={} tick={}", pass, tick);
            world.getChunk(pos);
            var inlet = (ShelterInlet) world.getBlockEntity(pos);
            h.assertTrue(inlet != null && inlet != old && !inlet.isRemoved(), "missing replacement inlet");
            var ledger = MunicipalWater.get(world.getDataStorage());
            var district = District.at(pos.getX(), pos.getZ());
            var output = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
            int expected = pass == 1 ? 625 : 675;
            h.assertTrue(FluidStack.matches(output.getFluidInTank(0), ShelterInlet.pure(expected))
                    && inlet.getEnergyStored() == (pass == 1 ? 300 : 0)
                    && ledger.remaining(district) == MunicipalWater.RESERVE - (pass == 1 ? 625 : 925),
                    "unload changed contents, charge or district debit");
            if (pass == 1) {
                h.assertTrue(world.hasNeighborSignal(pos) && ledger.transfer(district, District.Stage.OPEN, inlet) == 0
                        && inlet.getEnergyStored() == 300, "lost shutoff");
                h.assertTrue(FluidStack.matches(output.drain(250, EXECUTE), ShelterInlet.pure(250)), "closed reserve draw");
                world.setBlockAndUpdate(pos.west(), Blocks.AIR.defaultBlockState());
                h.assertTrue(ledger.transfer(district, District.Stage.OPEN, inlet) == 300, "restored service");
                capture(inlet);
            } else {
                h.assertTrue(!world.hasNeighborSignal(pos) && FluidStack.matches(output.drain(1000, EXECUTE),
                        ShelterInlet.pure(675)) && output.drain(1, EXECUTE).isEmpty(), "duplicated draw");
                LogUtils.getLogger().info("AF_UNLOAD PASS 925 mB imported = 250 + 675 drawn, 925 FE spent");
                h.succeed();
            }
        }
    }
}
