package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** Two independently saved chunks. A private replacement image is bound before either half changes. */
final class InletSwap {
    private final OwnerDelivery.Trial t;
    private final InletFence fence;
    private final ServerLevel level;
    private final BarrelBlockEntity box;
    private final CompoundTag journal;
    private final String order = System.getenv("AF_OBSERVATION");

    InletSwap(OwnerDelivery.Trial trial, InletFence guard, boolean seed) {
        t = trial;
        fence = guard;
        level = t.player.serverLevel();
        var vault = t.pos.east((t.pos.getX() & 511) < 256 ? 32 : -32).above(5);
        level.getChunkAt(vault);
        require(District.at(vault.getX(), vault.getZ()).equals(t.district), "staging district");
        if (seed) {
            require(level.isEmptyBlock(vault), "vault occupied");
            level.setBlockAndUpdate(vault, Blocks.BARREL.defaultBlockState());
        }
        box = (BarrelBlockEntity) level.getBlockEntity(vault);
        journal = box.getPersistentData();
        if (seed) {
            box.setItem(0, new ItemStack(Items.GOLD_INGOT, 3));
            journal.put("Unresolved", fence.key());
            journal.put("Stock", t.inlet.saveWithFullMetadata(level.registryAccess()).copy());
            journal.putUUID("Successor", UUID.randomUUID());
            journal.putString("State", "prepared");
            var staging = vault.above();
            require(level.isEmptyBlock(staging), "staging occupied");
            level.setBlockAndUpdate(staging, ShelterInlet.BLOCK.get().defaultBlockState());
            var incoming = (ShelterInlet) level.getBlockEntity(staging);
            require(incoming.receiveEnergy(300, false) == 300
                    && t.ledger.transfer(t.district, District.Stage.OPEN, incoming) == 300
                    && incoming.receiveEnergy(77, false) == 77, "replacement seed");
            incoming.getPersistentData().putUUID("Meter", successor());
            incoming.getPersistentData().putUUID("Owner", t.player.getUUID());
            incoming.getPersistentData().putUUID("TrialSwap", successor());
            incoming.getPersistentData().putInt("Requested", 1);
            incoming.getPersistentData().putInt("Applied", 0);
            journal.put("Incoming", incoming.saveWithFullMetadata(level.registryAccess()).copy());
            require(level.removeBlock(staging, false), "staging not removed");
            box.setChanged();
            t.flush();
        }
        require(level.isEmptyBlock(vault.above()), "duplicate staging");
    }

