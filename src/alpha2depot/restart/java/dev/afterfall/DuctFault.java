package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.fan.EncasedFanBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/** Compare actual current reach at two grilles under a duct blockage and a drive outage. */
final class DuctFault {
    private static final BlockPos FAN = new BlockPos(260, 72, 8);
    private static final BlockPos OTHER = FAN.east(7);
    private final GameTestHelper h;

    DuctFault(GameTestHelper helper) { h = helper; }

    private enum Status { FLOW, BLOCKED, STOPPED, UNKNOWN }

    void run(String phase) {
        var level = h.getLevel();
        switch (phase) {
            case "block" -> {
                install(FAN);
                install(OTHER);
                h.runAtTickTime(80, () -> { connect(FAN); connect(OTHER); });
                h.runAtTickTime(260, () -> {
                    check(Status.FLOW);
                    level.setBlockAndUpdate(FAN.north(2), Blocks.STONE.defaultBlockState());
                });
                h.runAtTickTime(480, () -> check(Status.BLOCKED));
            }
            case "release" -> {
                h.runAtTickTime(150, () -> {
                    check(Status.BLOCKED);
                    level.setBlockAndUpdate(FAN.north(2), Blocks.AIR.defaultBlockState());
                });
                h.runAtTickTime(350, () -> {
                    check(Status.FLOW);
                    level.removeBlock(FAN.south(), false);
                });
                h.runAtTickTime(550, () -> check(Status.STOPPED));
            }
            case "verify" -> {
                h.runAtTickTime(150, () -> {
                    check(Status.STOPPED);
                    connect(FAN);
                });
                h.runAtTickTime(350, () -> check(Status.FLOW));
            }
            default -> throw new IllegalArgumentException(phase);
        }
        for (int t = 260; t < 940; t += 10)
            h.runAtTickTime(t, () -> h.assertTrue(read(OTHER) == Status.FLOW, "Unaffected branch lost airflow"));
        h.runAtTickTime(940, () -> {
            var expected = switch (phase) {
                case "block" -> Status.BLOCKED;
                case "release" -> Status.STOPPED;
                default -> Status.FLOW;
            };
            check(expected);
            LogUtils.getLogger().info("AF_DUCT PASS {} affected={} independent=FLOW", phase, expected);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private void install(BlockPos pos) {
        var level = h.getLevel();
        level.setBlockAndUpdate(pos, WaterRig.state("create:encased_fan")
                .setValue(BlockStateProperties.FACING, Direction.NORTH));
        for (int i = 1; i <= 3; i++) {
            var channel = pos.north(i);
            for (var dir : new Direction[]{Direction.UP, Direction.DOWN, Direction.WEST, Direction.EAST})
                level.setBlockAndUpdate(channel.relative(dir), Blocks.GLASS.defaultBlockState());
        }
        PressRestart.wheels(h, pos);
    }

    private void connect(BlockPos pos) {
        h.getLevel().setBlockAndUpdate(pos.south(), WaterRig.state("create:shaft")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
    }

    private Status read(BlockPos pos) {
        var level = h.getLevel();
        var outlet = pos.north(3);
        if (!level.hasChunkAt(pos) || !level.hasChunkAt(outlet)
                || !(level.getBlockEntity(pos) instanceof EncasedFanBlockEntity fan)) return Status.UNKNOWN;
        var current = fan.getAirCurrent();
        if (current == null || !Float.isFinite(current.maxDistance)) return Status.UNKNOWN;
        boolean reaches = current.bounds.contains(Vec3.atCenterOf(outlet));
        if (fan.getSpeed() == 0)
            return !reaches && current.maxDistance == 0 ? Status.STOPPED : Status.UNKNOWN;
        if (current.direction != Direction.NORTH || fan.getAirFlowDirection() == null) return Status.UNKNOWN;
        boolean blocked = level.getBlockState(pos.north(2)).is(Blocks.STONE);
        if (blocked && !reaches && current.maxDistance == 1) return Status.BLOCKED;
        if (!blocked && reaches && current.maxDistance >= 3) return Status.FLOW;
        return Status.UNKNOWN;
    }

    private void check(Status expected) {
        var fan = (EncasedFanBlockEntity) h.getLevel().getBlockEntity(FAN);
        var actual = read(FAN);
        var unaffected = read(OTHER);
        LogUtils.getLogger().info("AF_DUCT expected={} actual={} rpm={} reach={} direction={} independent={}",
                expected, actual, fan.getSpeed(), fan.getAirCurrent().maxDistance, fan.getAirFlowDirection(), unaffected);
        h.assertTrue(actual == expected && unaffected == Status.FLOW, "Unexpected ventilation state");
    }
}