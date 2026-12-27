package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_cold")
public final class InletColdBootGameTest {
    // Outside the test structure cleared when the second GameTest server starts.
    private static final BlockPos POS = new BlockPos(264, 72, 8);

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void inletWorldRestart(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && !ModList.get().isLoaded("thirstwastaken2")
                && ShelterInlet.pure(1).isEmpty(), "Requires an isolated provider-free GameTest server");
        String phase = System.getProperty("afterfall.coldBoot");
        boolean write = "write".equals(phase);
        h.assertTrue(write || "read".equals(phase), "Missing boot phase");
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        try {
            flag.set(false);
            level.getChunkAt(POS);
            if (write) {
                h.assertTrue(level.isEmptyBlock(POS), "Dirty fixture");
                level.setBlockAndUpdate(POS, ShelterInlet.BLOCK.get().defaultBlockState());
                var inlet = (ShelterInlet) level.getBlockEntity(POS);
                var seed = inlet.saveWithFullMetadata(level.registryAccess());
                seed.putInt("Charge", 500);
                seed.putInt("PureMb", 375);
                inlet.loadWithComponents(seed, level.registryAccess());
                inlet.setChanged();
            }
            h.assertTrue(level.getBlockState(POS).is(ShelterInlet.BLOCK.get())
                    && level.getBlockEntity(POS) instanceof ShelterInlet, "Saved inlet missing");
            var inlet = (ShelterInlet) level.getBlockEntity(POS);
            var energy = level.getCapability(Capabilities.EnergyStorage.BLOCK, POS, Direction.WEST);
            var output = level.getCapability(Capabilities.FluidHandler.BLOCK, POS, Direction.DOWN);
            h.assertTrue(energy == inlet && output != null && energy.getEnergyStored() == (write ? 500 : 537)
                    && energy.receiveEnergy(1, false) == 0, "Incorrect stored FE or disabled port");
            flag.set(true);
            if (write) h.assertTrue(energy.receiveEnergy(37, false) == 37, "Deposit rejected");
            h.assertTrue(energy.receiveEnergy(1, true) == 1 && output.drain(250, FluidAction.EXECUTE).isEmpty(),
                    "Inactive port or ungraded draw");
            var saved = inlet.saveWithFullMetadata(level.registryAccess());
            h.assertTrue(saved.getInt("Charge") == 537 && saved.getInt("PureMb") == 375, "Reserve changed");
        } finally {
            flag.set(previous);
        }
        if (write) {
            // Finish the disposable runner's ticket cleanup before persisting its single-test world.
            for (long ticket : level.getForcedChunks().toLongArray()) {
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            }
            level.getServer().saveEverything(true, true, true);
        }
        com.mojang.logging.LogUtils.getLogger().info("AF_COLD_BOOT {} charge=537 pureMb=375", phase);
        h.succeed();
    }
}