    private void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_OWNER failed swap " + why);
    }

    private UUID successor() { return journal.getUUID("Successor"); }
    private ShelterInlet current() { return (ShelterInlet) level.getBlockEntity(t.pos); }

    private boolean apply(UUID token, boolean install) {
        if (!token.equals(successor()) || token.equals(t.id()) || !fence.key().equals(journal.get("Unresolved"))
                || !journal.contains("Incoming", 10) || !"prepared".equals(journal.getString("State"))
                && !"recorded".equals(journal.getString("State"))) return false;
        var machine = current();
        if (machine == null) return false;
        var proof = machine.getPersistentData();
        if (!proof.hasUUID("Meter") || !proof.hasUUID("Owner") || !proof.getUUID("Owner").equals(t.player.getUUID()))
            return false;
        boolean old = proof.getUUID("Meter").equals(t.id()) && fence.key().equals(proof.get("TrialHold"));
        boolean pending = proof.getUUID("Meter").equals(token) && proof.hasUUID("TrialSwap")
                && proof.getUUID("TrialSwap").equals(token) && !proof.contains("TrialHold");
        if (!old && !pending) return false;
        if (!install) {
            if (!"prepared".equals(journal.getString("State"))) return false;
            journal.putString("State", "recorded");
            box.setChanged();
            return true;
        }
        if (!old || !machine.saveWithFullMetadata(level.registryAccess()).equals(journal.get("Stock"))) return false;
        var stale = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN);
        require(level.removeBlock(t.pos, false) && machine.isRemoved(), "remove");
        level.setBlockAndUpdate(t.pos, ShelterInlet.BLOCK.get().defaultBlockState());
        current().loadWithComponents(journal.getCompound("Incoming").copy(), level.registryAccess());
        current().setChanged();
        require(stale.drain(250, EXECUTE).isEmpty() && machine.receiveEnergy(1, false) == 0, "cached handle");
        return true;
    }

    private void check(boolean installed, String state, boolean spent) {
        fence.inventory(false);
        var old = journal.getCompound("Stock");
        boolean settled = state.equals("settled");
        require(fence.key().equals(journal.get("Unresolved")) && old.getInt("PureMb") == 750
                && old.getInt("Charge") == 125 && !successor().equals(t.id())
                && journal.getString("State").equals(state) && journal.contains("Incoming") != settled
                && !t.receipt.contains("Consumed") && t.receipt.getInt("Delivered") == 1
                && t.ledger.remaining(t.district) == (spent ? 6873 : 6950), "custody or ledger");
        require(ItemStack.matches(box.getItem(0), new ItemStack(Items.GOLD_INGOT, 3)), "gold");
        for (int i = 1; i < box.getContainerSize(); i++) require(box.getItem(i).isEmpty(), "extra item");
        var machine = current();
        var proof = machine.getPersistentData();
        require(proof.getUUID("Meter").equals(installed ? successor() : t.id())
                && proof.getUUID("Owner").equals(t.player.getUUID())
                && (installed ? !proof.contains("TrialHold") : fence.key().equals(proof.get("TrialHold")))
                && proof.contains("TrialSwap") == (installed && !settled)
                && machine.canReceive() == settled && machine.getEnergyStored() == (installed ? spent ? 0 : 77 : 125)
                && machine.saveWithFullMetadata(level.registryAccess()).getInt("PureMb") == (installed ? spent ? 277 : 300 : 750),
                "machine");
        if (!settled) {
            require(level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN).drain(1, EXECUTE).isEmpty()
                    && t.ledger.transfer(t.district, District.Stage.OPEN, machine) == 0, "unsettled access");
        }
        require(!apply(t.id(), true) && !apply(UUID.randomUUID(), false), "stale ID");
    }

    void run(int boot, String phase) {
        boolean first = order.equals("machine");
        if (boot == 0) {
            check(false, "prepared", false);
            require(apply(successor(), first), "first write");
            t.flush();
        }
        if (boot < 3) {
            check(first, first ? "prepared" : "recorded", false);
            require(!apply(successor(), first) && apply(successor(), !first), "other half");
            check(true, "recorded", false);
            if (boot < 2) {
                System.out.println("AF_OWNER split " + order + " " + phase + " repairedInMemory");
                t.finish(86 + boot);
                throw new IllegalStateException("missed cut");
            }
            t.flush(); // Both images agree. Retire the staging copy, never the old dispute.
            journal.remove("Incoming");
            journal.putString("State", "settled");
            box.setChanged();
            current().getPersistentData().remove("TrialSwap");
            current().setChanged();
            check(true, "settled", false);
            t.flush();
            var out = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN);
            require(FluidStack.matches(out.drain(100, EXECUTE), ShelterInlet.pure(100))
                    && t.ledger.transfer(t.district, District.Stage.OPEN, current()) == 77, "spend");
        }
        check(true, "settled", true);
        var installed = new OwnerDelivery.Trial(t.player);
        require(!installed.repair(t.id(), 1) && !installed.repair(successor(), 1)
                && !apply(successor(), true) && !apply(successor(), false)
                && t.ledger.transfer(t.district, District.Stage.OPEN, current()) == 0, "replay");
        check(true, "settled", true);
        t.flush();
        System.out.println("AF_OWNER swap " + order + " " + phase + " held=750/125 replacement=277/0 reserve=6873");
        t.finish(0);
    }
}
