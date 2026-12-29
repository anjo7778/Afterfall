package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Only manipulate doors and supply FE. All observations come from server block tickers. */
@GameTestHolder("afterfall_doors_restart")
public final class DoorRestart {
    private static final BlockPos A = new BlockPos(260, 72, 8);
    private static final BlockPos B = A.east(7);

    private static void meter(GameTestHelper h, DoorCheck.Room room, int spent, int held) {
        h.assertTrue(FridgeEnergy.read(room.unit()).equals(new FridgeEnergy.State(false, held, spent)),
                "Unexpected controller energy");
    }

    private static DoorCheck.Room watch(GameTestHelper h, BlockPos pos, DoorController block) {
        var level = h.getLevel();
        boolean heating = block == DoorController.heater;
        var mode = block.mode;
        h.assertTrue(level.getBlockState(pos).is(block), "Missing controller after restart");
        var unit = (BarrelBlockEntity) level.getBlockEntity(pos);
        var room = new DoorCheck.Room(unit, mode, heating ? Blocks.OAK_DOOR : Blocks.IRON_DOOR);
        var prior = mode.read(unit);
        meter(h, room, 10, 10);
        h.assertTrue(RoomClimate.volume(unit, true) == 0, "Expected saved open doorway");
        h.runAtTickTime(80, () -> {
            var open = mode.read(unit);
            meter(h, room, 10, 10);
            h.assertTrue(open.through() > prior.through() && !open.active() && open.demand()
                    && open.unknown() >= prior.unknown(), "No automatic open-door sampling");
        });
        return room;
    }

    private static void verify(GameTestHelper h, DoorCheck.Room room, RoomClimate.Reading before, boolean active) {
        var current = room.mode().read(room.unit());
        int expected = room.mode() == RoomClimate.HEATING
                ? Math.max(100, before.temperature() - 1) + (active ? 3 : 0)
                : Math.min(320, before.temperature() + 1) - (active ? 3 : 0);
        meter(h, room, 20, 0);
        h.assertTrue(current.through() == before.through() + RoomClimate.PERIOD
                && current.unknown() == before.unknown() && current.active() == active
                && current.temperature() == expected, "Unexpected automatic cycle " + current);
        LogUtils.getLogger().info("AF_DOOR_TICK {} active={} temp={} spent=20 held=0",
                room.mode(), active, current.temperature());
    }

    private static void finish(GameTestHelper h, ChunkPos chunk, String phase) {
        var level = h.getLevel();
        h.assertTrue(level.setChunkForced(chunk.x, chunk.z, false), "Lost fixture ticket");
        h.assertTrue(level.getServer().saveEverything(true, true, true), "Room save failed");
        LogUtils.getLogger().info("AF_DOOR_BOOT {} controllers=2", phase);
        h.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    @PrefixGameTestTemplate(false)
    public static void restart(GameTestHelper h) {
        var level = h.getLevel();
        var chunk = new ChunkPos(A);
        h.assertTrue(level.setChunkForced(chunk.x, chunk.z, true), "Unexpected ticket at fixture");
        level.getChunkAt(A);
        String phase = System.getProperty("afterfall.doorBoot");
        if ("write".equals(phase)) {
            var rooms = new DoorCheck.Room[2];
            long[] initial = new long[2];
            h.runAtTickTime(20, () -> {
                rooms[0] = DoorCheck.build(h, A, RoomClimate.HEATING, Blocks.OAK_DOOR, 160, DoorController.heater);
                rooms[1] = DoorCheck.build(h, B, RoomClimate.COOLING, Blocks.IRON_DOOR, 260, DoorController.cooler);
                for (int i = 0; i < rooms.length; i++)
                    initial[i] = rooms[i].mode().read(rooms[i].unit()).through();
                DoorController.heater.trace("installed", level, rooms[0].unit());
                DoorController.cooler.trace("installed", level, rooms[1].unit());
            });
            h.runAtTickTime(24, () -> {
                DoorController.heater.trace("period", level, rooms[0].unit());
                DoorController.cooler.trace("period", level, rooms[1].unit());
            });
            h.runAtTickTime(25, () -> {
                DoorController.heater.trace("check", level, rooms[0].unit());
                DoorController.cooler.trace("check", level, rooms[1].unit());
                for (int i = 0; i < rooms.length; i++) {
                    var room = rooms[i];
                    var reading = room.mode().read(room.unit());
                    var power = FridgeEnergy.read(room.unit());
                    String label = room.mode().name();
                    h.assertTrue(reading.through() - initial[i] >= RoomClimate.PERIOD
                            && reading.through() <= level.getGameTime(), label + " first timestamp missing");
                    h.assertTrue(reading.active(), label + " first cycle inactive");
                    h.assertTrue(!power.source(), label + " wrong port");
                    h.assertTrue(power.spent() == 10, label + " first debit mismatch");
                    h.assertTrue(power.charge() == 0, label + " first balance mismatch");
                    h.assertTrue(reading.temperature() == (i == 0 ? 162 : 258), label + " first temperature mismatch");
                }
                for (var room : rooms) {
                    room.set(true);
                    room.fill(h);
                    meter(h, room, 10, 10);
                }
                finish(h, chunk, phase);
            });
            return;
        }
        h.assertTrue("read".equals(phase), "Unexpected door phase");
        var rooms = new DoorCheck.Room[]{watch(h, A, DoorController.heater), watch(h, B, DoorController.cooler)};
        var saved = new RoomClimate.Reading[2];
        h.runAtTickTime(81, () -> {
            for (int i = 0; i < rooms.length; i++) {
                var room = rooms[i];
                saved[i] = room.mode().read(room.unit());
                room.set(false);
                h.assertTrue(RoomClimate.volume(room.unit()) == 0 && RoomClimate.volume(room.unit(), true) == 2,
                        "Default or opt-in closure changed");
            }
        });
        h.runAtTickTime(85, () -> {
            for (int i = 0; i < rooms.length; i++) {
                verify(h, rooms[i], saved[i], true);
                saved[i] = rooms[i].mode().read(rooms[i].unit());
            }
        });
        h.runAtTickTime(89, () -> {
            for (int i = 0; i < rooms.length; i++) verify(h, rooms[i], saved[i], false);
            finish(h, chunk, phase);
        });
    }
}
