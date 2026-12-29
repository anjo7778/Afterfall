package dev.afterfall;

import static dev.afterfall.ReclamationTanks.Stage.RESIDUAL;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;

/** Move old fluid into a dedicated witness tank. The substitute has matching contents but a different job. */
final class ResidualReplacement {
    static final boolean ENABLED = "true".equals(System.getenv("AF_RESIDUAL_REPLACE"));
    private static final String NEXT = "TrialSubstitute";

    static void swap(GameTestHelper h, BlockPos target, int amount) {
        var level = h.getLevel();
        var old = level.getBlockEntity(target);
        var record = old.getPersistentData().copy();
        var hold = target.south(4);
        var tanks = new LaundryReturn(h);
        h.assertTrue(level.isEmptyBlock(hold), "Occupied witness position");
        level.setBlockAndUpdate(hold, WaterRig.state("create:fluid_tank"));
        var removed = tanks.tank(target).drain(ReclamationTanks.marked(RESIDUAL, amount), EXECUTE);
        h.assertTrue(removed.getAmount() == amount && tanks.tank(target).getFluidInTank(0).isEmpty(), "Short evacuation");
        tanks.put(hold, removed);
        var next = UUID.randomUUID();
        var witness = level.getBlockEntity(hold);
        witness.getPersistentData().merge(record);
        witness.getPersistentData().putUUID(NEXT, next);
        witness.setChanged();
        h.assertTrue(level.removeBlock(target, false) && level.isEmptyBlock(target), "Target remained");
        level.setBlockAndUpdate(target, WaterRig.state("create:fluid_tank"));
        var fresh = level.getBlockEntity(target);
        h.assertTrue(fresh != null && fresh != old && old.isRemoved(), "Expected new tank");
        fresh.getPersistentData().merge(record);
        fresh.getPersistentData().putUUID(ResidualSplit.KEY, next);
        fresh.setChanged();
        tanks.put(target, ReclamationTanks.marked(RESIDUAL, amount));
    }

    static void check(GameTestHelper h, BlockPos source, BlockPos target, boolean debit) {
        var level = h.getLevel();
        var hold = target.south(4);
        var original = level.getBlockEntity(source).getPersistentData();
        var witness = level.getBlockEntity(hold).getPersistentData();
        var replacement = level.getBlockEntity(target).getPersistentData();
        var old = original.getUUID(ResidualSplit.KEY);
        var next = witness.getUUID(NEXT);
        h.assertTrue(!next.equals(old) && witness.getUUID(ResidualSplit.KEY).equals(old)
                && replacement.getUUID(ResidualSplit.KEY).equals(ResidualAck.ENABLED ? old : next), "Job changed");
        for (var tag : new net.minecraft.nbt.CompoundTag[]{original, witness, replacement})
            h.assertTrue(tag.getLong("TrialFrom") == source.asLong() && tag.getLong("TrialTo") == target.asLong()
                    && tag.contains(ResidualSplit.DONE, 1)
                    && tag.getBoolean(ResidualSplit.DONE) == (tag == original ? debit : !debit), "Receipt changed");
        var stock = new ShowerMeter(h);
        stock.stock(source, ReclamationTanks.marked(RESIDUAL, debit ? 7972 : 7973));
        for (var pos : new BlockPos[]{hold, target})
            stock.stock(pos, ReclamationTanks.marked(RESIDUAL, debit ? 27 : 28));
        h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(5)).isEmpty(), "Unexpected salvage");
    }
}
