package dev.afterfall;

import static dev.afterfall.LaundryController.*;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Same-chunk controlled retirement. Interrupt after saving overflow but before saving the bulk drain. */
final class LaundryEvacuation {
    static final boolean ENABLED = "true".equals(System.getenv("AF_EVAC_CUT"));
    private static final String STAGE = "TrialEvacuationStage";
    private static final String BINDING = "TrialEvacuationController";

    private static BlockEntity record(GameTestHelper h) {
        return h.getLevel().getBlockEntity(BASE.below());
    }

    private static boolean bound(GameTestHelper h, String stage) {
        var data = record(h).getPersistentData();
        var overflow = h.getLevel().getBlockEntity(EXTRA).getPersistentData();
        return stage.equals(data.getString(STAGE)) && data.hasUUID(ID) && overflow.hasUUID(BINDING)
                && data.getUUID(ID).equals(overflow.getUUID(BINDING));
    }

    private static void stage(GameTestHelper h, String value) {
        record(h).getPersistentData().putString(STAGE, value);
        record(h).setChanged();
    }

    private static boolean park(GameTestHelper h, LaundryCut rig) {
        if (record(h).getPersistentData().contains(STAGE) || !matches((LaundryPort) rig.tank(BASE))
                || !rig.stock(BASE, ShelterInlet.pure(8500)) || !rig.tank(EXTRA).getFluidInTank(0).isEmpty()
                || !rig.tank(BUFFER).getFluidInTank(0).isEmpty()
                || raw(rig, BUFFER).fill(ShelterInlet.pure(8000), FluidAction.SIMULATE) != 8000
                || !transfer(rig, BASE, EXTRA, 500)) return false;
        var overflow = h.getLevel().getBlockEntity(EXTRA);
        overflow.getPersistentData().putUUID(BINDING, record(h).getPersistentData().getUUID(ID));
        overflow.setChanged();
        stage(h, "parked");
        return true;
    }

    private static boolean drain(GameTestHelper h, LaundryCut rig) {
        if (!bound(h, "parked") || !matches((LaundryPort) rig.tank(BASE))
                || !rig.stock(BASE, ShelterInlet.pure(8000)) || !rig.stock(EXTRA, ShelterInlet.pure(500))
                || !rig.tank(BUFFER).getFluidInTank(0).isEmpty() || !transfer(rig, BASE, BUFFER, 8000)) return false;
        stage(h, "drained");
        return true;
    }

    static void interrupt(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        h.assertTrue("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")), "Hosted only");
        for (var p : new BlockPos[]{TOP, EXTRA, BUFFER, BASE.below()})
            h.assertTrue(level.getChunkAt(BASE) == level.getChunkAt(p), "Separate custody chunk");
        h.assertTrue(park(h, rig) && bound(h, "parked"), "Overflow checkpoint");
        for (long ticket : level.getForcedChunks().toLongArray()) {
            var pos = new ChunkPos(ticket);
            level.setChunkForced(pos.x, pos.z, false);
        }
        LaundryCut.flush(h);
        h.assertTrue(drain(h, rig) && level.getChunkAt(BASE).isUnsaved()
                && rig.stock(BUFFER, ShelterInlet.pure(8000)) && rig.tank(TOP).getFluidInTank(0).isEmpty()
                && rig.stock(EXTRA, ShelterInlet.pure(500)), "Volatile bulk transfer");
        System.err.println("AF_EVAC_CUT overflow=500 volatile=8000 exit=86");
        System.err.flush();
        Runtime.getRuntime().halt(86);
    }

    static void resume(GameTestHelper h, LaundryCut rig) {
        h.assertTrue(bound(h, "parked") && !park(h, rig) && rig.stock(TOP, ShelterInlet.pure(8000))
                && rig.stock(EXTRA, ShelterInlet.pure(500)) && rig.tank(BUFFER).getFluidInTank(0).isEmpty()
                && !LaundryPort.owner(rig), "Unexpected checkpoint");
        LaundryPort.probe(h, LaundryPort.ports(h), true);
        LaundryPort.probe(h, ports(h, EXTRA), true);
        for (var p : ports(h, BUFFER)) for (var action : FluidAction.values())
            h.assertTrue(p.fill(ShelterInlet.pure(1), action) == 0 && p.drain(1, action).isEmpty(), "Buffer leak");
        h.assertTrue(drain(h, rig) && !drain(h, rig) && rig.tank(TOP).getFluidInTank(0).isEmpty(), "Repeated bulk debit");
        LogUtils.getLogger().info("AF_EVAC_CUT resumed=8000 overflow=500 extraDebit=0");
    }

    static boolean recover(GameTestHelper h, LaundryCut rig) {
        if (!bound(h, "drained") || h.getLevel().isEmptyBlock(BASE) || matches((LaundryPort) rig.tank(BASE))
                || !rig.stock(EXTRA, ShelterInlet.pure(500)) || rig.tank(BASE).getTankCapacity(0) != 16000
                || !rig.stock(BASE, ShelterInlet.pure(8000)) || !transfer(rig, EXTRA, BASE, 500)) return false;
        stage(h, "restored");
        return true;
    }

    static void verify(GameTestHelper h, LaundryCut rig, boolean split) {
        h.assertTrue(bound(h, split ? "drained" : "restored")
                && !park(h, rig) && !drain(h, rig) && !recover(h, rig), "Evacuation replay");
    }
}
