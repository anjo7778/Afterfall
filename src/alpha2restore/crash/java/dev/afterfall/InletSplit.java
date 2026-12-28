package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** Synthetic reserved inlet shells. Ports stay disabled until both chunk images agree. */
final class InletSplit {
    private final GameTestHelper h;
    private final BlockPos target;
    private final BarrelBlockEntity owner;
    private final ShelterInlet machine;
    private final CompoundTag order;
    private CompoundTag proof;
    private final MunicipalWater ledger;
    private final District district;

    private InletSplit(GameTestHelper helper, BlockPos pos, boolean seed) {
        h = helper;
        var level = h.getLevel();
        target = pos.east(1024);
        for (var p : new BlockPos[]{pos, target}) {
            level.setChunkForced(p.getX() >> 4, p.getZ() >> 4, true);
            level.getChunkAt(p);
            if (seed) h.assertTrue(level.isEmptyBlock(p), "Unexpected contents");
        }
        ledger = MunicipalWater.get(level.getDataStorage());
        district = District.at(pos.getX(), pos.getZ());
        if (seed) {
            level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(target, ShelterInlet.BLOCK.get().defaultBlockState());
        }
        owner = (BarrelBlockEntity) level.getBlockEntity(pos);
        machine = (ShelterInlet) level.getBlockEntity(target);
        order = owner.getPersistentData();
        proof = machine.getPersistentData();
        if (seed) {
            var src = pos.above();
            h.assertTrue(level.isEmptyBlock(src), "Occupied source");
            level.setBlockAndUpdate(src, ShelterInlet.BLOCK.get().defaultBlockState());
            var inlet = (ShelterInlet) level.getBlockEntity(src);
            AfterfallConfig.ALPHA2_UTILITIES.set(true);
            h.assertTrue(inlet.receiveEnergy(625, false) == 625
                    && ledger.transfer(district, District.Stage.OPEN, inlet) == 625
                    && inlet.receiveEnergy(125, false) == 125, "Seed");
            AfterfallConfig.ALPHA2_UTILITIES.set(false);
            var packed = new ItemStack(ShelterInlet.BLOCK.get());
            inlet.saveToItem(packed, level.registryAccess());
            order.put("Stock", packed.get(DataComponents.BLOCK_ENTITY_DATA).copyTag());
            order.putUUID("Claim", UUID.randomUUID());
            order.putLong("Destination", target.asLong());
            proof.putUUID("Claim", order.getUUID("Claim"));
            proof.putString("State", "reserved");
            order.putString("State", "bound");
            owner.setItem(0, ticket());
            owner.setChanged();
            machine.setChanged();
            h.assertTrue(level.removeBlock(src, false), "Source remained");
        }
        h.assertTrue(level.isEmptyBlock(pos.above()), "Source replay");
    }

    private ItemStack ticket() {
        var tag = new CompoundTag();
        tag.putUUID("Claim", order.getUUID("Claim"));
        var slip = new ItemStack(Items.PAPER);
        slip.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return slip;
    }

    private boolean matches(ItemStack slip, BlockPos pos) {
        return target.equals(pos) && order.getLong("Destination") == pos.asLong()
                && proof.hasUUID("Claim") && order.getUUID("Claim").equals(proof.getUUID("Claim"))
                && h.getLevel().getBlockEntity(pos) == machine && ItemStack.matches(ticket(), slip);
    }

    private boolean retire(ItemStack slip) {
        if (!matches(slip, target) || !order.getString("State").equals("bound")
                || !ItemStack.matches(owner.getItem(0), slip)) return false;
        owner.removeItem(0, 1);
        order.putString("State", "retired");
        owner.setChanged();
        return true;
    }

    private boolean deliver(ItemStack slip, BlockPos pos) {
        if (!matches(slip, pos) || !"reserved".equals(proof.getString("State"))
                || !order.contains("Stock", 10)) return false;
        var stock = order.getCompound("Stock");
        if (stock.getInt("PureMb") != 625 || stock.getInt("Charge") != 125) return false;
        balance(0, 0);
        // Preserve the reserved machine identity and import only the two validated scalars.
        var data = machine.saveWithFullMetadata(h.getLevel().registryAccess());
        data.putInt("PureMb", stock.getInt("PureMb"));
        data.putInt("Charge", stock.getInt("Charge"));
        machine.loadWithComponents(data, h.getLevel().registryAccess());
        proof = machine.getPersistentData();
        proof.putString("State", "installed");
        machine.setChanged();
        return true;
    }

