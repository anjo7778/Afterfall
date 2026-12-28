package dev.afterfall;

import java.nio.file.Path;

import com.mojang.logging.LogUtils;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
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

    static void interrupt(GameTestHelper h, ReclamationTanks unit, FluidStack moved) {
        var level = h.getLevel();
        var server = level.getServer();
        var root = Path.of(System.getenv("RUNNER_TEMP"), "depot-restart", "settle", "world");
        if (!ENABLED || !ResidualLimit.ENABLED || !"settle".equals(System.getProperty("afterfall.depotBoot"))
                || !"true".equals(System.getenv("GITHUB_ACTIONS"))
                || !"github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                || !(server instanceof GameTestServer) || level != server.overworld()
                || !root.isAbsolute() || !server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(root.normalize()))
            throw new IllegalStateException("Unexpected interruption target");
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
