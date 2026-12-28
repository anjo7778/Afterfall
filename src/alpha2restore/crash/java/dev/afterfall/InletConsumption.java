package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** Exclusive districts only. Bits 1/2/4 represent persisted source, receiver and municipal debit. */
final class InletConsumption {
    private final GameTestHelper h;
    private final ServerLevel level;
    private final BlockPos from;
    private final BlockPos to;
    private final ShelterInlet source;
    private final ShelterInlet sink;
    private final District district;
    private final int mask;

    private InletConsumption(GameTestHelper helper, int image, boolean seed) {
        h = helper;
        level = h.getLevel();
        mask = image;
        from = new BlockPos(264, 72, 8 + image * 512);
        to = from.east(1024);
        district = District.at(from.getX(), from.getZ());
        for (var pos : new BlockPos[]{from, to}) {
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            level.getChunkAt(pos);
            if (seed) {
                h.assertTrue(level.isEmptyBlock(pos), "Occupied");
                level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
            }
        }
        source = (ShelterInlet) level.getBlockEntity(from);
        sink = (ShelterInlet) level.getBlockEntity(to);
        if (seed) {
            h.assertTrue(source.receiveEnergy(625, false) == 625
                    && ledger().transfer(district, District.Stage.OPEN, source) == 625
                    && source.receiveEnergy(125, false) == 125 && sink.receiveEnergy(750, false) == 750, "Seed");
            var id = UUID.randomUUID();
            for (var machine : new ShelterInlet[]{source, sink}) {
                var data = machine.getPersistentData();
                data.putUUID("Intent", id);
                data.putLong("From", from.asLong());
                data.putLong("To", to.asLong());
                data.putString("Stage", "reserved");
                machine.setChanged();
            }
        }
    }

    private MunicipalWater ledger() { return MunicipalWater.get(level.getDataStorage()); }

    private boolean bound(ShelterInlet machine, UUID id) {
        var data = machine.getPersistentData();
        return data.hasUUID("Intent") && id.equals(data.getUUID("Intent"))
                && data.getLong("From") == from.asLong() && data.getLong("To") == to.asLong()
                && level.getBlockEntity(machine.getBlockPos()) == machine;
    }

    private UUID intent() { return source.getPersistentData().getUUID("Intent"); }

    private boolean applied(ShelterInlet machine) {
        return "applied".equals(machine.getPersistentData().getString("Stage"));
    }

