package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One reserved claim and one independent tap. Consumption is evidence, never an unlock. */
final class InletFence {
    private final OwnerDelivery.Trial t;
    final BlockPos other;

    InletFence(OwnerDelivery.Trial trial) {
        t = trial;
        other = t.pos.east((t.pos.getX() & 15) < 8 ? 1 : -1);
        require(t.district.equals(District.at(other.getX(), other.getZ())), "district");
    }

    private void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_OWNER failed fence " + why);
    }

    CompoundTag key() {
        var key = new CompoundTag();
        key.putUUID("Meter", t.id());
        key.putUUID("Owner", t.player.getUUID());
        key.putLong("Source", t.pos.asLong());
        key.putInt("Sequence", 1);
        key.putInt("Volume", 250);
        return key;
    }

    private ItemStack marked() {
        var item = t.bottle.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> tag.put("TrialClaim", key()));
        return item;
    }

    boolean consume(UUID token) { return consume(token, () -> {}); }

    boolean consume(UUID token, Runnable beforeReceipt) {
        var inv = t.player.getInventory();
        if (!t.id().equals(token) || t.receipt.contains("Consumed") || !key().equals(t.data().get("TrialHold"))
                || !ItemStack.matches(marked(), inv.getItem(1))) return false;
        inv.selected = 1;
        var result = t.player.getMainHandItem().finishUsingItem(t.player.serverLevel(), t.player);
        require(ItemStack.matches(result, new ItemStack(Items.GLASS_BOTTLE)), "return glass");
        inv.setItem(1, result);
        inv.selected = 0;
        inv.setChanged();
        beforeReceipt.run();
        t.receipt.put("Consumed", key());
        return true;
    }

    private void verify(boolean consumed, int reserve) {
        require(AfterfallConfig.ALPHA2_UTILITIES.get() && key().equals(t.data().get("TrialHold"))
                && t.data().getUUID("Owner").equals(t.player.getUUID()) && t.data().getUUID("Meter").equals(t.id())
                && t.data().getInt("Requested") == 1 && t.data().contains("Applied", 3)
                && t.data().getInt("Applied") == 0 && t.receipt.getInt("Delivered") == 1
                && (consumed ? key().equals(t.receipt.get("Consumed")) : !t.receipt.contains("Consumed")), "binding");
        require(t.inlet.getEnergyStored() == 125 && t.ledger.remaining(t.district) == reserve
                && t.inlet.saveWithFullMetadata(t.player.registryAccess()).getInt("PureMb") == 750, "balance");
        inventory(consumed);
    }

    void inventory(boolean consumed) {
        var inv = t.player.getInventory();
        require(inv.selected == 0 && ItemStack.matches(inv.getItem(0), new ItemStack(Items.GLASS_BOTTLE, 2))
                && ItemStack.matches(inv.getItem(1), consumed ? new ItemStack(Items.GLASS_BOTTLE) : marked())
                && inv.getItem(2).isEmpty() && ItemStack.matches(inv.getItem(3), new ItemStack(Items.IRON_INGOT, 64)),
                "empty output slot or hand changed");
        for (int i = 4; i < 36; i++) require(ItemStack.matches(inv.getItem(i), new ItemStack(Items.STONE, 64)), "inventory");
        for (int i = 36; i < inv.getContainerSize(); i++) require(inv.getItem(i).isEmpty(), "extra");
        require(t.player.serverLevel().getEntitiesOfClass(ItemEntity.class, new AABB(t.pos).inflate(6)).isEmpty(), "drops");
    }

    void blocked(IEnergyStorage fe, IFluidHandler input, IFluidHandler output) {
        require(fe != null && !fe.canReceive() && fe.receiveEnergy(50, true) == 0 && fe.receiveEnergy(50, false) == 0
                && input.fill(ShelterInlet.pure(50), SIMULATE) == 0 && input.fill(ShelterInlet.pure(50), EXECUTE) == 0
                && output.drain(250, SIMULATE).isEmpty() && output.drain(250, EXECUTE).isEmpty()
                && output.drain(ShelterInlet.pure(250), EXECUTE).isEmpty()
                && t.ledger.transfer(t.district, District.Stage.OPEN, t.inlet) == 0
                && !t.repair(t.id(), 1) && !t.repair(t.id(), 2), "held access");
        t.use(); // Two empty bottles in hand and a free slot. Capacity cannot explain rejection.
    }

    void run(String phase) {
        var level = t.player.serverLevel();
        var fe = level.getCapability(Capabilities.EnergyStorage.BLOCK, t.pos, Direction.WEST);
        var input = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.UP);
        var output = level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN);
        int boot = switch (phase) {
            case "debit" -> 0;
            case "credit" -> 1;
            case "resume" -> 2;
            case "verify" -> 3;
            default -> throw new IllegalArgumentException(phase);
        };
        int remaining = 7250 - boot * 125;
        if (boot == 0) {
            require(fe.canReceive() && input.fill(ShelterInlet.pure(50), SIMULATE) == 50
                    && output.drain(250, SIMULATE).getAmount() == 250 && level.isEmptyBlock(other), "baseline");
            level.setBlockAndUpdate(other, ShelterInlet.BLOCK.get().defaultBlockState());
            t.open(1);
            t.open(2);
            t.flush();
            var before = t.inlet.saveWithFullMetadata(t.player.registryAccess()).copy();
            t.use();
            require(ItemStack.matches(t.player.getInventory().getItem(1), t.bottle)
                    && t.inlet.saveWithFullMetadata(t.player.registryAccess()).getInt("PureMb") == 500, "issue");
            t.player.getInventory().setItem(1, marked());
            t.receipt.putInt("Delivered", 1);
            t.inlet.loadWithComponents(before, t.player.registryAccess());
            t.data().put("TrialHold", key());
            t.inlet.setChanged();
        }
        if ("true".equals(System.getenv("AF_SWAP"))) {
            new InletSwap(t, this, boot == 0).run(boot, phase);
            return;
        }
        if ("true".equals(System.getenv("AF_INTERRUPTED"))) {
            new InterruptedOwner(t, this).run(boot, phase);
            return;
        }
        verify(boot >= 2, remaining);
        blocked(fe, input, output);
        verify(boot >= 2, remaining);
        if (boot == 1) require(!consume(UUID.randomUUID()) && consume(t.id()), "consume");
        if (boot > 0) require(!consume(t.id()), "repeat consumption");
        verify(boot > 0, remaining);

        var healthy = (ShelterInlet) level.getBlockEntity(other);
        var out = level.getCapability(Capabilities.FluidHandler.BLOCK, other, Direction.DOWN);
        require(healthy.canReceive() && healthy.getEnergyStored() == 0 && out.drain(1, SIMULATE).isEmpty()
                && healthy.receiveEnergy(125, false) == 125
                && t.ledger.transfer(t.district, District.Stage.OPEN, healthy) == 125
                && FluidStack.matches(out.drain(250, EXECUTE), ShelterInlet.pure(125))
                && healthy.getEnergyStored() == 0 && out.drain(1, EXECUTE).isEmpty(), "healthy route");
        blocked(level.getCapability(Capabilities.EnergyStorage.BLOCK, t.pos, Direction.EAST),
                level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.UP),
                level.getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN));
        verify(boot > 0, remaining - 125);
        t.flush();
        System.out.println("AF_OWNER fence " + phase + " held=750 fe=125 receipt=" + (boot > 0)
                + " healthy=125 reserve=" + (remaining - 125));
        t.finish(boot == 0 ? 86 : boot == 1 ? 87 : 0);
    }
}
