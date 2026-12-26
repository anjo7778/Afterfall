package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class BoundaryFlowGameTest {
    private BoundaryFlowGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1600)
    public static void partialUnload(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "disposable server only");
        var origin = h.absolutePos(new BlockPos(1, 2, 1));
        var remote = new ChunkPos(origin.offset(1024, 0, 1024));
        var probe = new Probe(h, remote.getMiddleBlockPosition(origin.getY()).east(7));
        for (int i = 20; i <= 1550; i++) {
            int tick = i;
            h.runAtTickTime(tick, () -> probe.check(tick));
        }
    }

    private record Balance(int tank, int stock, int charge) {}

    private static final class Probe {
        private final GameTestHelper h;
        private final BlockPos source, destination;
        private final ChunkPos west, east;
        private BlockEntity tank;
        private ShelterInlet inlet;
        private IFluidHandler input, output, fill;
        private int supplied;
        private int recoveries;
        private int detached;
        private ChunkPos anchor;
        private Balance saved;

        Probe(GameTestHelper h, BlockPos base) {
            this.h = h;
            source = base.above(3);
            destination = base.east();
            west = new ChunkPos(source);
            east = new ChunkPos(destination);
        }

        private void ticket(ChunkPos pos, boolean hold) {
            h.assertTrue(h.getLevel().setChunkForced(pos.x, pos.z, hold), "unexpected ticket " + pos);
        }

        private boolean loaded(ChunkPos pos) {
            return h.getLevel().getChunkSource().getChunkNow(pos.x, pos.z) != null;
        }

        private void connect() {
            var level = h.getLevel();
            tank = level.getBlockEntity(source);
            inlet = (ShelterInlet) level.getBlockEntity(destination);
            input = level.getCapability(Capabilities.FluidHandler.BLOCK, source, Direction.DOWN);
            fill = level.getCapability(Capabilities.FluidHandler.BLOCK, destination, Direction.UP);
            output = level.getCapability(Capabilities.FluidHandler.BLOCK, destination, Direction.DOWN);
        }

        private void install() {
            var level = h.getLevel();
            ticket(west, true);
            ticket(east, true);
            level.setBlockAndUpdate(source, WaterRig.state("create:fluid_tank"));
            level.setBlockAndUpdate(destination, ShelterInlet.BLOCK.get().defaultBlockState());
            level.setBlockAndUpdate(source.below(), WaterRig.state("create:mechanical_pump")
                    .setValue(BlockStateProperties.FACING, Direction.DOWN));
            level.setBlockAndUpdate(source.below(2), WaterRig.state("create:fluid_pipe")
                    .setValue(BlockStateProperties.UP, true).setValue(BlockStateProperties.EAST, true));
            // Create defaults to an east-west straight pipe. Close the unused end of the elbow.
            level.setBlockAndUpdate(destination.above(), WaterRig.state("create:fluid_pipe")
                    .setValue(BlockStateProperties.EAST, false).setValue(BlockStateProperties.WEST, true)
                    .setValue(BlockStateProperties.DOWN, true));
            level.setBlockAndUpdate(source.below().west(), WaterRig.state("create:cogwheel")
                    .setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
            connect();
            h.assertTrue(input.fill(ShelterInlet.pure(500), EXECUTE) == 500, "tank rejected source");
            level.setBlockAndUpdate(source.below(2).west(), WaterRig.state("create:creative_motor")
                    .setValue(BlockStateProperties.FACING, Direction.UP));
        }

        private int pure(IFluidHandler port) {
            var fluid = port.getFluidInTank(0);
            h.assertTrue(fluid.isEmpty() || FluidStack.isSameFluidSameComponents(fluid, ShelterInlet.pure(1)),
                    "unexpected water grade " + fluid);
            return fluid.getAmount();
        }

        private Balance balance() {
            var b = new Balance(pure(input), pure(output), inlet.getEnergyStored());
            h.assertTrue(b.tank + b.stock == 500 && b.stock + b.charge == supplied, "imbalance " + b);
            return b;
        }

        private void release(int tick, Balance b) {
            // A forced chunk keeps a two-chunk margin loaded. Put its edge on the surviving endpoint.
            anchor = recoveries == 0 ? new ChunkPos(west.x - 2, west.z) : new ChunkPos(east.x + 2, east.z);
            saved = b;
            ticket(anchor, true);
            ticket(east, false);
            ticket(west, false);
            LogUtils.getLogger().info("AF_BOUNDARY release tick={} anchor={} {}", tick, anchor, b);
        }

        private void recover(int tick) {
            boolean dropInlet = recoveries == 0;
            var missing = dropInlet ? east : west;
            var kept = dropInlet ? west : east;
            var lostEntity = dropInlet ? inlet : tank;
            var heldEntity = dropInlet ? tank : inlet;
            h.assertTrue(loaded(kept) && !heldEntity.isRemoved(), "both sides unloaded");
            if (loaded(missing)) {
                h.assertTrue(detached == 0, "unexpected automatic reload");
                return;
            }
            // Detached handles expose the last local amounts without requesting a chunk.
            if (detached == 0) {
                detached = tick;
                h.assertTrue(saved.equals(balance()), "transfer while releasing");
                if (!dropInlet) {
                    // The surviving inlet can take power even while its source is absent.
                    h.assertTrue(inlet.receiveEnergy(40, false) == 40, "surviving inlet rejected charge");
                    supplied += 40;
                    saved = balance();
                }
                LogUtils.getLogger().info("AF_BOUNDARY unavailable tick={} missing={} removed={} {}",
                        tick, missing, lostEntity.isRemoved(), saved);
            }
            if (dropInlet) refused();
            h.assertTrue(saved.equals(balance()) && !loaded(missing), "transfer or reload while detached");
            if (tick - detached < 40) return;
            ticket(west, true);
            ticket(east, true);
            ticket(anchor, false);
            connect();
            h.assertTrue((dropInlet ? tank : inlet) == heldEntity, "loaded endpoint replaced");
            h.assertTrue(!tank.isRemoved() && !inlet.isRemoved() && saved.equals(balance()), "restore mismatch");
            LogUtils.getLogger().info("AF_BOUNDARY restored tick={} missing={} {}", tick, missing, saved);
            recoveries++;
            detached = 0;
            anchor = null;
            saved = null;
        }

        private void refused() {
            h.assertTrue(!inlet.canReceive() && inlet.receiveEnergy(1, false) == 0
                    && output.drain(1, EXECUTE).isEmpty() && fill.fill(ShelterInlet.pure(1), EXECUTE) == 0,
                    "unavailable inlet accepted transfer");
        }

        private void evictBoth(int tick, Balance b) {
            if (saved == null) {
                saved = b;
                ticket(east, false);
                ticket(west, false);
                return;
            }
            h.assertTrue(saved.equals(b), "changed during eviction");
            if (loaded(west) || loaded(east) || !tank.isRemoved() || !inlet.isRemoved()) {
                detached = 0;
                return;
            }
            if (detached == 0) detached = tick;
            refused();
            if (tick - detached < 40) return;
            var oldTank = tank;
            var oldInlet = inlet;
            ticket(west, true);
            ticket(east, true);
            connect();
            h.assertTrue(tank != oldTank && inlet != oldInlet && saved.equals(balance()), "eviction mismatch");
            LogUtils.getLogger().info("AF_BOUNDARY recreated tick={} {}", tick, saved);
            recoveries++;
        }

        void check(int tick) {
            if (tick == 20) install();
            h.assertTrue(tick < 1550, "stalled after " + recoveries + " recoveries, anchor=" + anchor);
            if (anchor != null) {
                recover(tick);
                return;
            }
            var b = balance();
            if (tick % 200 == 0) LogUtils.getLogger().info("AF_BOUNDARY tick={} {}", tick, b);
            int limit = switch (recoveries) {
                case 0 -> 40;
                case 1 -> 220;
                case 2 -> 360;
                default -> 800;
            };
            if (recoveries < 2 && b.stock == limit) {
                release(tick, b);
                return;
            }
            if (recoveries == 2 && b.stock == limit) {
                evictBoth(tick, b);
                return;
            }
            if (recoveries == 3 && b.stock == 500 && supplied == 800) {
                h.assertTrue(b.charge == 300 && FluidStack.matches(output.drain(1000, EXECUTE), ShelterInlet.pure(500))
                        && output.drain(1, EXECUTE).isEmpty(), "final draw mismatch");
                ticket(west, false);
                ticket(east, false);
                LogUtils.getLogger().info("AF_BOUNDARY PASS tick={} {}", tick, b);
                h.succeed();
                return;
            }
            if (supplied < limit) {
                h.assertTrue(inlet.receiveEnergy(4, false) == 4, "charge rejected");
                supplied += 4;
            }
        }
    }
}
