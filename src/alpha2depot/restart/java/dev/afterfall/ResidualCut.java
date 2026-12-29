package dev.afterfall;

import java.nio.file.Path;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.fluids.FluidStack;

/** One synchronous interruption in the disposable settle boot. No saved-state repair. */
final class ResidualCut {
    static final boolean ENABLED = "true".equals(System.getenv("AF_RESIDUAL_CUT"));

    static void partial(GameTestHelper h, ReclamationTanks unit, SharedWater shared) {
        ResidualLimit.audit(unit, 0, 27);
        shared.audit(1000, 8000, false);
        h.assertTrue(!unit.process(0, 0, 280), "Reopened partial export accepted");
        LogUtils.getLogger().info("AF_RESIDUAL_CUT restored source=7973 destination=27 clean=1000");
    }

    private static void requireDisposableBoot(GameTestHelper h) {
        requireDisposableBoot(h, "settle");
    }

    private static void requireDisposableBoot(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var server = level.getServer();
        var root = Path.of(System.getenv("RUNNER_TEMP"), "depot-restart", phase, "world");
        if (!ENABLED || !ResidualLimit.ENABLED || !phase.equals(System.getProperty("afterfall.depotBoot"))
                || !"true".equals(System.getenv("GITHUB_ACTIONS"))
                || !"github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                || !(server instanceof GameTestServer) || level != server.overworld()
                || !root.isAbsolute() || !server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(root.normalize()))
            throw new IllegalStateException("Unexpected interruption target");
    }

    static void afterAck(GameTestHelper h) {
        if (!ResidualAck.ENABLED || !ResidualAck.DURABLE) throw new IllegalStateException("Wrong interruption");
        requireDisposableBoot(h, "acknowledge");
        saveWithoutTickets(h);
        System.err.println("AF_DURABLE crash acknowledged=2 revoked=2 exit=90");
        System.err.flush();
        Runtime.getRuntime().halt(90);
    }

    static void checkpointAck(GameTestHelper h) {
        if (!ResidualAck.ENABLED) throw new IllegalStateException("Wrong interruption");
        requireDisposableBoot(h, "release");
        saveWithoutTickets(h);
        if (ResidualFault.ENABLED) System.err.println("AF_FAULT crash missing=2 corrupt=2 repairs=0 exit=89");
        else System.err.println("AF_ACK crash repairs=2 revoked=2 ack=0 exit=89");
        System.err.flush();
        Runtime.getRuntime().halt(89);
    }

    static void checkpoint(GameTestHelper h) {
        requireDisposableBoot(h);
        saveWithoutTickets(h);
    }

    private static void saveWithoutTickets(GameTestHelper h) {
        var level = h.getLevel();
        // A hard stop skips finish() and ServerStoppingEvent. Do not persist this
        // boot's forced test region as the next boot's initial ticket set.
        var tickets = level.getForcedChunks().toLongArray();
        for (long ticket : tickets)
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        h.assertTrue(level.getForcedChunks().isEmpty(), "Test tickets remained at checkpoint");
        LaundryCut.flush(h);
        System.err.println("AF_RESIDUAL_CUT cleared=" + tickets.length + " remaining=0");
    }

    static void stopSplit(GameTestHelper h) {
        requireDisposableBoot(h);
        if (!"true".equals(System.getenv("AF_RESIDUAL_SPLIT"))) throw new IllegalStateException("Wrong profile");
        System.err.println("AF_SPLIT crash debitFirst=1 creditFirst=1 exit=88");
        System.err.flush();
        Runtime.getRuntime().halt(88);
    }

    static void interrupt(GameTestHelper h, ReclamationTanks unit, FluidStack moved) {
        requireDisposableBoot(h);
        var level = h.getLevel();
        var target = unit.pos(0, 3);
        var stored = level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,
                target, net.minecraft.core.Direction.UP);
        unit.stock(0, 2, ReclamationTanks.Stage.RESIDUAL, 7972);
        unit.stock(0, 3, ReclamationTanks.Stage.RESIDUAL, 27);
        h.assertTrue(moved.getAmount() == 1 && stored != null
                && FluidStack.isSameFluidSameComponents(moved, stored.getFluidInTank(0)), "Missing in-flight residual");
        System.err.println("AF_RESIDUAL_CUT source=7972 destination=27 inFlight=1 exit=88");
        System.err.flush();
        Runtime.getRuntime().halt(88);
    }
}
