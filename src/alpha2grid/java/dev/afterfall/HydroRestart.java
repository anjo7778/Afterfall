package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** Three actual wheels, no seeded energy. Persist both the powered inlet and municipal meter. */
final class HydroRestart {
    private static final BlockPos GEN = new BlockPos(264, 72, 8);
    private static final BlockPos BASE = GEN.west();
    private static final District HOME = District.at(BASE.getX(), BASE.getZ());
    private final GameTestHelper h;
    private final MunicipalWater ledger;
    private final ShelterInlet inlet;
    private int drawn;

    HydroRestart(GameTestHelper helper, int pass) {
        h = helper;
        var level = h.getLevel();
        level.setChunkForced(GEN.getX() >> 4, GEN.getZ() >> 4, true);
        level.getChunkAt(GEN);
        ledger = MunicipalWater.get(level.getDataStorage());
        if (pass == 1) {
            h.assertTrue(level.isEmptyBlock(BASE) && level.isEmptyBlock(GEN), "Dirty hydro fixture");
            HydroGameTest.waterWheels(h, GEN);
            level.setBlockAndUpdate(BASE, ShelterInlet.BLOCK.get().defaultBlockState());
            level.setBlockAndUpdate(GEN, WaterRig.state("createaddition:alternator")
                    .setValue(BlockStateProperties.FACING, Direction.SOUTH));
        }
        inlet = (ShelterInlet) level.getBlockEntity(BASE);
        drawn = pass == 1 ? 0 : 250;
    }

    void run(int pass) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        var level = h.getLevel();
        int prior = pass == 1 ? 0 : 649;
        h.runAtTickTime(40, () -> {
            h.assertTrue(level.isEmptyBlock(GEN.south()), "Shaft unexpectedly present");
            audit(prior, pass == 1 ? 0 : 110);
            pay(pass == 1 ? 0 : 110);
            pay(0);
            audit(prior, 0);
        });
        h.runAtTickTime(80, () -> {
            audit(prior, 0);
            level.setBlockAndUpdate(GEN.south(), WaterRig.state("create:shaft")
                    .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        });
        for (int t = 90; t <= 130; t += 10) {
            int tick = t;
            h.runAtTickTime(tick, () -> {
                int generated = prior + (tick - 81) * 11;
                int amount = tick == 90 ? 99 : 110;
                audit(generated, amount);
                pay(amount);
                pay(0);
                audit(generated, 0);
            });
        }
        h.runAtTickTime(140, () -> {
            audit(prior + 649, 110);
            level.removeBlock(GEN.south(), false);
        });
        h.runAtTickTime(165, () -> {
            audit(prior + 649, 110);
            if (pass == 2) {
                pay(62);
                pay(0);
                audit(1298, 48);
            }
            var out = level.getCapability(Capabilities.FluidHandler.BLOCK, BASE, Direction.DOWN);
            h.assertTrue(FluidStack.matches(out.drain(250, EXECUTE), ShelterInlet.pure(250)), "Wrong draw");
            drawn += 250;
            if (pass == 2) {
                pay(48);
                pay(0);
            }
        });
        h.runAtTickTime(195, () -> {
            audit(prior + 649, pass == 1 ? 110 : 0);
            flag.set(previous);
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_GRID PASS {} hydro generated={} charged={} drawn={} remaining={}",
                    pass, prior + 649, inlet.getEnergyStored(), drawn, ledger.remaining(HOME));
            h.succeed();
        });
    }

    private void pay(int expected) {
        int moved = ledger.transfer(HOME, District.Stage.OPEN, inlet);
        h.assertTrue(moved == expected, "Expected " + expected + " mB, got " + moved);
    }

    private void audit(int generated, int charge) {
        var level = h.getLevel();
        var source = level.getCapability(Capabilities.EnergyStorage.BLOCK, GEN, Direction.WEST);
        var outlet = level.getCapability(Capabilities.FluidHandler.BLOCK, BASE, Direction.DOWN);
        var stored = outlet.getFluidInTank(0);
        int used = MunicipalWater.RESERVE - ledger.remaining(HOME);
        LogUtils.getLogger().info("AF_LOAD expected={} buffer={} charge={} paid={} stock={} drawn={}",
                generated, source.getEnergyStored(), inlet.getEnergyStored(), used, stored.getAmount(), drawn);
        h.assertTrue(source.getEnergyStored() == 0 && inlet.getEnergyStored() == charge
                && used + charge == generated && used >= drawn
                && FluidStack.matches(stored, ShelterInlet.pure(used - drawn)), "Generation or meter imbalance");
    }
}
