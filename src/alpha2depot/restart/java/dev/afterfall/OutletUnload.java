package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.fan.EncasedFanBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

/** The restart harness anchors chunk 16,0. The fan is at its loaded edge and the outlet is beyond it. */
final class OutletUnload {
    private static final BlockPos FAN = new BlockPos(264, 72, -31);
    private static final BlockPos OUTLET = FAN.north(3);
    private final GameTestHelper h;
    private EncasedFanBlockEntity original;
    private int absent;
    private boolean observedBlockage;

    OutletUnload(GameTestHelper helper) { h = helper; }

    private enum Status { SUPPLY, EXTRACT, OBSTRUCTED, DISCONNECTED, UNKNOWN }

    private boolean loaded(BlockPos pos) {
        return h.getLevel().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    private void activate() {
        var level = h.getLevel();
        h.assertTrue(level.setChunkForced(16, -2, true), "Unexpected fan ticket");
        level.getChunkAt(FAN);
        level.getChunkAt(OUTLET);
    }

    void run(String phase) {
        var level = h.getLevel();
        switch (phase) {
            case "block" -> {
                activate();
                install(FAN);
                h.runAtTickTime(80, () -> connect(FAN));
                h.runAtTickTime(240, () -> {
                    check(Status.SUPPLY);
                    original = (EncasedFanBlockEntity) level.getBlockEntity(FAN);
                    h.assertTrue(level.setChunkForced(16, -2, false), "Missing fan ticket");
                });
                for (int t = 241; t < 700; t++) {
                    int tick = t;
                    h.runAtTickTime(t, () -> sample(tick));
                }
                h.runAtTickTime(710, () -> {
                    h.assertTrue(absent == 60 && observedBlockage, "Missing detached interval or restored supply");
                    check(Status.SUPPLY);
                    level.removeBlock(FAN.south(), false);
                });
            }
            case "release" -> {
                h.runAtTickTime(100, () -> {
                    h.assertTrue(loaded(FAN) && !loaded(OUTLET), "Expected only fan after restart");
                    h.assertTrue(level.isEmptyBlock(FAN.south()), "Shaft returned unexpectedly");
                    unknown();
                    activate();
                });
                h.runAtTickTime(300, () -> {
                    check(Status.DISCONNECTED);
                    connect(FAN);
                });
                h.runAtTickTime(540, () -> check(Status.SUPPLY));
            }
            case "verify" -> {
                h.runAtTickTime(100, () -> {
                    h.assertTrue(loaded(FAN) && !loaded(OUTLET), "Unexpected full load");
                    unknown();
                    activate();
                });
                h.runAtTickTime(350, () -> check(Status.SUPPLY));
            }
            default -> throw new IllegalArgumentException(phase);
        }
        h.runAtTickTime(940, () -> {
            var expected = phase.equals("block") ? Status.DISCONNECTED : Status.SUPPLY;
            check(expected);
            LogUtils.getLogger().info("AF_OUTLET PASS {} state={} detachedSamples={}", phase, expected, absent);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private void unknown() {
        h.assertTrue(!loaded(OUTLET) && read(FAN) == Status.UNKNOWN && !loaded(OUTLET)
                && !h.getLevel().getForcedChunks().contains(net.minecraft.world.level.ChunkPos.asLong(16, -3)),
                "Reading unavailable outlet reported service or woke it");
    }

    private void sample(int tick) {
        var level = h.getLevel();
        h.assertTrue(loaded(FAN) && level.getBlockEntity(FAN) == original && !original.isRemoved(), "Fan unloaded");
        if (absent < 60) {
            if (loaded(OUTLET)) {
                h.assertTrue(absent == 0, "Premature reload");
                return;
            }
            unknown();
            if (++absent == 1) LogUtils.getLogger().info("AF_OUTLET detached tick={} cachedReach={} rpm={}",
                    tick, original.getAirCurrent().maxDistance, original.getSpeed());
            if (absent == 60) {
                activate();
                level.setBlockAndUpdate(FAN.north(2), Blocks.STONE.defaultBlockState());
                h.assertTrue(read(FAN) != Status.SUPPLY, "Stale supply after remount");
            }
            return;
        }
        if (!observedBlockage && read(FAN) == Status.OBSTRUCTED) {
            check(Status.OBSTRUCTED);
            level.setBlockAndUpdate(FAN.north(2), Blocks.AIR.defaultBlockState());
            observedBlockage = true;
        }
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
        if (!loaded(pos) || !loaded(outlet) || !loaded(drive)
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

    private void check(Status expected) {
        var actual = read(FAN);
        LogUtils.getLogger().info("AF_OUTLET expected={} actual={} fan={} outlet={}", expected, actual,
                loaded(FAN), loaded(OUTLET));
        h.assertTrue(actual == expected, "Unexpected outlet status " + actual);
    }
}