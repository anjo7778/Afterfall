package dev.afterfall;

import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Disposable sealed-room trial. Tenths of a degree C, one observation per four server ticks. */
final class RoomHeat {
    private static final String KEY = "afterfall:room_heat_trial_v1";
    private static final int OUTSIDE = 100;
    private static final int ON = 180;
    private static final int OFF = 200;
    static final int PERIOD = 4;

    record Reading(long through, long unknown, int temperature, boolean demand, boolean heating) {
        Reading {
            if (through < 0 || unknown < 0 || unknown > through || temperature < OUTSIDE || temperature > OFF
                    || (temperature <= ON && !demand) || (temperature >= OFF && demand))
                throw new IllegalArgumentException("Invalid heater state");
        }

        void save(BarrelBlockEntity unit) {
            unit.getPersistentData().putLongArray(KEY,
                    new long[]{through, unknown, temperature, demand ? 1 : 0, heating ? 1 : 0});
            unit.setChanged();
        }
    }

    static void start(BarrelBlockEntity unit, int temperature) {
        if (unit.getPersistentData().contains(KEY)) throw new IllegalStateException("Existing room");
        new Reading(unit.getLevel().getGameTime(), 0, temperature, true, false).save(unit);
    }

    static Reading read(BarrelBlockEntity unit) {
        var data = unit.getPersistentData().getLongArray(KEY);
        if (data.length != 5 || data[2] < OUTSIDE || data[2] > OFF
                || (data[3] & ~1L) != 0 || (data[4] & ~1L) != 0)
            throw new IllegalStateException("Missing or corrupt heater state");
        return new Reading(data[0], data[1], (int) data[2], data[3] == 1, data[4] == 1);
    }

    // Limited to small, empty rooms bounded by full cubes. No neighbor chunk loads.
    // A missing chunk is unknown, distinct from an observed opening to outdoors.
    static int volume(BarrelBlockEntity unit) {
        var level = unit.getLevel();
        var seed = unit.getBlockPos().south();
        if (!level.hasChunkAt(seed)) return -1;
        if (!level.isEmptyBlock(seed)) return 0;
        var queue = new ArrayDeque<BlockPos>();
        var air = new HashSet<BlockPos>();
        air.add(seed);
        queue.add(seed);
        while (!queue.isEmpty()) {
            var cell = queue.remove();
            for (var dir : Direction.values()) {
                var next = cell.relative(dir);
                if (air.contains(next)) continue;
                if (!level.hasChunkAt(next)) return -1;
                var block = level.getBlockState(next);
                if (block.isCollisionShapeFullBlock(level, next)) continue;
                if (!block.isAir() || air.size() == 27) return 0;
                air.add(next);
                queue.add(next);
            }
        }
        return air.size();
    }

    static void sample(BarrelBlockEntity unit) {
        var before = read(unit);
        long now = unit.getLevel().getGameTime();
        long elapsed = now - before.through();
        if (elapsed < PERIOD) return;
        int volume = volume(unit);
        if (volume < 0) return;
        // Accelerated loss and gain for this one room size. Never spend for unseen intervals.
        boolean sealed = volume == 27;
        boolean heating = sealed && before.demand() && FridgeEnergy.spendCycle(unit);
        int passive = Math.max(OUTSIDE, before.temperature() - (sealed ? 1 : 5));
        int next = Math.min(OFF, passive + (heating ? 3 : 0));
        boolean demand = next <= ON || (before.demand() && next < OFF);
        new Reading(now, before.unknown() + (elapsed - PERIOD), next, demand, heating).save(unit);
    }
}
