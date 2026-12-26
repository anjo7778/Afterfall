package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.neoforge.WaterFluids;
import com.thirstwastaken2.purity.WaterQuality;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class TreatmentUnloadGameTest {
    private TreatmentUnloadGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void treatmentRecovery(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "disposable server only");
        var origin = h.absolutePos(new BlockPos(1, 2, 1));
        var chunk = new ChunkPos(origin.offset(0, 0, origin.getZ() > 0 ? -1024 : 1024));
        var probe = new Probe(h, chunk, chunk.getMiddleBlockPosition(origin.getY()));
        // Start after the batch margin has been established.
        for (int i = 20; i <= 1150; i++) {
            int tick = i;
            h.runAtTickTime(tick, () -> probe.check(tick));
        }
    }

    private record Reading(int raw, int input, int filtered, int stored, int charge, int supply) {}

    private static final class Probe {
        private final GameTestHelper h;
        private final ChunkPos chunk;
        private final BlockPos base;
        // External test supply remains outside the chunk. No refills or output while unloaded.
        private final EnergyStorage supply = new EnergyStorage(800, 0, 4, 800);
        private ShelterInlet inlet;
        private IEnergyStorage power;
        private IFluidHandler tank, input, filtered, reserve;
        private boolean released;
        private int detached;
        private int restored;
        private Reading saved;

        Probe(GameTestHelper h, ChunkPos chunk, BlockPos base) {
            this.h = h;
            this.chunk = chunk;
            this.base = base;
        }

        private void connect() {
            var level = h.getLevel();
            inlet = (ShelterInlet) level.getBlockEntity(base);
            power = level.getCapability(Capabilities.EnergyStorage.BLOCK, base, Direction.WEST);
            tank = level.getCapability(Capabilities.FluidHandler.BLOCK, base.above(4), Direction.DOWN);
            input = level.getCapability(Capabilities.FluidHandler.BLOCK, base.above(2), Direction.UP);
            filtered = level.getCapability(Capabilities.FluidHandler.BLOCK, base.above(2), Direction.DOWN);
            reserve = level.getCapability(Capabilities.FluidHandler.BLOCK, base, Direction.DOWN);
        }

        private int amount(IFluidHandler port, int grade) {
            var fluid = port.getFluidInTank(0);
            if (fluid.isEmpty()) return 0;
            var expected = WaterFluids.stamp(ShelterInlet.pure(1), WaterQuality.fresh(grade));
            h.assertTrue(FluidStack.isSameFluidSameComponents(fluid, expected), "grade changed");
            return fluid.getAmount();
        }

        private Reading read() {
            var r = new Reading(amount(tank, 2), amount(input, 2), amount(filtered, 3),
                    amount(reserve, 3), power.getEnergyStored(), supply.getEnergyStored());
            h.assertTrue(r.raw + r.input + r.filtered + r.stored == 500, "water imbalance " + r);
            h.assertTrue(r.supply + r.charge + r.stored == 800, "energy imbalance " + r);
            return r;
        }

        void check(int tick) {
            var level = h.getLevel();
            if (tick == 20) {
                h.assertTrue(level.setChunkForced(chunk.x, chunk.z, true), "chunk already held");
                var rig = new WaterRig(level, base);
                rig.install(false);
                rig.motor(1, true);
                level.setBlockAndUpdate(base.west(), Blocks.AIR.defaultBlockState());
                connect();
            }
            if (released && restored == 0) {
                if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null || !inlet.isRemoved()) {
                    detached = 0;
                    return;
                }
                if (detached == 0) {
                    detached = tick;
                    // Read the detached entities' final local contents without looking up the chunk.
                    saved = read();
                    h.assertTrue(saved.stored > 0 && saved.stored < 500, "treatment already finished");
                    LogUtils.getLogger().info("AF_TREATMENT_UNLOAD detached tick={} {}", tick, saved);
                }
                if (tick - detached < 40) return;
                var old = inlet;
                h.assertTrue(level.setChunkForced(chunk.x, chunk.z, true), "ticket reacquisition");
                connect();
                h.assertTrue(inlet != old && !inlet.isRemoved() && saved.equals(read()), "reload mismatch");
                restored = tick;
                LogUtils.getLogger().info("AF_TREATMENT_UNLOAD restored tick={} {}", tick, saved);
            }
            var r = read();
            if (!released && r.stored >= 20) {
                h.assertTrue(r.raw + r.input > 0 && r.supply > 0, "no active treatment");
                LogUtils.getLogger().info("AF_TREATMENT_UNLOAD release tick={} {}", tick, r);
                h.assertTrue(level.setChunkForced(chunk.x, chunk.z, false), "ticket release");
                released = true;
                return;
            }
            if (restored > 0 && tick - restored >= 350) {
                h.assertTrue(r.stored == 500 && r.supply == 0 && r.charge == 300, "treatment stalled " + r);
                h.assertTrue(FluidStack.matches(reserve.drain(1000, EXECUTE), ShelterInlet.pure(500))
                        && reserve.drain(1, EXECUTE).isEmpty(), "wrong final draw");
                h.assertTrue(level.setChunkForced(chunk.x, chunk.z, false), "final ticket release");
                LogUtils.getLogger().info("AF_TREATMENT_UNLOAD PASS tick={} {}", tick, r);
                h.succeed();
                return;
            }
            int offer = supply.extractEnergy(800, true);
            int accepted = power.receiveEnergy(offer, false);
            h.assertTrue(accepted == offer && offer <= 4 && supply.extractEnergy(accepted, false) == accepted,
                    "supply transfer mismatch");
        }
    }
}
