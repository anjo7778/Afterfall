package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** Test-only quarantine. Never place the held stock on an item or restore it into the replacement. */
final class InterruptedOwner {
    private final OwnerDelivery.Trial t;
    private final InletFence fence;
    private final BlockPos vault;

    InterruptedOwner(OwnerDelivery.Trial trial, InletFence guard) {
        t = trial;
        fence = guard;
        vault = t.pos.above();
    }

    private void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_OWNER failed interrupted " + message);
    }

    private void held() {
        var level = t.player.serverLevel();
        fence.blocked(level.getCapability(Capabilities.EnergyStorage.BLOCK, t.pos, Direction.WEST),
                level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.UP),
                level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN));
        require(fence.key().equals(t.data().get("TrialHold")) && t.inlet.getEnergyStored() == 125
                && t.inlet.saveWithFullMetadata(t.player.registryAccess()).getInt("PureMb") == 750, "held stock");
    }

    private void replace() {
        var level = t.player.serverLevel();
        var oldFe = level.getCapability(Capabilities.EnergyStorage.BLOCK, t.pos, Direction.WEST);
        var oldIn = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.UP);
        var oldOut = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN);
        require(level.isEmptyBlock(vault), "occupied vault");
        level.setBlockAndUpdate(vault, Blocks.BARREL.defaultBlockState());
        var box = (BarrelBlockEntity) level.getBlockEntity(vault);
        box.setItem(0, new ItemStack(Items.GOLD_INGOT, 3));
        var journal = box.getPersistentData();
        journal.put("Unresolved", fence.key());
        journal.put("Stock", t.inlet.saveWithFullMetadata(t.player.registryAccess()).copy());
        journal.putUUID("Successor", UUID.randomUUID());
        box.setChanged();
        t.flush();
        require(level.removeBlock(t.pos, false) && t.inlet.isRemoved(), "old endpoint active");
        level.setBlockAndUpdate(t.pos, ShelterInlet.BLOCK.get().defaultBlockState());
        var next = (ShelterInlet) level.getBlockEntity(t.pos);
        var data = next.getPersistentData();
        data.putUUID("Meter", journal.getUUID("Successor"));
        data.putUUID("Owner", t.player.getUUID());
        data.putInt("Requested", 1);
        data.putInt("Applied", 0);
        require(next != t.inlet && next.receiveEnergy(300, false) == 300
                && t.ledger.transfer(t.district, District.Stage.OPEN, next) == 300
                && next.receiveEnergy(77, false) == 77, "replacement seed");
        require(oldFe.receiveEnergy(1, false) == 0 && oldIn.fill(ShelterInlet.pure(1), EXECUTE) == 0
                && oldOut.drain(250, EXECUTE).isEmpty() && !t.repair(t.id(), 1), "retired handle");
    }

    private void inspectReplacement() {
        var level = t.player.serverLevel();
        var box = (BarrelBlockEntity) level.getBlockEntity(vault);
        var journal = box.getPersistentData();
        var old = journal.getCompound("Stock");
        require(fence.key().equals(journal.get("Unresolved")) && old.getInt("PureMb") == 750
                && old.getInt("Charge") == 125 && ItemStack.matches(box.getItem(0), new ItemStack(Items.GOLD_INGOT, 3)),
                "unresolved record");
        for (int i = 1; i < box.getContainerSize(); i++) require(box.getItem(i).isEmpty(), "unexpected item");
        var current = new OwnerDelivery.Trial(t.player);
        var successor = journal.getUUID("Successor");
        require(!successor.equals(t.id()) && successor.equals(current.data().getUUID("Meter"))
                && !current.data().contains("TrialHold") && current.inlet.canReceive()
                && !current.repair(t.id(), 1) && !current.repair(successor, 1)
                && !current.repair(t.id(), 2), "wrong recipient");
        var output = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN);
        require(current.inlet.getEnergyStored() == 77
                && FluidStack.matches(output.drain(1000, SIMULATE), ShelterInlet.pure(300)), "replacement changed");
    }

    void run(int boot, String phase) {
        var level = t.player.serverLevel();
        int reserve = 7250 - boot * 125 - (boot >= 2 ? 300 : 0);
        require(t.ledger.remaining(t.district) == reserve && !t.receipt.contains("Consumed")
                && t.receipt.getInt("Delivered") == 1 && AfterfallConfig.ALPHA2_UTILITIES.get(), "prior state");
        if (boot <= 1) held();
        if (boot == 0) {
            fence.inventory(false);
        } else {
            fence.inventory(true);
            require(!t.receipt.contains("Consumed") && !fence.consume(t.id()), "replayed drink");
        }
        if (boot == 1) {
            replace();
            reserve -= 300;
        }
        if (boot >= 1) inspectReplacement();
        var healthy = (ShelterInlet) level.getBlockEntity(fence.other);
        var out = level.getCapability(Capabilities.FluidHandler.BLOCK, fence.other, Direction.DOWN);
        require(healthy.canReceive() && healthy.getEnergyStored() == 0 && out.drain(1, SIMULATE).isEmpty()
                && healthy.receiveEnergy(125, false) == 125
                && t.ledger.transfer(t.district, District.Stage.OPEN, healthy) == 125
                && FluidStack.matches(out.drain(250, EXECUTE), ShelterInlet.pure(125))
                && healthy.getEnergyStored() == 0 && out.drain(1, EXECUTE).isEmpty(), "healthy route");
        if (boot == 0) held();
        else inspectReplacement();
        if (boot == 0) {
            t.flush();
            // Stop inside consumption after glass is saved, before the receipt write.
            fence.consume(t.id(), () -> {
                fence.inventory(true);
                require(!t.receipt.contains("Consumed") && t.ledger.remaining(t.district) == 7125, "cut point");
                t.flush();
                System.out.println("AF_OWNER interrupted debit receipt=missing held=750 fe=125 healthy=125 reserve=7125");
                t.finish(86);
            });
            throw new IllegalStateException("AF_OWNER failed missed cut");
        }
        fence.inventory(true);
        require(t.ledger.remaining(t.district) == reserve - 125 && !t.receipt.contains("Consumed"), "unexpected refund");
        t.flush();
        System.out.println("AF_OWNER interrupted " + phase + " receipt=missing held=750 fe=125 healthy=125 reserve=" + (reserve - 125));
        t.finish(boot == 1 ? 87 : 0);
    }
}
