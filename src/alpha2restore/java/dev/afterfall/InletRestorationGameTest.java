package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_restore")
public final class InletRestorationGameTest {
    private static final BlockPos POS = new BlockPos(264, 72, 8);

    static void pure(GameTestHelper h, FluidStack stack, int amount) {
        var grade = BuiltInRegistries.DATA_COMPONENT_TYPE.get(ResourceLocation.parse("thirstwastaken2:water_purity"));
        h.assertTrue(grade != null && stack.getFluid() == Fluids.WATER && stack.getAmount() == amount
                && Integer.valueOf(3).equals(stack.get(grade)) && FluidStack.matches(stack, ShelterInlet.pure(amount)),
                "Expected grade 3 freshwater, mB=" + amount);
    }

    static void stock(GameTestHelper h, ShelterInlet inlet, int charge, int water) {
        var tag = inlet.saveWithFullMetadata(h.getLevel().registryAccess());
        h.assertTrue(tag.contains("Charge", 3) && tag.contains("PureMb", 3)
                && tag.getInt("Charge") == charge && inlet.getEnergyStored() == charge && tag.getInt("PureMb") == water,
                "Incorrect saved stock " + tag);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 600)
    public static void restore(GameTestHelper h) {
        var level = h.getLevel();
        String phase = System.getProperty("afterfall.waterCheck");
        boolean absent = "absent".equals(phase);
        h.assertTrue(level.getServer() instanceof GameTestServer && !ModList.get().isLoaded("create")
                && ModList.get().isLoaded("thirstwastaken2") != absent, "Wrong profile");
        if ("true".equals(System.getenv("AF_INLET_REMOVAL"))) {
            level.setChunkForced(POS.getX() >> 4, POS.getZ() >> 4, true);
            level.getChunkAt(POS);
            int start = "true".equals(System.getenv("AF_INLET_CLAIM")) && phase.equals("fill") ? 340 : 40;
            h.runAtTickTime(start, () -> check(h, phase, absent));
        } else check(h, phase, absent);
    }

    private static void check(GameTestHelper h, String phase, boolean absent) {
        var level = h.getLevel();
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        try {
            flag.set(false);
            level.getChunkAt(POS);
            if ("true".equals(System.getenv("AF_INLET_REMOVAL"))) {
                if ("true".equals(System.getenv("AF_INLET_CLAIM"))) new InletClaim(h).run(phase);
                else new InletRemoval(h).run(phase);
            } else {
            if ("fill".equals(phase)) {
                h.assertTrue(level.isEmptyBlock(POS), "Reused fixture");
                level.setBlockAndUpdate(POS, ShelterInlet.BLOCK.get().defaultBlockState());
            }
            h.assertTrue(level.getBlockEntity(POS) instanceof ShelterInlet, "Missing inlet on " + phase);
            var inlet = (ShelterInlet) level.getBlockEntity(POS);
            var fe = level.getCapability(Capabilities.EnergyStorage.BLOCK, POS, Direction.WEST);
            var in = level.getCapability(Capabilities.FluidHandler.BLOCK, POS, Direction.UP);
            var out = level.getCapability(Capabilities.FluidHandler.BLOCK, POS, Direction.DOWN);
            h.assertTrue(fe == inlet && in != null && out != null && fe.receiveEnergy(1, false) == 0
                    && out.drain(1, EXECUTE).isEmpty(), "Disabled ports");
            flag.set(true);
            if ("true".equals(System.getenv("AF_INLET_BROWNOUT"))) {
                InletBrownout.run(h, phase, inlet, fe, in, out);
            } else {
                switch (phase) {
                    case "fill" -> {
                        stock(h, inlet, 0, 0);
                        h.assertTrue(fe.receiveEnergy(875, false) == 875, "Initial charge");
                        var water = ShelterInlet.pure(375);
                        pure(h, water, 375);
                        h.assertTrue(in.fill(water, SIMULATE) == 375, "Preview");
                        stock(h, inlet, 875, 0);
                        h.assertTrue(in.fill(water, EXECUTE) == 375, "Deposit");
                        pure(h, out.getFluidInTank(0), 375);
                    }
                    case "absent" -> {
                        stock(h, inlet, 500, 375);
                        h.assertTrue(ShelterInlet.pure(1).isEmpty() && fe.receiveEnergy(1, true) == 1
                                && in.fill(new FluidStack(Fluids.WATER, 125), EXECUTE) == 0 && inlet.importPure(125) == 0
                                && out.getFluidInTank(0).isEmpty() && out.drain(250, SIMULATE).isEmpty()
                                && out.drain(250, EXECUTE).isEmpty(), "Unavailable grade exposed or accepted");
                        // Dirty the actual inlet to force a new save while the component is unavailable.
                        h.assertTrue(fe.receiveEnergy(37, false) == 37, "Missing-provider charge");
                    }
                    case "restore" -> {
                        stock(h, inlet, 537, 375);
                        pure(h, out.getFluidInTank(0), 375);
                        pure(h, out.drain(250, SIMULATE), 250);
                        stock(h, inlet, 537, 375);
                        pure(h, out.drain(250, EXECUTE), 250);
                        stock(h, inlet, 537, 125);
                        pure(h, out.drain(250, EXECUTE), 125);
                        h.assertTrue(out.drain(1, EXECUTE).isEmpty(), "Repeated withdrawal");
                    }
                    case "empty" -> {
                        pure(h, ShelterInlet.pure(1), 1);
                        h.assertTrue(out.getFluidInTank(0).isEmpty() && out.drain(1, EXECUTE).isEmpty(), "Reserve replay");
                    }
                    default -> throw new IllegalStateException("Unknown phase");
                }
                int charge = "fill".equals(phase) ? 500 : 537;
                int water = "fill".equals(phase) || absent ? 375 : 0;
                stock(h, inlet, charge, water);
                LogUtils.getLogger().info("AF_RESTORE PASS {} charge={} pureMb={}", phase, charge, water);
            }
            }
        } finally {
            flag.set(previous);
        }
        for (long ticket : level.getForcedChunks().toLongArray()) {
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        }
        level.getServer().saveEverything(true, true, true);
        h.succeed();
    }
}
