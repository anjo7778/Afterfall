package dev.afterfall;

import static dev.afterfall.GovernorSupply.Status.*;
import static dev.afterfall.OfficeCheck.*;
import static dev.afterfall.SplitLinkCheck.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Only the synthetic control may move resources. The governor remains a read-only observer. */
final class BalanceTransferCheck {
    private static final List<Direction> SIDES = List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST);

    private record Ports(IFluidHandler input, IFluidHandler output, List<IEnergyStorage> energy) {
        static Ports direct(GameTestHelper h, BlockPos pos) {
            var level = h.getLevel();
            return new Ports(level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP),
                    level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN),
                    SIDES.stream().map(side -> level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, side)).toList());
        }

        void ready(GameTestHelper h, int water, int fe) {
            for (var port : List.of(input, output))
                h.assertTrue(FluidStack.matches(port.getFluidInTank(0), ShelterInlet.pure(water)), "control water");
            for (var side : energy)
                h.assertTrue(side.canReceive() && !side.canExtract() && side.getEnergyStored() == fe
                        && side.receiveEnergy(1, true) == 1 && side.getEnergyStored() == fe, "control FE");
            h.assertTrue(input.fill(ShelterInlet.pure(1), SIMULATE) == 1
                    && FluidStack.matches(output.drain(1, SIMULATE), ShelterInlet.pure(1)), "unusable control ports");
        }

        void reject(GameTestHelper h, String stage) {
            for (var action : List.of(SIMULATE, EXECUTE)) {
                for (var side : energy) {
                    int before = side.getEnergyStored();
                    h.assertTrue(side.receiveEnergy(60, action == SIMULATE) == 0
                            && side.extractEnergy(15, action == SIMULATE) == 0 && side.getEnergyStored() == before
                            && !side.canReceive() && !side.canExtract(), stage + " FE moved");
                }
                for (var port : List.of(input, output)) {
                    var offered = ShelterInlet.pure(20);
                    h.assertTrue(port.fill(offered, action) == 0 && offered.getAmount() == 20
                            && port.drain(7, action).isEmpty() && port.drain(ShelterInlet.pure(13), action).isEmpty()
                            && port.getFluidInTank(0).isEmpty(), stage + " water moved");
                }
            }
        }
    }

    private record Caches(BlockCapabilityCache<IFluidHandler, Direction> input,
                          BlockCapabilityCache<IFluidHandler, Direction> output,
                          List<BlockCapabilityCache<IEnergyStorage, Direction>> energy) {
        static Caches open(GameTestHelper h, BlockPos pos) {
            var level = h.getLevel();
            return new Caches(
                    BlockCapabilityCache.create(Capabilities.FluidHandler.BLOCK, level, pos, Direction.UP, () -> true, () -> {}),
                    BlockCapabilityCache.create(Capabilities.FluidHandler.BLOCK, level, pos, Direction.DOWN, () -> true, () -> {}),
                    SIDES.stream().map(side -> BlockCapabilityCache.create(Capabilities.EnergyStorage.BLOCK,
                            level, pos, side, () -> true, () -> {})).toList());
        }

        Ports resolve() {
            return new Ports(input.getCapability(), output.getCapability(),
                    energy.stream().map(cache -> cache.getCapability()).toList());
        }
    }

    private static CompoundTag saved(GameTestHelper h, BlockPos pos) {
        return h.getLevel().getBlockEntity(pos).saveWithFullMetadata(h.getLevel().registryAccess());
    }

    private static void disputed(GameTestHelper h, BlockPos pos, boolean write, Path baseline) throws IOException {
        var level = h.getLevel();
        var inlet = (ShelterInlet) level.getBlockEntity(pos);
        var caches = Caches.open(h, pos);
        var held = caches.resolve();
        boolean waterMissing = pos.equals(OLD);
        if (write) {
            held.ready(h, waterMissing ? 275 : 425, waterMissing ? 35 : 45);
            var input = saved(h, pos);
            if (waterMissing) input.remove("PureMb");
            else input.putLong("Charge", 42L);
            inlet.loadWithComponents(input, level.registryAccess());
            inlet.setChanged();
        }
        var raw = saved(h, pos);
        h.assertTrue(stamp(baseline, pos).equals(inlet.getPersistentData().getUUID(MARK)), "link changed");
        if (waterMissing) {
            h.assertTrue(!raw.contains("PureMb") && IntTag.valueOf(35).equals(raw.get("Charge"))
                    && inlet.getEnergyStored() == 35, "missing water normalized");
        } else {
            h.assertTrue(IntTag.valueOf(425).equals(raw.get("PureMb"))
                    && LongTag.valueOf(42L).equals(raw.get("Charge")), "wrong FE type normalized");
        }
        held.reject(h, write ? "retained" : "reopened");
        h.assertTrue(raw.equals(saved(h, pos)), "retained call changed raw fields");
        caches.resolve().reject(h, "cached");
        h.assertTrue(raw.equals(saved(h, pos)), "cached call changed raw fields");
        Ports.direct(h, pos).reject(h, "direct");
        h.assertTrue(raw.equals(saved(h, pos)), "direct call changed raw fields");
    }

    private static void control(GameTestHelper h, int water, int fe) {
        var ports = Ports.direct(h, A);
        ports.ready(h, water, fe);
        var source = ports.energy().getFirst();
        h.assertTrue(source.receiveEnergy(60, true) == 60 && source.getEnergyStored() == fe
                && source.receiveEnergy(60, false) == 60 && source.getEnergyStored() == fe + 60
                && source.extractEnergy(15, true) == 0 && source.extractEnergy(15, false) == 0, "control charge");
        h.assertTrue(ports.input().fill(ShelterInlet.pure(40), SIMULATE) == 40, "control fill simulation");
        ports.ready(h, water, fe + 60);
        h.assertTrue(ports.input().fill(ShelterInlet.pure(40), EXECUTE) == 40, "control fill");
        ports.ready(h, water + 40, fe + 20);
        for (var action : List.of(SIMULATE, EXECUTE)) {
            h.assertTrue(FluidStack.matches(ports.output().drain(7, action), ShelterInlet.pure(7))
                    && FluidStack.matches(ports.output().drain(ShelterInlet.pure(13), action), ShelterInlet.pure(13)),
                    "control drain");
            ports.ready(h, water + (action == SIMULATE ? 40 : 20), fe + 20);
        }
    }

    private static void report(GameTestHelper h, GovernorInlets.Office office, BlockPos live, int water, BlockPos bad) {
        var sample = office.report(h.getLevel()).orElseThrow();
        h.assertTrue(!sample.complete() && sample.stores().size() == 2 && sample.observedMb() == water
                && new GovernorSupply.Reading(LIVE, water).equals(sample.stores().get(live))
                && new GovernorSupply.Reading(UNKNOWN, 0).equals(sample.stores().get(bad)), "disputed stock counted");
    }

    static void run(GameTestHelper h) throws IOException {
        String phase = System.getProperty("afterfall.waterCheck");
        boolean write = "observeWrite".equals(phase);
        h.assertTrue(write || "observeRead".equals(phase), "unexpected transfer phase");
        var root = profile(phase);
        var baseline = root.resolveSibling("observeWrite").resolve("transfer-links.dat");
        var level = h.getLevel();
        releaseRunner(h);
        if (write) {
            var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
            establish(h, data, EAST, A, 375);
            establish(h, data, WEST, B, 625);
            seed(h, OLD, 275, 35);
            seed(h, NEW, 425, 45);
            h.assertTrue(EAST.link(level, OLD, true) && WEST.link(level, NEW, true), "initial links");
            BalanceCheck.save(h);
            Files.copy(root.resolve(LEDGER), baseline);
        } else {
            h.assertTrue(BalanceCheck.detached(h), "initial load");
            for (var office : List.of(EAST, WEST)) {
                var sample = office.report(level).orElseThrow();
                h.assertTrue(!sample.complete() && sample.observedMb() == 0 && sample.stores().size() == 2
                        && sample.stores().values().stream().allMatch(r -> r.status() == UNLOADED)
                        && BalanceCheck.detached(h), "detached observation");
            }
            level.getChunkAt(A);
            level.getChunkAt(B);
        }
        int water = write ? 375 : 395, fe = write ? 25 : 45;
        physical(h, A, stamp(baseline, A), water, fe);
        physical(h, B, stamp(baseline, B), 625, 25);
        disputed(h, OLD, write, baseline);
        disputed(h, NEW, write, baseline);
        var old = saved(h, OLD);
        var next = saved(h, NEW);
        report(h, EAST, A, water, OLD);
        report(h, WEST, B, 625, NEW);
        control(h, water, fe);
        BalanceCheck.save(h);
        report(h, EAST, A, water + 20, OLD);
        report(h, WEST, B, 625, NEW);
        physical(h, A, stamp(baseline, A), water + 20, fe + 20);
        physical(h, B, stamp(baseline, B), 625, 25);
        h.assertTrue(old.equals(saved(h, OLD)) && next.equals(saved(h, NEW))
                && Files.mismatch(baseline, root.resolve(LEDGER)) == -1 && level.getForcedChunks().isEmpty(),
                "save altered dispute, ledger or tickets");
        LogUtils.getLogger().info("AF_GOV PASS {} transfer=blocked disputed=2 feIn=60 fill=40 drain=7+13 raw=preserved tickets=0", phase);
    }
}