    private void balance(int water, int charge) {
        var tag = machine.saveWithFullMetadata(h.getLevel().registryAccess());
        h.assertTrue(tag.getInt("PureMb") == water && tag.getInt("Charge") == charge
                && machine.getEnergyStored() == charge, "Stock mismatch " + tag);
    }

    private void check(boolean retired, boolean installed, boolean spent) {
        h.assertTrue(matches(ticket(), target) && (retired ? "retired" : "bound").equals(order.getString("State"))
                && (installed ? "installed" : "reserved").equals(proof.getString("State"))
                && (retired ? owner.isEmpty() : ItemStack.matches(ticket(), owner.getItem(0)))
                && order.contains("Stock") != spent && ledger.remaining(district) == (spent ? 7250 : 7375),
                "Wrong split image");
        balance(installed && !spent ? 625 : 0, installed && !spent ? 125 : 0);
        h.assertTrue(!machine.canReceive() && h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK,
                target, Direction.DOWN).drain(1, EXECUTE).isEmpty(), "Unsettled access");
    }

    private boolean present(ItemStack slip, BlockPos pos) {
        return "bound".equals(order.getString("State")) && ItemStack.matches(owner.getItem(0), slip)
                && deliver(slip, pos);
    }

    private void recover() {
        h.assertTrue(!present(ticket(), target), "External replay before reconciliation");
        var id = proof.getUUID("Claim");
        proof.putUUID("Claim", UUID.randomUUID());
        h.assertTrue(!deliver(ticket(), target) && !retire(ticket()), "Wrong identity");
        proof.putUUID("Claim", id);
        h.assertTrue(!deliver(ticket(), target.east()) && !deliver(new ItemStack(Items.PAPER), target), "Replay");
        if ("reserved".equals(proof.getString("State"))) h.assertTrue(deliver(ticket(), target), "Install");
        if ("bound".equals(order.getString("State"))) h.assertTrue(retire(ticket()), "Retire");
        h.assertTrue(!retire(ticket()) && !deliver(ticket(), target), "Duplicate");
    }

    private void spend() {
        check(true, true, false);
        order.remove("Stock");
        owner.setChanged();
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        var out = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, target, Direction.DOWN);
        h.assertTrue(FluidStack.matches(out.drain(1000, EXECUTE), ShelterInlet.pure(625))
                && ledger.transfer(district, District.Stage.OPEN, machine) == 125
                && ledger.transfer(district, District.Stage.OPEN, machine) == 0
                && FluidStack.matches(out.drain(1000, EXECUTE), ShelterInlet.pure(125))
                && out.drain(1, EXECUTE).isEmpty(), "Wrong delivery");
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        check(true, true, true);
    }

    static void run(GameTestHelper h, String phase, Path root) {
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        var pos = new BlockPos(264, 72, 8);
        var a = new InletSplit(h, pos, phase.equals("split"));
        var b = new InletSplit(h, pos.south(1024), phase.equals("split"));
        switch (phase) {
            case "split" -> {
                a.check(false, false, false);
                b.check(false, false, false);
                FoodCrashGameTest.flush(h);
                h.assertTrue(a.retire(a.ticket()) && b.present(b.ticket(), b.target), "Half writes");
                FoodCrashGameTest.flush(h);
                h.assertTrue(a.deliver(a.ticket(), a.target) && b.retire(b.ticket()), "Late writes");
                FoodCrashGameTest.cut(root, phase, 86);
            }
            case "repair", "resume" -> {
                a.check(true, phase.equals("resume"), false);
                b.check(false, true, false);
                a.recover();
                a.check(true, true, false);
                FoodCrashGameTest.flush(h);
                b.recover();
                b.check(true, true, false);
                if (phase.equals("repair")) FoodCrashGameTest.cut(root, phase, 87);
                FoodCrashGameTest.flush(h);
                a.spend();
                b.spend();
            }
            case "verify" -> {
                for (var lane : new InletSplit[]{a, b}) {
                    lane.check(true, true, true);
                    lane.recover();
                    lane.check(true, true, true);
                }
            }
            default -> throw new IllegalArgumentException(phase);
        }
        FoodCrashGameTest.flush(h);
        com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} inlet water=1500 energy=1500 reserve=14500", phase);
        h.succeed();
    }
}
