package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class MunicipalWaterGameTest {
    private MunicipalWaterGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void sharedDistrictSupply(GameTestHelper h) throws IOException {
        var world = h.getLevel();
        var registries = world.registryAccess();
        var dir = Files.createTempDirectory("af2-water-");
        var file = dir.resolve(MunicipalWater.FILE + ".dat");
        dir.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        var storage = new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), registries);
        var ledger = MunicipalWater.get(storage);
        var home = District.at(-1, 0);
        var neighbor = District.at(0, 0);
        var open = District.Stage.OPEN;
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        world.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
        world.setBlockAndUpdate(pos.east(), ShelterInlet.BLOCK.get().defaultBlockState());
        var a = (ShelterInlet) world.getBlockEntity(pos);
        var b = (ShelterInlet) world.getBlockEntity(pos.east());
        var outlet = world.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
        h.assertTrue(ledger.transfer(home, open, a) == 0 && !ledger.isDirty(), "unpowered request");
        a.receiveEnergy(375, false);
        world.setBlockAndUpdate(pos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        h.assertTrue(ledger.transfer(home, open, a) == 0 && a.getEnergyStored() == 375, "closed valve");
        world.setBlockAndUpdate(pos.west(), Blocks.AIR.defaultBlockState());
        h.assertTrue(ledger.transfer(home, open, a) == 375 && ledger.isDirty(), "partial power debit");
        a.receiveEnergy(1000, false);
        h.assertTrue(ledger.transfer(home, open, a) == 625 && ledger.transfer(home, open, a) == 0
                && a.getEnergyStored() == 375 && ledger.remaining(home) == 7000, "overflow debit");
        b.receiveEnergy(750, false);
        h.assertTrue(ledger.transfer(home, open, b) == 750 && ledger.remaining(home) == 6250
                && ledger.remaining(neighbor) == 8000, "district isolation");
        h.assertTrue(outlet.drain(500, EXECUTE).getAmount() == 500, "stored draw");
        for (var stage : new District.Stage[]{District.Stage.STRAINED, District.Stage.ISOLATED, District.Stage.OFFLINE}) {
            h.assertTrue(ledger.transfer(home, stage, a) == 0 && ledger.remaining(home) == 6250
                    && a.getEnergyStored() == 375, "import during " + stage);
        }
        h.assertTrue(a.importPure(375) == 375 && outlet.drain(1000, EXECUTE).getAmount() == 875
                && ledger.remaining(home) == 6250, "local supply during outage");
        var malformed = ledger.save(new CompoundTag(), registries);
        malformed.getList("Districts", Tag.TAG_COMPOUND).getCompound(0).putInt("SpentMb", -1);
        h.assertTrue(MunicipalWater.load(malformed, registries).remaining(home) == 0, "negative usage reset reserve");
        var future = ledger.save(new CompoundTag(), registries);
        future.putInt("Version", 2);
        h.assertTrue(MunicipalWater.load(future, registries).remaining(home) == 0, "future data reset reserve");
        storage.save();
        h.succeedWhen(() -> {
            h.assertTrue(Files.isRegularFile(file), "waiting for water ledger");
            var reopened = MunicipalWater.get(new DimensionDataStorage(dir.toFile(), DataFixers.getDataFixer(), registries));
            h.assertTrue(!reopened.isDirty() && reopened.remaining(home) == 6250, "reserve changed on disk");
            for (int i = 0; i < 7; i++) {
                int expected = i == 6 ? 250 : 1000;
                a.receiveEnergy(1000, false);
                h.assertTrue(reopened.transfer(home, open, a) == expected
                        && outlet.drain(1000, EXECUTE).getAmount() == expected, "reserve limit");
            }
            h.assertTrue(reopened.transfer(home, open, a) == 0 && a.getEnergyStored() == 750
                    && reopened.remaining(home) == 0 && reopened.remaining(neighbor) == 8000, "exhausted main");
            LogUtils.getLogger().info("AF_METER PASS two inlets, disk=6250, final draw=250, remaining=0");
        });
    }
}
