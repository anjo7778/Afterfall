package dev.afterfall;

import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/** Reverse split for one exclusive refill. Never infer custody from equal tank balances. */
final class LaundryDestinationFirst {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DEST_FIRST"));
    private static final String PLAN = "TrialStandbyReservation";
    private static final String CREDIT = "TrialReplacementCredit";

    static void reserve(GameTestHelper h, LaundryCut rig) {
        var source = h.getLevel().getBlockEntity(LaundrySwap.STANDBY);
        var record = LaundryCross.ledger(h, rig);
        var reservation = new CompoundTag();
        reservation.putUUID("Source", UUID.randomUUID());
        reservation.putUUID("Target", LaundryCross.target(h, rig));
        reservation.putLong("From", LaundrySwap.STANDBY.asLong());
        reservation.putLong("To", rig.feed.asLong());
        h.assertTrue(rig.stock(LaundrySwap.STANDBY, ShelterInlet.pure(500)), "Unreserved volume");
        reservation.put("Water", rig.tank(LaundrySwap.STANDBY).getFluidInTank(0).save(h.getLevel().registryAccess()));
        source.getPersistentData().put(PLAN, reservation.copy());
        record.getPersistentData().put(PLAN, reservation.copy());
        source.setChanged();
        record.setChanged();
    }

    static void witness(GameTestHelper h, LaundryCut rig) {
        var record = LaundryCross.ledger(h, rig);
        var plan = record.getPersistentData().getCompound(PLAN);
        var source = h.getLevel().getBlockEntity(LaundrySwap.STANDBY).getPersistentData();
        h.assertTrue(source.contains(LaundryCross.DEBIT) && source.getCompound(PLAN).equals(plan)
                && rig.tank(LaundrySwap.STANDBY).getFluidInTank(0).isEmpty()
                && rig.stock(rig.feed, ShelterInlet.pure(500)), "Credit not backed by debit");
        record.getPersistentData().put(CREDIT, plan.copy());
        record.setChanged();
    }

    private static boolean retire(GameTestHelper h, LaundryCut rig, UUID request) {
        var level = h.getLevel();
        var record = LaundryCross.ledger(h, rig);
        var source = level.getBlockEntity(LaundrySwap.STANDBY).getPersistentData();
        var plan = source.getCompound(PLAN);
        var dest = record.getPersistentData();
        var water = FluidStack.parseOptional(level.registryAccess(), plan.getCompound("Water"));
        if (source.contains(LaundryCross.DEBIT) || !plan.hasUUID("Source") || !plan.hasUUID("Target")
                || !request.equals(plan.getUUID("Target")) || !request.equals(LaundryCross.target(h, rig))
                || !plan.equals(dest.getCompound(PLAN)) || !plan.equals(dest.getCompound(CREDIT))
                || plan.getLong("To") != rig.feed.asLong() || plan.getLong("From") != LaundrySwap.STANDBY.asLong()
                || !dest.hasUUID(LaundryCross.CLAIM) || !dest.getUUID(LaundryCross.CLAIM).equals(request)
                || !ItemStack.matches(record.getItem(0), rig.order(false))
                || !ItemStack.matches(rig.barrel().getItem(1), rig.order(false))
                || !rig.stock(LaundrySwap.EVACUATED, ShelterInlet.pure(500))
                || water.getAmount() != 500 || !FluidStack.isSameFluidSameComponents(water, ShelterInlet.pure(500))
                || !rig.stock(LaundrySwap.STANDBY, water) || !rig.stock(rig.feed, water)) return false;
        var tank = level.getBlockEntity(rig.feed).getPersistentData();
        if (!tank.hasUUID(LaundrySwap.ID) || !request.equals(tank.getUUID(LaundrySwap.ID))) return false;
        // Finish the original debit only. The bound replacement is already full.
        LaundryCross.debit(h, rig);
        return true;
    }

    static void check(GameTestHelper h, LaundryCut rig, boolean recover) {
        var level = h.getLevel();
        var id = LaundryCross.target(h, rig);
        var data = level.getBlockEntity(LaundrySwap.STANDBY).getPersistentData();
        if (recover) {
            h.assertTrue(!data.contains(LaundryCross.DEBIT) && rig.stock(rig.feed, ShelterInlet.pure(500))
                    && rig.stock(LaundrySwap.STANDBY, ShelterInlet.pure(500))
                    && rig.stock(LaundrySwap.EVACUATED, ShelterInlet.pure(500)), "Missing duplicate image");
            LaundryPort.probe(h, LaundryPort.ports(h), true);
            h.assertTrue(!LaundryPort.owner(rig), "Disputed wash ran");
            h.assertTrue(!retire(h, rig, UUID.randomUUID()), "Wrong request");
            var actual = data.getCompound(PLAN).copy();
            var unrelated = actual.copy();
            unrelated.putUUID("Source", UUID.randomUUID());
            data.put(PLAN, unrelated);
            h.assertTrue(!retire(h, rig, id) && rig.stock(LaundrySwap.STANDBY, ShelterInlet.pure(500)),
                    "Unrelated stock charged");
            data.put(PLAN, actual);
            h.assertTrue(retire(h, rig, id), "Matching debit refused");
            LogUtils.getLogger().info("AF_DEST_FIRST stale=500 retired=500 credit=0 mismatch=denied");
        }
        h.assertTrue(data.contains(LaundryCross.DEBIT) && !retire(h, rig, id)
                && !LaundryCross.restore(h, rig, id), "Duplicate resolution");
        LaundrySwap.audit(h, rig, true);
    }
}
