package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_doors")
public final class DoorCheck {
    record Room(BarrelBlockEntity unit, RoomClimate mode, net.minecraft.world.level.block.Block door) {
        void set(boolean open) {
            var pos = unit.getBlockPos().south(2);
            var state = door.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH)
                    .setValue(DoorBlock.OPEN, open).setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
            unit.getLevel().setBlock(pos, state, 2);
            unit.getLevel().setBlock(pos.above(), state.cycle(DoorBlock.HALF), 2);
        }

        void fill(GameTestHelper h) {
            var port = h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, unit.getBlockPos(), Direction.NORTH);
            h.assertTrue(port != null && port.receiveEnergy(10, false) == 10, "Expected one cycle of FE");
        }

        void check(GameTestHelper h, int temp, boolean sealed, int spent) {
            h.assertTrue(RoomClimate.volume(unit, true) == (sealed ? 2 : 0), "Door boundary mismatch");
            mode.sample(unit, true);
            var reading = mode.read(unit);
            var energy = FridgeEnergy.read(unit);
            mode.sample(unit, true);
            h.assertTrue(reading.active() == sealed && reading.demand() && reading.temperature() == temp
                    && reading.through() == h.getLevel().getGameTime() && reading.unknown() == 0
                    && energy.spent() == spent && energy.charge() == (sealed ? 0 : 10)
                    && reading.equals(mode.read(unit)) && energy.equals(FridgeEnergy.read(unit)),
                    "Incorrect door response " + reading + " " + energy);
        }
    }

    private static Room build(GameTestHelper h, int x, RoomClimate mode, net.minecraft.world.level.block.Block door, int temp) {
        return build(h, h.absolutePos(new BlockPos(x, 2, 2)), mode, door, temp, Blocks.BARREL);
    }

    static Room build(GameTestHelper h, BlockPos pos, RoomClimate mode, net.minecraft.world.level.block.Block door,
                      int temp, net.minecraft.world.level.block.Block controller) {
        var level = h.getLevel();
        for (int y = 0; y <= 1; y++) {
            var cell = pos.south().above(y);
            level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
            for (var dir : Direction.Plane.HORIZONTAL)
                level.setBlockAndUpdate(cell.relative(dir), Blocks.GLASS.defaultBlockState());
        }
        level.setBlockAndUpdate(pos.south().below(), Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(pos.south().above(2), Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(pos.south(2).below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pos, controller.defaultBlockState());
        var unit = (BarrelBlockEntity) level.getBlockEntity(pos);
        if (controller == Blocks.BARREL) {
            FridgeEnergy.install(unit, false);
            mode.start(unit, temp);
        } else {
            h.assertTrue(mode.read(unit).equals(new RoomClimate.Reading(mode, level.getGameTime(),
                    0, temp, true, false)), "Placement did not start at ambient");
            h.assertTrue(FridgeEnergy.read(unit).equals(new FridgeEnergy.State(false, 0, 0)),
                    "Placement granted FE");
            LogUtils.getLogger().info("AF_PLACED mode={} ambient={} held=0 spent=0", mode, temp);
        }
        var room = new Room(unit, mode, door);
        room.set(false);
        h.assertTrue(RoomClimate.volume(unit) == 0, "Default room policy changed");
        room.fill(h);
        return room;
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    @PrefixGameTestTemplate(false)
    public static void doorway(GameTestHelper h) {
        var heater = build(h, 2, RoomClimate.HEATING, Blocks.OAK_DOOR, 160);
        var cooler = build(h, 6, RoomClimate.COOLING, Blocks.IRON_DOOR, 260);
        h.runAtTickTime(4, () -> {
            heater.check(h, 162, true, 10);
            cooler.check(h, 258, true, 10);
            heater.fill(h);
            cooler.fill(h);
            heater.set(true);
            cooler.set(true);
        });
        h.runAtTickTime(8, () -> {
            heater.check(h, 157, false, 10);
            cooler.check(h, 263, false, 10);
            heater.set(false);
            cooler.set(false);
        });
        h.runAtTickTime(12, () -> {
            heater.check(h, 159, true, 20);
            cooler.check(h, 261, true, 20);
            h.getLevel().setBlock(heater.unit().getBlockPos().south(2).above(), Blocks.AIR.defaultBlockState(), 2);
            h.assertTrue(RoomClimate.volume(heater.unit(), true) == 0, "Broken door sealed");
            LogUtils.getLogger().info("AF_DOORS heat=159 cool=261 spentEach=20 openDebit=0");
            h.succeed();
        });
    }
}
