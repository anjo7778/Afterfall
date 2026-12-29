package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_door_ports")
public final class DoorPortCheck {
    private static final int LIMIT = 2048; // Public hydro fixture capacity.

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Registration {
        @SubscribeEvent
        public static void ports(RegisterCapabilitiesEvent event) {
            event.registerBlock(Capabilities.EnergyStorage.BLOCK, (level, pos, state, entity, side) -> {
                if (side != Direction.NORTH || !(entity instanceof BarrelBlockEntity store)) return null;
                var input = new Input(store);
                return input.canReceive() ? input : null;
            }, DoorController.heater, DoorController.cooler);
        }
    }

    // Same public fixture ledger as the thermostat, with block-specific query lifetime.
    private record Input(BarrelBlockEntity store) implements IEnergyStorage {
        private FridgeEnergy.State meter() {
            if (store.isRemoved() || !(store.getLevel() instanceof ServerLevel level)
                    || !(store.getBlockState().getBlock() instanceof DoorController controller)) return null;
            var pos = store.getBlockPos();
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || chunk.getBlockEntity(pos) != store) return null;
            try {
                controller.mode.read(store);
                var energy = FridgeEnergy.read(store);
                return energy.source() ? null : energy;
            } catch (IllegalStateException | IllegalArgumentException | ArithmeticException badState) {
                return null;
            }
        }

        public boolean canReceive() { return meter() != null; }
        public boolean canExtract() { return false; }
        public int extractEnergy(int amount, boolean simulate) { return 0; }
        public int getMaxEnergyStored() { return LIMIT; }
        public int getEnergyStored() {
            var value = meter();
            return value == null ? 0 : value.charge();
        }
        public int receiveEnergy(int amount, boolean simulate) {
            var value = meter();
            if (value == null || amount <= 0) return 0;
            int accepted = Math.min(amount, LIMIT - value.charge());
            if (!simulate && accepted > 0)
                new FridgeEnergy.State(false, value.charge() + accepted, value.spent()).save(store);
            return accepted;
        }
    }

    private static IEnergyStorage inspect(GameTestHelper h, BlockPos pos, boolean controller) {
        var level = h.getLevel();
        var capability = Capabilities.EnergyStorage.BLOCK;
        h.assertTrue(level.getCapability(capability, pos, (Direction) null) == null, "Unsided FE exposure");
        for (var side : Direction.values()) {
            var port = level.getCapability(capability, pos, side);
            h.assertTrue((port != null) == (controller && side == Direction.NORTH), "Wrong FE exposure " + side);
        }
        return level.getCapability(capability, pos, Direction.NORTH);
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    @PrefixGameTestTemplate(false)
    public static void ports(GameTestHelper h) {
        h.assertTrue(FridgeEnergy.HYDRO && !FridgeEnergy.LIVE && !"true".equals(System.getenv("AF_FOOD_FRIDGE")),
                "Wrong synthetic energy profile");
        var level = h.getLevel();
        var a = h.absolutePos(new BlockPos(1, 2, 1));
        var b = a.east(2);
        var control = b.east(2);
        level.setBlockAndUpdate(control, Blocks.BARREL.defaultBlockState());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(control);
        FridgeEnergy.install(barrel, false);
        RoomClimate.HEATING.start(barrel, 100);
        inspect(h, control, false);
        level.setBlockAndUpdate(a, DoorController.heater.defaultBlockState());
        level.setBlockAndUpdate(b, DoorController.cooler.defaultBlockState());
        var heater = inspect(h, a, true);
        var cooler = inspect(h, b, true);
        for (var port : new IEnergyStorage[]{heater, cooler}) {
            h.assertTrue(port instanceof Input && port.canReceive() && !port.canExtract()
                    && port.getEnergyStored() == 0 && port.getMaxEnergyStored() == LIMIT, "Wrong provider");
            h.assertTrue(port.receiveEnergy(LIMIT + 1, true) == LIMIT && port.getEnergyStored() == 0,
                    "Simulation changed charge");
        }
        h.assertTrue(heater.receiveEnergy(7, false) == 7 && cooler.getEnergyStored() == 0, "Coupled ports");
        h.assertTrue(cooler.receiveEnergy(13, false) == 13 && inspect(h, a, true).getEnergyStored() == 7,
                "Re-query lost charge");
        h.assertTrue(heater.extractEnergy(7, true) == 0 && heater.extractEnergy(7, false) == 0
                && heater.receiveEnergy(Integer.MAX_VALUE, false) == LIMIT - 7
                && heater.receiveEnergy(1, false) == 0 && heater.getEnergyStored() == LIMIT, "Receiver bounds");
        h.assertTrue(cooler.extractEnergy(13, false) == 0 && cooler.getEnergyStored() == 13, "Cooler exported FE");
        level.setBlockAndUpdate(a, Blocks.BARREL.defaultBlockState());
        inspect(h, a, false);
        h.assertTrue(!heater.canReceive() && heater.receiveEnergy(1, false) == 0
                && heater.getEnergyStored() == 0 && cooler.getEnergyStored() == 13, "Stale heater port");
        level.setBlockAndUpdate(b, Blocks.AIR.defaultBlockState());
        inspect(h, b, false);
        h.assertTrue(!cooler.canReceive() && cooler.receiveEnergy(1, false) == 0
                && cooler.getEnergyStored() == 0, "Removed receiver accepted FE");
        h.assertTrue(FridgeEnergy.read(barrel).equals(new FridgeEnergy.State(false, 0, 0)), "Control changed");
        LogUtils.getLogger().info("AF_PORTS north=2 unsided=0 otherFaces=0 control=0 stale=0 limit=2048");
        h.succeed();
    }
}
