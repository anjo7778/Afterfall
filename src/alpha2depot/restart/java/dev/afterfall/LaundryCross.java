package dev.afterfall;

import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Single reserved replacement, source chunk saved first. Never use the disputed evacuation as supply. */
final class LaundryCross {
    static final boolean ENABLED = "true".equals(System.getenv("AF_SWAP_CROSS"));
    static final String JOB = "TrialRefill", DEBIT = "TrialDebit", CLAIM = "TrialReceived";

    static boolean protectedTank(BlockPos p) {
        return ENABLED && (p.equals(LaundrySwap.STANDBY) || p.equals(LaundrySwap.EVACUATED));
    }

    static void seed(LaundryCut rig, BlockPos p, FluidStack water) {
        if (!ENABLED) {
            rig.fill(p, water);
            return;
        }
        var port = (LaundryPort) rig.tank(p);
        if (water.getAmount() != 500 || port.original.fill(water, FluidAction.EXECUTE) != 500)
            throw new IllegalStateException("Short reserve");
    }

    static BarrelBlockEntity ledger(GameTestHelper h, LaundryCut rig) {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(rig.feed.below());
    }

    static void plan(GameTestHelper h, LaundryCut rig) {
        h.assertTrue(h.getLevel().getChunkAt(rig.feed) != h.getLevel().getChunkAt(LaundrySwap.STANDBY),
                "Expected separate chunks");
        var record = ledger(h, rig);
        record.getPersistentData().putUUID(JOB, UUID.randomUUID());
        if (LaundryDestinationFirst.ENABLED) LaundryDestinationFirst.reserve(h, rig);
        record.setChanged();
    }

    static UUID target(GameTestHelper h, LaundryCut rig) {
        return ledger(h, rig).getPersistentData().getUUID(JOB);
    }

    static FluidStack debit(GameTestHelper h, LaundryCut rig) {
        var source = (LaundryPort) rig.tank(LaundrySwap.STANDBY);
        var data = source.entity.getPersistentData();
        h.assertTrue(!data.contains(DEBIT) && rig.stock(LaundrySwap.STANDBY, ShelterInlet.pure(500)), "Already drawn");
        var water = source.original.drain(ShelterInlet.pure(500), FluidAction.EXECUTE);
        h.assertTrue(water.getAmount() == 500 && FluidStack.isSameFluidSameComponents(water, ShelterInlet.pure(500)),
                "Refill mismatch");
        var receipt = new CompoundTag();
        receipt.putUUID(JOB, target(h, rig));
        receipt.putLong("Destination", rig.feed.asLong());
        receipt.put("Fluid", water.save(h.getLevel().registryAccess()));
        data.put(DEBIT, receipt);
        source.entity.setChanged();
        return water;
    }

    static void claim(GameTestHelper h, LaundryCut rig) {
        var record = ledger(h, rig);
        h.assertTrue(!record.getPersistentData().contains(CLAIM), "Repeated claim");
        record.getPersistentData().putUUID(CLAIM, target(h, rig));
        if (LaundryDestinationFirst.ENABLED) LaundryDestinationFirst.witness(h, rig);
        record.setChanged();
    }

    static boolean restore(GameTestHelper h, LaundryCut rig, UUID id) {
        var level = h.getLevel();
        var record = ledger(h, rig);
        var receipt = level.getBlockEntity(LaundrySwap.STANDBY).getPersistentData().getCompound(DEBIT);
        var water = FluidStack.parseOptional(level.registryAccess(), receipt.getCompound("Fluid"));
        if (!receipt.hasUUID(JOB) || !receipt.getUUID(JOB).equals(id) || !target(h, rig).equals(id)
                || receipt.getLong("Destination") != rig.feed.asLong() || record.getPersistentData().contains(CLAIM)
                || !level.isEmptyBlock(rig.feed) || !rig.tank(LaundrySwap.STANDBY).getFluidInTank(0).isEmpty()
                || !ItemStack.matches(record.getItem(0), rig.order(false))
                || !rig.stock(LaundrySwap.EVACUATED, ShelterInlet.pure(500))
                || water.getAmount() != 500 || !FluidStack.isSameFluidSameComponents(water, ShelterInlet.pure(500)))
            return false;
        level.setBlockAndUpdate(rig.feed, WaterRig.state("create:fluid_tank"));
        var replacement = (LaundryPort) rig.tank(rig.feed);
        replacement.entity.getPersistentData().putUUID(LaundrySwap.ID, id);
        replacement.entity.setChanged();
        h.assertTrue(replacement.original.fill(water, FluidAction.EXECUTE) == 500, "Short replay");
        claim(h, rig);
        return true;
    }

    static void interrupt(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        h.assertTrue(level.getChunkAt(LaundrySwap.STANDBY).isUnsaved(), "Missing debit write");
        if (LaundryDestinationFirst.ENABLED) {
            level.getChunkAt(LaundrySwap.STANDBY).setUnsaved(false);
            LaundryCut.flush(h);
            System.err.println("AF_DEST_FIRST destination saved source omitted exit=86");
            return;
        }
        level.getChunkAt(rig.feed).setUnsaved(false);
        LaundryCut.flush(h);
        System.err.println("AF_SWAP_CROSS source saved destination omitted exit=86");
    }

    static void check(GameTestHelper h, LaundryCut rig, boolean recover) {
        var level = h.getLevel();
        for (var p : new BlockPos[]{LaundrySwap.STANDBY, LaundrySwap.EVACUATED})
            for (var side : new Direction[]{null, Direction.UP, Direction.DOWN, Direction.NORTH,
                    Direction.SOUTH, Direction.WEST, Direction.EAST}) {
                var port = level.getCapability(Capabilities.FluidHandler.BLOCK, p, side);
                h.assertTrue(port instanceof LaundryPort, "Unprotected reserve");
                for (var mode : FluidAction.values())
                    h.assertTrue(port.fill(ShelterInlet.pure(1), mode) == 0 && port.drain(1, mode).isEmpty()
                            && port.drain(ShelterInlet.pure(1), mode).isEmpty(), "Reserve accessible");
            }
        if (LaundryDestinationFirst.ENABLED) {
            LaundryDestinationFirst.check(h, rig, recover);
            return;
        }
        UUID id = target(h, rig);
        if (recover) {
            h.assertTrue(level.isEmptyBlock(rig.feed) && rig.tank(LaundrySwap.STANDBY).getFluidInTank(0).isEmpty()
                    && rig.stock(LaundrySwap.EVACUATED, ShelterInlet.pure(500)), "Unexpected split");
            h.assertTrue(!restore(h, rig, UUID.randomUUID()) && restore(h, rig, id), "Receipt check");
            LogUtils.getLogger().info("AF_SWAP_CROSS missing=500 restored=500 wrong=denied");
        }
        h.assertTrue(!restore(h, rig, id) && ledger(h, rig).getPersistentData().getUUID(CLAIM).equals(id)
                && level.getBlockEntity(rig.feed).getPersistentData().getUUID(LaundrySwap.ID).equals(id), "Replay");
        LaundrySwap.audit(h, rig, true);
    }
}
