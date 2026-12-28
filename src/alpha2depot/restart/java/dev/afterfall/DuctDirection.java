package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.fan.EncasedFanBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/** Read three real ducts without treating cached reach as proof that the outlet supplies air. */
final class DuctDirection {
    private static final BlockPos REVERSED = new BlockPos(258, 72, 8);
    private static final BlockPos BLOCKED = REVERSED.east(5);
    private static final BlockPos OFF = REVERSED.east(10);
    private static final BlockPos[] DUCTS = {REVERSED, BLOCKED, OFF};
    private final GameTestHelper h;

    DuctDirection(GameTestHelper helper) { h = helper; }

    private enum Status { SUPPLY, EXTRACT, OBSTRUCTED, DISCONNECTED, UNKNOWN }

    void run(String phase) {
        var level = h.getLevel();
        switch (phase) {
            case "block" -> {
                for (var pos : DUCTS) install(pos);
                h.runAtTickTime(80, () -> { for (var pos : DUCTS) connect(pos); });
                h.runAtTickTime(250, () -> {
                    check(false);
                    level.removeBlock(REVERSED.south(), false);
                    level.setBlockAndUpdate(BLOCKED.north(2), Blocks.STONE.defaultBlockState());
                    level.removeBlock(OFF.south(), false);
                    for (var pos : DUCTS) h.assertTrue(read(pos) != Status.SUPPLY, "Stale supply " + pos);
                });
                h.runAtTickTime(300, () -> level.setBlockAndUpdate(REVERSED.south(),
                        WaterRig.state("create:gearbox").setValue(BlockStateProperties.AXIS, Direction.Axis.Y)));
                h.runAtTickTime(540, () -> check(true));
            }
            case "release" -> {
                h.runAtTickTime(150, () -> check(true));
                h.runAtTickTime(280, () -> {
                    check(true);
                    level.removeBlock(REVERSED.south(), false);
                    level.setBlockAndUpdate(BLOCKED.north(2), Blocks.AIR.defaultBlockState());
                    connect(OFF);
                });
                h.runAtTickTime(340, () -> connect(REVERSED));
                h.runAtTickTime(580, () -> check(false));
            }
            case "verify" -> h.runAtTickTime(150, () -> check(false));
            default -> throw new IllegalArgumentException(phase);
        }
        h.runAtTickTime(940, () -> {
            check(phase.equals("block"));
            LogUtils.getLogger().info("AF_DIRECTION PASS {} {} {} {}", phase, read(REVERSED), read(BLOCKED), read(OFF));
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
        var drive = pos.south();
        if (!level.hasChunkAt(pos) || !level.hasChunkAt(outlet) || !level.hasChunkAt(drive)
                || !(level.getBlockEntity(pos) instanceof EncasedFanBlockEntity fan)
                || fan.getAirflowOriginSide() != Direction.NORTH) return Status.UNKNOWN;
        var current = fan.getAirCurrent();
        if (current == null || !Float.isFinite(current.maxDistance) || !Float.isFinite(fan.getSpeed()))
            return Status.UNKNOWN;
        boolean reaches = current.bounds.contains(Vec3.atCenterOf(outlet));
        var direction = fan.getAirFlowDirection();
        if (level.isEmptyBlock(drive))
            return fan.getSpeed() == 0 && direction == null && !reaches && current.maxDistance == 0
                    ? Status.DISCONNECTED : Status.UNKNOWN;
        if (direction == null || current.direction != Direction.NORTH || current.pushing != (direction == Direction.NORTH))
            return Status.UNKNOWN;
        if (!level.isEmptyBlock(pos.north()) || !level.isEmptyBlock(outlet)) return Status.UNKNOWN;
        if (level.getBlockState(pos.north(2)).is(Blocks.STONE))
            return !reaches && current.maxDistance == 1 ? Status.OBSTRUCTED : Status.UNKNOWN;
        if (!level.isEmptyBlock(pos.north(2)) || !reaches || current.maxDistance < 3) return Status.UNKNOWN;
        return direction == Direction.NORTH ? Status.SUPPLY : direction == Direction.SOUTH ? Status.EXTRACT : Status.UNKNOWN;
    }

    private void check(boolean faults) {
        for (var pos : DUCTS) {
            var fan = (EncasedFanBlockEntity) h.getLevel().getBlockEntity(pos);
            var expected = !faults ? Status.SUPPLY : pos.equals(REVERSED) ? Status.EXTRACT
                    : pos.equals(BLOCKED) ? Status.OBSTRUCTED : Status.DISCONNECTED;
            var actual = read(pos);
            LogUtils.getLogger().info("AF_DIRECTION expected={} actual={} rpm={} reach={} direction={} pushing={}",
                    expected, actual, fan.getSpeed(), fan.getAirCurrent().maxDistance, fan.getAirFlowDirection(),
                    fan.getAirCurrent().pushing);
            h.assertTrue(actual == expected, "Ventilation mismatch " + pos + " " + actual);
        }
    }
}