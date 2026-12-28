package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.fluids.FluidStack;

/** One destination-first repair interrupted after debit persistence and before acknowledgement persistence. */
final class LaundryAck {
    static final boolean ENABLED = "true".equals(System.getenv("AF_WASH_ACK"));
    private static final String ACK = "TrialReceiptAcknowledged";

    private static boolean acknowledge(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        var source = level.getBlockEntity(LaundrySwap.STANDBY).getPersistentData();
        var record = LaundryCross.ledger(h, rig);
        var destination = record.getPersistentData();
        var id = LaundryCross.target(h, rig);
        var debit = source.getCompound(LaundryCross.DEBIT);
        var plan = source.getCompound(LaundryDestinationFirst.PLAN);
        var water = FluidStack.parseOptional(level.registryAccess(), debit.getCompound("Fluid"));
        if (destination.contains(ACK) || !plan.hasUUID("Source") || !plan.hasUUID("Target")
                || !plan.getUUID("Target").equals(id) || !plan.equals(destination.getCompound(LaundryDestinationFirst.PLAN))
                || !plan.equals(destination.getCompound(LaundryDestinationFirst.CREDIT))
                || !plan.getCompound("Water").equals(debit.getCompound("Fluid"))
                || !debit.hasUUID(LaundryCross.JOB) || !id.equals(debit.getUUID(LaundryCross.JOB))
                || debit.getLong("Destination") != rig.feed.asLong() || plan.getLong("To") != rig.feed.asLong()
                || plan.getLong("From") != LaundrySwap.STANDBY.asLong() || !destination.hasUUID(LaundryCross.CLAIM)
                || !id.equals(destination.getUUID(LaundryCross.CLAIM))
                || !id.equals(level.getBlockEntity(rig.feed).getPersistentData().getUUID(LaundrySwap.ID))
                || !rig.tank(LaundrySwap.STANDBY).getFluidInTank(0).isEmpty()
                || water.getAmount() != 500 || !FluidStack.isSameFluidSameComponents(water, ShelterInlet.pure(500))
                || !rig.stock(rig.feed, water) || !rig.stock(LaundrySwap.EVACUATED, water)) return false;
        destination.putUUID(ACK, id);
        record.setChanged();
        return true;
    }

    static void run(GameTestHelper h, LaundryCut rig, String phase) {
        var level = h.getLevel();
        var destination = LaundryCross.ledger(h, rig).getPersistentData();
        var id = LaundryCross.target(h, rig);
        boolean settle = phase.equals("settle");
        LaundryCross.check(h, rig, settle);
        if (settle) {
            h.assertTrue("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                    && "true".equals(System.getenv("GITHUB_ACTIONS")), "Hosted only");
            for (long ticket : level.getForcedChunks().toLongArray()) {
                var pos = new ChunkPos(ticket);
                level.setChunkForced(pos.x, pos.z, false);
            }
            h.assertTrue(!destination.contains(ACK) && level.getChunkAt(LaundrySwap.STANDBY).isUnsaved(),
                    "Expected pending debit");
            LaundryCut.flush(h);
            h.assertTrue(acknowledge(h, rig) && level.getChunkAt(rig.feed).isUnsaved(), "Expected volatile ack");
            System.err.println("AF_WASH_ACK debit=500 persisted ack=volatile exit=87");
            System.err.flush();
            Runtime.getRuntime().halt(87);
        }
        if (phase.equals("release")) {
            h.assertTrue(!destination.contains(ACK) && acknowledge(h, rig), "Missing ack recovery");
        } else {
            h.assertTrue(phase.equals("verify") && destination.hasUUID(ACK), "Ack not persisted");
        }
        h.assertTrue(destination.getUUID(ACK).equals(id) && !acknowledge(h, rig), "Ack replay");
        LaundryCross.check(h, rig, false);
        LogUtils.getLogger().info("AF_WASH_ACK PASS {} extraDebit=0 extraCredit=0 held=1", phase);
    }
}
