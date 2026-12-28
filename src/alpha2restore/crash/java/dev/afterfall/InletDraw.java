package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Metered consumption in a single owned block. No fluid may escape before its draw is durable. */
final class InletDraw {
    private static final BlockPos POS = new BlockPos(264, 72, 8);
    private final GameTestHelper h;
    private final ShelterInlet inlet;
    private final IFluidHandler out;
    private final CompoundTag receipt;
    private final MunicipalWater ledger;
    private final District district = District.at(POS.getX(), POS.getZ());

    InletDraw(GameTestHelper helper, boolean seed) {
        h = helper;
        var level = h.getLevel();
        level.setChunkForced(POS.getX() >> 4, POS.getZ() >> 4, true);
        level.getChunkAt(POS);
        ledger = MunicipalWater.get(level.getDataStorage());
        if (seed) {
            h.assertTrue(level.isEmptyBlock(POS), "Reused fixture");
            level.setBlockAndUpdate(POS, ShelterInlet.BLOCK.get().defaultBlockState());
        }
        inlet = (ShelterInlet) level.getBlockEntity(POS);
        out = level.getCapability(Capabilities.FluidHandler.BLOCK, POS, Direction.DOWN);
        receipt = inlet.getPersistentData();
        if (seed) {
            h.assertTrue(inlet.receiveEnergy(750, false) == 750
                    && ledger.transfer(district, District.Stage.OPEN, inlet) == 750
                    && inlet.receiveEnergy(125, false) == 125, "Seed");
            receipt.putUUID("Meter", UUID.randomUUID());
            receipt.putInt("Requested", 1);
            receipt.putInt("Applied", 0);
            inlet.setChanged();
        }
    }

    int requested() { return receipt.getInt("Requested"); }

    UUID id() { return receipt.getUUID("Meter"); }

    void check(int requested, int applied) {
        int water = 750 - applied * 250;
        h.assertTrue(receipt.hasUUID("Meter") && receipt.contains("Applied", 3)
                && receipt.getInt("Applied") == applied && receipt.getInt("Requested") == requested
                && inlet.getEnergyStored() == 125 && ledger.remaining(district) == 7250
                && FluidStack.matches(out.drain(1000, SIMULATE), ShelterInlet.pure(water))
                && inlet.saveWithFullMetadata(h.getLevel().registryAccess()).getInt("PureMb") == water,
                "Wrong meter or stock at " + requested + "/" + applied);
    }

    boolean draw(UUID meter, int request) {
        if (!id().equals(meter) || request < 1 || request > 3 || request != receipt.getInt("Requested")
                || receipt.getInt("Applied") != request - 1) return false;
        check(request, request - 1);
        // The returned fluid is confined to this fixture, never sent to an external inventory.
        h.assertTrue(FluidStack.matches(out.drain(250, EXECUTE), ShelterInlet.pure(250)), "Short draw");
        receipt.putInt("Applied", request);
        inlet.setChanged();
        return true;
    }

    void reserve(int request) {
        check(request - 1, request - 1);
        receipt.putInt("Requested", request);
        inlet.setChanged();
        FoodCrashGameTest.flush(h);
    }

    private void apply(int request) {
        h.assertTrue(!draw(UUID.randomUUID(), request) && !draw(id(), request + 1)
                && !draw(id(), request - 1) && draw(id(), request) && !draw(id(), request), "Replay");
        check(request, request);
    }

    static void run(GameTestHelper h, String phase, Path root) {
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        var meter = new InletDraw(h, phase.equals("split"));
        switch (phase) {
            case "split" -> {
                meter.check(1, 0);
                FoodCrashGameTest.flush(h);
                meter.apply(1);
                FoodCrashGameTest.cut(root, phase, 86); // Draw and receipt still volatile.
            }
            case "repair" -> {
                meter.check(1, 0);
                meter.apply(1);
                meter.reserve(2);
                meter.apply(2);
                FoodCrashGameTest.flush(h);
                FoodCrashGameTest.cut(root, phase, 87); // Both draws durable, no acknowledgement.
            }
            case "resume" -> {
                meter.check(2, 2);
                h.assertTrue(!meter.draw(meter.id(), 1) && !meter.draw(meter.id(), 2), "Stale retry");
                meter.reserve(3);
                meter.apply(3);
            }
            case "verify" -> { }
            default -> throw new IllegalArgumentException(phase);
        }
        for (int request = 0; request <= 4; request++) {
            h.assertTrue(!meter.draw(meter.id(), request), "Repeated draw");
        }
        meter.check(3, 3);
        h.assertTrue(meter.out.drain(1, EXECUTE).isEmpty(), "Extra water");
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        FoodCrashGameTest.flush(h);
        com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} draws=3 water=750 remainingFE=125 reserve=7250", phase);
        h.succeed();
    }
}