    private void checkStock(ShelterInlet machine, int water, int energy) {
        var tag = machine.saveWithFullMetadata(level.registryAccess());
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK, machine.getBlockPos(), Direction.DOWN);
        h.assertTrue(tag.getInt("PureMb") == water && machine.getEnergyStored() == energy
                && machine.getPersistentData().getString("Stage").equals(applied(machine) ? "applied" : "reserved")
                && FluidStack.matches(port.getFluidInTank(0), ShelterInlet.pure(water)), "Balance " + mask);
    }

    private void check(int image, boolean consumed) {
        boolean debit = (image & 1) != 0;
        boolean credit = (image & 2) != 0;
        h.assertTrue(bound(source, intent()) && bound(sink, intent()) && applied(source) == debit
                && applied(sink) == credit && sink.getPersistentData().getBoolean("Consumed") == consumed
                && ledger().remaining(district) == ((image & 4) == 0 ? 7375 : 7250), "Wrong image " + mask);
        checkStock(source, debit ? 0 : 625, debit ? 0 : 125);
        checkStock(sink, credit && !consumed ? 750 : 0, credit ? 0 : 750);
    }

    private void mark(ShelterInlet machine) {
        machine.getPersistentData().putString("Stage", "applied");
        machine.setChanged();
    }

    private void debit(boolean includeLedger) {
        int amount = includeLedger ? ledger().transfer(district, District.Stage.OPEN, source) : source.importPure(125);
        var out = level.getCapability(Capabilities.FluidHandler.BLOCK, from, Direction.DOWN);
        h.assertTrue(amount == 125 && FluidStack.matches(out.drain(1000, EXECUTE), ShelterInlet.pure(750))
                && out.drain(1, EXECUTE).isEmpty(), "Source debit");
        mark(source);
    }

    private void credit() {
        var input = level.getCapability(Capabilities.FluidHandler.BLOCK, to, Direction.UP);
        h.assertTrue(input.fill(ShelterInlet.pure(750), SIMULATE) == 750 && sink.getEnergyStored() == 750
                && input.fill(ShelterInlet.pure(750), EXECUTE) == 750
                && input.fill(ShelterInlet.pure(1), EXECUTE) == 0, "Destination credit");
        mark(sink);
    }

    // Synthetic save selection. Keep only the ledger update if the source chunk lagged.
    private void persistHalf() {
        var before = source.saveWithFullMetadata(level.registryAccess()).copy();
        if ((mask & 5) != 0) debit((mask & 4) != 0);
        if ((mask & 5) == 4) {
            source.loadWithComponents(before.copy(), level.registryAccess());
            source.setChanged();
        }
        if ((mask & 2) != 0) credit();
        check(mask, false);
    }

    // Test-only repair of a stale SavedData image under an exclusive durable reservation.
    private void repairLedger() {
        var data = ledger().save(new CompoundTag(), level.registryAccess());
        int matches = 0;
        for (var entry : data.getList("Districts", 10)) {
            var districtTag = (CompoundTag) entry;
            if (districtTag.getInt("X") == district.x() && districtTag.getInt("Z") == district.z()) {
                h.assertTrue(districtTag.getInt("SpentMb") == 625, "Unexpected ledger activity");
                districtTag.putInt("SpentMb", 750);
                matches++;
            }
        }
        h.assertTrue(matches == 1, "Ambiguous ledger");
        var repaired = MunicipalWater.load(data, level.registryAccess());
        repaired.setDirty();
        level.getDataStorage().set(MunicipalWater.FILE, repaired);
    }

    private boolean settle(UUID id) {
        if (!bound(source, id) || !bound(sink, id)) return false;
        boolean missing = ledger().remaining(district) == 7375;
        boolean consumed = sink.getPersistentData().getBoolean("Consumed");
        int image = (applied(source) ? 1 : 0) | (applied(sink) ? 2 : 0) | (missing ? 0 : 4);
        check(image, consumed);
        if (image == 7 || consumed) return false;
        if (!applied(source)) debit(missing);
        else if (missing) repairLedger();
        if (!applied(sink)) credit();
        check(7, false);
        return true;
    }

    private void reconcile(int expected) {
        check(expected, false);
        h.assertTrue(!settle(UUID.randomUUID()) && settle(intent()) == (expected != 7)
                && !settle(intent()), "Replay " + mask);
        check(7, false);
    }

    private void consume() {
        var out = level.getCapability(Capabilities.FluidHandler.BLOCK, to, Direction.DOWN);
        h.assertTrue(FluidStack.matches(out.drain(1000, SIMULATE), ShelterInlet.pure(750))
                && FluidStack.matches(out.drain(1000, EXECUTE), ShelterInlet.pure(750))
                && out.drain(1, EXECUTE).isEmpty(), "Wrong draw");
        sink.getPersistentData().putBoolean("Consumed", true);
        sink.setChanged();
    }

    static void run(GameTestHelper h, String phase, Path root) {
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        var lanes = new InletConsumption[8];
        for (int i = 0; i < lanes.length; i++) lanes[i] = new InletConsumption(h, i, phase.equals("split"));
        switch (phase) {
            case "split" -> {
                for (var lane : lanes) lane.check(0, false);
                FoodCrashGameTest.flush(h);
                for (var lane : lanes) lane.persistHalf();
                FoodCrashGameTest.flush(h);
                for (var lane : lanes) lane.reconcile(lane.mask);
                FoodCrashGameTest.cut(root, phase, 86);
            }
            case "repair" -> {
                for (var lane : lanes) lane.check(lane.mask, false);
                for (var lane : lanes) if (lane.mask < 4) lane.reconcile(lane.mask);
                FoodCrashGameTest.flush(h);
                for (var lane : lanes) if (lane.mask >= 4) lane.reconcile(lane.mask);
                FoodCrashGameTest.cut(root, phase, 87);
            }
            case "resume" -> {
                for (var lane : lanes) lane.reconcile(lane.mask < 4 ? 7 : lane.mask);
                FoodCrashGameTest.flush(h);
                for (var lane : lanes) lane.consume();
            }
            case "verify" -> { }
            default -> throw new IllegalArgumentException(phase);
        }
        for (var lane : lanes) {
            lane.check(7, true);
            h.assertTrue(!lane.settle(lane.intent()) && lane.ledger().transfer(lane.district, District.Stage.OPEN, lane.source) == 0
                    && h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, lane.to, Direction.DOWN)
                            .drain(1, EXECUTE).isEmpty(), "Spent replay");
            lane.check(7, true);
        }
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        FoodCrashGameTest.flush(h);
        com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} consumption cases=8 water=6000 energy=12000 reserve=58000", phase);
        h.succeed();
    }
}
