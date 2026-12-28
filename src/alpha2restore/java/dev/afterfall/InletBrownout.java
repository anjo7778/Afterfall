package dev.afterfall;

import static dev.afterfall.InletRestorationGameTest.pure;
import static dev.afterfall.InletRestorationGameTest.stock;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Meter both limiting resources across cold boots. Never infer grade from unmarked water. */
final class InletBrownout {
    static void run(GameTestHelper h, String phase, ShelterInlet inlet, IEnergyStorage fe,
                    IFluidHandler in, IFluidHandler out) {
        var level = h.getLevel();
        var pos = inlet.getBlockPos();
        var stop = pos.east();
        switch (phase) {
            case "fill" -> {
                stock(h, inlet, 0, 0);
                h.assertTrue(fe.receiveEnergy(999, false) == 999, "Initial supply");
                var offer = ShelterInlet.pure(1000);
                h.assertTrue(in.fill(offer, SIMULATE) == 999, "Power-limited preview");
                stock(h, inlet, 999, 0);
                h.assertTrue(in.fill(offer, EXECUTE) == 999 && in.fill(offer, EXECUTE) == 0, "Overdraw");
                stock(h, inlet, 0, 999);
                pure(h, out.drain(124, EXECUTE), 124);
                level.setBlockAndUpdate(stop, Blocks.REDSTONE_BLOCK.defaultBlockState());
                h.assertTrue(level.hasNeighborSignal(pos), "Missing pause");
                stock(h, inlet, 0, 875);
            }
            case "absent" -> {
                stock(h, inlet, 0, 875);
                h.assertTrue(level.hasNeighborSignal(pos) && fe.receiveEnergy(200, false) == 200
                        && in.fill(new FluidStack(Fluids.WATER, 250), EXECUTE) == 0
                        && out.drain(125, EXECUTE).isEmpty(), "Provider absence changed stock");
                stock(h, inlet, 200, 875);
            }
            case "restore" -> {
                stock(h, inlet, 200, 875);
                pure(h, out.getFluidInTank(0), 875);
                var offer = ShelterInlet.pure(250);
                h.assertTrue(level.hasNeighborSignal(pos) && in.fill(offer, SIMULATE) == 0
                        && in.fill(offer, EXECUTE) == 0 && inlet.importPure(250) == 0, "Pause bypass");
                stock(h, inlet, 200, 875);
                pure(h, out.drain(125, EXECUTE), 125);
                stock(h, inlet, 200, 750);
                level.removeBlock(stop, false);
                h.assertTrue(!level.hasNeighborSignal(pos) && in.fill(offer, SIMULATE) == 200, "Resume preview");
                stock(h, inlet, 200, 750);
                h.assertTrue(in.fill(offer, EXECUTE) == 200 && inlet.importPure(50) == 0, "Unpowered retry");
                stock(h, inlet, 0, 950);
                h.assertTrue(fe.receiveEnergy(100, false) == 100 && in.fill(offer, SIMULATE) == 50, "Capacity preview");
                stock(h, inlet, 100, 950);
                h.assertTrue(in.fill(offer, EXECUTE) == 50 && in.fill(offer, EXECUTE) == 0, "Overflow");
                stock(h, inlet, 50, 1000);
            }
            case "empty" -> {
                // Existing harness names this final verification phase "empty". This fixture reopens full.
                h.assertTrue(!level.hasNeighborSignal(pos) && inlet.importPure(1) == 0
                        && in.fill(ShelterInlet.pure(1), EXECUTE) == 0, "Full inlet debited power");
                pure(h, out.drain(1000, SIMULATE), 1000);
                pure(h, out.getFluidInTank(0), 1000);
                stock(h, inlet, 50, 1000);
                h.assertTrue(999 + 200 + 100 - fe.getEnergyStored() == out.getFluidInTank(0).getAmount() + 124 + 125,
                        "FE and water ledgers diverged");
            }
            default -> throw new IllegalArgumentException(phase);
        }
        LogUtils.getLogger().info("AF_RESTORE PASS {} brownout fe={} water={}", phase, fe.getEnergyStored(),
                inlet.saveWithFullMetadata(level.registryAccess()).getInt("PureMb"));
    }
}
