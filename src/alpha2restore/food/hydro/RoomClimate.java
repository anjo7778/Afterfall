package dev.afterfall;

import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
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

    static final int LIMIT = 162;
    static final int UNKNOWN = -1;
    static final int CONFLICT = -2;
    private static final int CELLS_PER_CYCLE = 27;

    // Only inspect already resident chunks. Shape queries cannot read outside this scan.
    // A missing chunk is unknown, distinct from an observed opening to outdoors.
    static int volume(BarrelBlockEntity unit) {
        return volume(unit, false);
    }

    static int volume(BarrelBlockEntity unit, boolean doors) {
        if (unit.isRemoved() || !(unit.getLevel() instanceof ServerLevel level)) return UNKNOWN;
        var source = level.getChunkSource();
        var origin = unit.getBlockPos();
        var owner = source.getChunkNow(origin.getX() >> 4, origin.getZ() >> 4);
        if (owner == null || owner.getBlockEntity(origin) != unit) return UNKNOWN;
        var seed = origin.south();
        var first = source.getChunkNow(seed.getX() >> 4, seed.getZ() >> 4);
        if (first == null) return UNKNOWN;
        if (!first.getBlockState(seed).isAir()) return 0;
        var queue = new ArrayDeque<BlockPos>();
        var air = new HashSet<BlockPos>();
        air.add(seed);
        queue.add(seed);
        while (!queue.isEmpty()) {
            var cell = queue.remove();
            for (var dir : Direction.values()) {
                var next = cell.relative(dir);
                if (air.contains(next)) continue;
                var chunk = source.getChunkNow(next.getX() >> 4, next.getZ() >> 4);
                if (chunk == null) return UNKNOWN;
                var block = chunk.getBlockState(next);
                // A second marked intake facing into this room suspends both controllers.
                if (dir == Direction.NORTH && !next.equals(origin) && block.hasBlockEntity()
                        && chunk.getBlockEntity(next) instanceof BarrelBlockEntity other) {
                    var tags = other.getPersistentData();
                    if (tags.contains(HEATING.key) || tags.contains(COOLING.key)) return CONFLICT;
                }
                if (doors && (block.is(Blocks.OAK_DOOR) || block.is(Blocks.IRON_DOOR))) {
                    // The other half is in this same loaded column. Never seal across a thin edge.
                    if (block.getValue(DoorBlock.OPEN)
                            || block.getValue(DoorBlock.FACING).getAxis() != dir.getAxis()) return 0;
                    boolean lower = block.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER;
                    var mate = chunk.getBlockState(lower ? next.above() : next.below());
                    if (mate != block.cycle(DoorBlock.HALF)) return 0;
                    continue;
                }
                if (block.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, next)) continue;
                if (!block.isAir() || air.size() == LIMIT) return 0;
                air.add(next);
                queue.add(next);
            }
        }
        return air.size();
    }

    void sample(BarrelBlockEntity unit) {
        sample(unit, false);
    }

    void sample(BarrelBlockEntity unit, boolean doors) {
        var before = read(unit);
        long now = unit.getLevel().getGameTime();
        long elapsed = now - before.through();
        if (elapsed < PERIOD) return;
        int volume = volume(unit, doors);
        if (volume < 0) return;
        // One all-or-nothing debit per observation. Preserve the 27-cell profile.
        boolean sealed = volume > 0;
        int cycles = Math.ceilDiv(volume, CELLS_PER_CYCLE);
        boolean active = sealed && before.demand() && FridgeEnergy.spendCycles(unit, cycles);
        int drift = sealed ? 1 : 5;
        int change = active ? 3 : 0;
        int next = this == COOLING
                ? Math.max(off, Math.min(ambient, before.temperature() + drift) - change)
                : Math.min(off, Math.max(ambient, before.temperature() - drift) + change);
        new Reading(this, now, before.unknown() + (elapsed - PERIOD), next,
                requesting(next, before.demand()), active).save(unit);
    }
}
