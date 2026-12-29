package dev.afterfall;

import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Disposable sealed-room trial. Tenths of a degree C, one observation per four server ticks. */
enum RoomClimate {
    HEATING("afterfall:room_heat_trial_v1", 100, 180, 200),
    COOLING("afterfall:room_cool_trial_v1", 320, 240, 220);

    static final int PERIOD = 4;
    private final String key;
    private final int ambient;
    private final int on;
    private final int off;

    RoomClimate(String key, int ambient, int on, int off) {
        this.key = key;
        this.ambient = ambient;
        this.on = on;
        this.off = off;
    }

    private boolean requesting(int temperature, boolean prior) {
        return this == COOLING ? temperature >= on || (prior && temperature > off)
                : temperature <= on || (prior && temperature < off);
    }

    record Reading(RoomClimate mode, long through, long unknown, int temperature, boolean demand, boolean active) {
        Reading {
            if (through < 0 || unknown < 0 || unknown > through
                    || temperature < Math.min(mode.ambient, mode.off) || temperature > Math.max(mode.ambient, mode.off)
                    || demand != mode.requesting(temperature, demand))
                throw new IllegalArgumentException("Invalid thermostat state");
        }

        void save(BarrelBlockEntity unit) {
            unit.getPersistentData().putLongArray(mode.key,
                    new long[]{through, unknown, temperature, demand ? 1 : 0, active ? 1 : 0});
            unit.setChanged();
        }
    }

    void start(BarrelBlockEntity unit, int temperature) {
        for (var mode : values())
            if (unit.getPersistentData().contains(mode.key)) throw new IllegalStateException("Existing room");
        new Reading(this, unit.getLevel().getGameTime(), 0, temperature, requesting(temperature, false), false)
                .save(unit);
    }

    Reading read(BarrelBlockEntity unit) {
        var tag = unit.getPersistentData();
        if (tag.contains(HEATING.key) && tag.contains(COOLING.key))
            throw new IllegalStateException("Conflicting room controllers");
        var data = tag.getLongArray(key);
        if (data.length != 5 || (data[3] & ~1L) != 0 || (data[4] & ~1L) != 0)
            throw new IllegalStateException("Missing or corrupt thermostat state");
        return new Reading(this, data[0], data[1], Math.toIntExact(data[2]), data[3] == 1, data[4] == 1);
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

    void sample(BarrelBlockEntity unit) {
        var before = read(unit);
        long now = unit.getLevel().getGameTime();
        long elapsed = now - before.through();
        if (elapsed < PERIOD) return;
        int volume = volume(unit);
        if (volume < 0) return;
        // Accelerated loss and gain for this one room size. Never spend for unseen intervals.
        boolean sealed = volume == 27;
        boolean active = sealed && before.demand() && FridgeEnergy.spendCycle(unit);
        int drift = sealed ? 1 : 5;
        int change = active ? 3 : 0;
        int next = this == COOLING
                ? Math.max(off, Math.min(ambient, before.temperature() + drift) - change)
                : Math.min(off, Math.max(ambient, before.temperature() - drift) + change);
        new Reading(this, now, before.unknown() + (elapsed - PERIOD), next,
                requesting(next, before.demand()), active).save(unit);
    }
}
