package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class InletPersistenceGameTest {
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void storedReserveWithoutProvider(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(new BlockPos(1, 1, 1));
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        h.assertTrue(!ModList.get().isLoaded("thirstwastaken2") && ShelterInlet.pure(1).isEmpty(),
                "Requires a server without the purity provider");
        try {
            flag.set(false);
            level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
            var seed = new CompoundTag();
            seed.putString("id", "afterfall:shelter_inlet");
            seed.putInt("x", pos.getX());
            seed.putInt("y", pos.getY());
            seed.putInt("z", pos.getZ());
            seed.putInt("Charge", 500);
            seed.putInt("PureMb", 375);
            var inlet = reload(h, pos, seed, 500);
            h.assertTrue(inlet.receiveEnergy(37, false) == 0, "Disabled inlet accepted charge");
            flag.set(true);
            var input = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
            var output = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
            h.assertTrue(input != null && output != null && output.getFluidInTank(0).isEmpty(), "Exposed reserve");
            h.assertTrue(inlet.receiveEnergy(37, true) == 37 && inlet.getEnergyStored() == 500, "Preview debited");
            h.assertTrue(input.fill(new FluidStack(Fluids.WATER, 125), EXECUTE) == 0 && inlet.importPure(125) == 0,
                    "Imported water without a grade");
            h.assertTrue(output.drain(250, SIMULATE).isEmpty() && output.drain(250, EXECUTE).isEmpty(),
                    "Exported water without a grade");
            h.assertTrue(inlet.receiveEnergy(37, false) == 37, "Charge rejected");
            flag.set(false);
            var restored = reload(h, pos, inlet.saveWithFullMetadata(level.registryAccess()), 537);
            h.assertTrue(restored.receiveEnergy(1, false) == 0, "Reload bypassed disabled state");
            com.mojang.logging.LogUtils.getLogger().info("AF_INLET_RELOAD PASS charge=537 pureMb=375");
        } finally {
            flag.set(previous);
        }
        h.succeed();
    }

    private static ShelterInlet reload(GameTestHelper h, BlockPos pos, CompoundTag tag, int charge) {
        var level = h.getLevel();
        var old = level.getBlockEntity(pos);
        var bytes = new ByteArrayOutputStream();
        try {
            NbtIo.write(tag, new DataOutputStream(bytes));
            var decoded = NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
            level.removeBlockEntity(pos);
            var loaded = BlockEntity.loadStatic(pos, level.getBlockState(pos), decoded, level.registryAccess());
            h.assertTrue(loaded instanceof ShelterInlet && loaded != old, "Registry reload failed");
            level.setBlockEntity(loaded);
            var port = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.WEST);
            h.assertTrue(level.getBlockEntity(pos) == loaded && port == loaded && port.getEnergyStored() == charge,
                    "Stale inlet or incorrect charge");
            var saved = loaded.saveWithFullMetadata(level.registryAccess());
            h.assertTrue(saved.getInt("Charge") == charge && saved.getInt("PureMb") == 375, "Lost reserve");
            return (ShelterInlet) loaded;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
