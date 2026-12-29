package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Only manipulate doors and supply FE. All observations come from server block tickers. */
@GameTestHolder("afterfall_doors_restart")
public final class DoorRestart {
    private static final BlockPos A = new BlockPos(260, 72, 8);
    private static final BlockPos B = A.east(7);

    private static final String SAVED = "afterfall:door_test_snapshot";

    private static long[] snapshot(DoorCheck.Room room) {
        var r = room.mode().read(room.unit());
        var p = FridgeEnergy.read(room.unit());
        return new long[]{r.through(), r.unknown(), r.temperature(), r.demand() ? 1 : 0,
                r.active() ? 1 : 0, p.source() ? 1 : 0, p.charge(), p.spent()};
    }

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
        block.trace("reopened", level, unit);
        var prior = mode.read(unit);
        var saved = unit.getPersistentData().getLongArray(SAVED);
        h.assertTrue(java.util.Arrays.equals(saved, snapshot(room)), "Reload changed saved controller");
        h.assertTrue(prior.active() && prior.temperature() == (heating ? 103 : 317), "Reload lost conditioned state");
        LogUtils.getLogger().info("AF_RESUMED mode={} temp={} through={} held=10 spent=10", mode,
                prior.temperature(), prior.through());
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
            // A forced chunk can be resident before block entities are dispatched. Observe a
            // vanilla transfer before commissioning, never wait for the tested controller itself.
            var probe = A.north(4);
            level.setBlockAndUpdate(probe.below(), Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(probe, Blocks.HOPPER.defaultBlockState());
            var hopper = (Container) level.getBlockEntity(probe);
            var sink = (Container) level.getBlockEntity(probe.below());
            hopper.setItem(0, new ItemStack(Items.STONE));
            long[] start = {-1};
            for (int tick = 20; tick <= 105; tick++) {
                int now = tick;
                h.runAtTickTime(now, () -> {
                    if (start[0] < 0) {
                        boolean flowing = hopper.isEmpty() && sink.countItem(Items.STONE) == 1;
                        if (now == 20 || now == 25 || now == 100 || flowing)
                            LogUtils.getLogger().info("AF_SCHEDULE tick={} vanilla={} ticking={} entities={} status={}",
                                    now, flowing, level.shouldTickBlocksAt(chunk.toLong()),
                                    level.areEntitiesLoaded(chunk.toLong()), level.getChunkAt(A).getFullStatus());
                        if (!flowing) {
                            h.assertTrue(now < 100, "Vanilla hopper never dispatched before commissioning");
                            return;
                        }
                        start[0] = now;
                        rooms[0] = DoorCheck.build(h, A, RoomClimate.HEATING, Blocks.OAK_DOOR, 100, DoorController.heater);
                        rooms[1] = DoorCheck.build(h, B, RoomClimate.COOLING, Blocks.IRON_DOOR, 320, DoorController.cooler);
                        for (int i = 0; i < rooms.length; i++)
                            initial[i] = rooms[i].mode().read(rooms[i].unit()).through();
                        DoorController.heater.trace("installed", level, rooms[0].unit());
                        DoorController.cooler.trace("installed", level, rooms[1].unit());
                        // A fresh hopper avoids carrying its previous eight-tick transfer cooldown.
                        level.setBlockAndUpdate(probe, Blocks.AIR.defaultBlockState());
                        level.setBlockAndUpdate(probe, Blocks.HOPPER.defaultBlockState());
                        ((Container) level.getBlockEntity(probe)).setItem(0, new ItemStack(Items.STONE));
                    } else if (now == start[0] + 4) {
                        DoorController.heater.trace("period", level, rooms[0].unit());
                        DoorController.cooler.trace("period", level, rooms[1].unit());
                    } else if (now == start[0] + 5) {
                        LogUtils.getLogger().info("AF_WITNESS transferred={}", sink.countItem(Items.STONE));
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
                            h.assertTrue(reading.temperature() == (i == 0 ? 103 : 317), label + " first temperature mismatch");
                        }
                        for (var room : rooms) {
                            room.set(true);
                            room.fill(h);
                            meter(h, room, 10, 10);
                            var unit = room.unit();
                            var saved = snapshot(room);
                            var state = unit.getBlockState();
                            // Replay a fresh-placement notification with existing records.
                            state.onPlace(level, unit.getBlockPos(), Blocks.AIR.defaultBlockState(), false);
                            h.assertTrue(java.util.Arrays.equals(saved, snapshot(room)), "Placement replay reset state");
                            unit.getPersistentData().putLongArray(SAVED, saved);
                            unit.setChanged();
                        }
                        finish(h, chunk, phase);
                    }
                });
            }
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
