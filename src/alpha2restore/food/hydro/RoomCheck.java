package dev.afterfall;

import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Two 27-cell rooms, separate alternators and copper circuits. Orderly saves only. */
final class RoomCheck {
    private final GameTestHelper h;
    private final HydroFood rig;
    private final Set<Long> tickets = new HashSet<>();
    private final BlockPos vent = A.south(2).east(2).above();
    private final RoomClimate mode;
    private final boolean cooling;
    private long base;
    private long gap;

    RoomCheck(GameTestHelper h, HydroFood rig, RoomClimate mode) {
        this.mode = mode;
        this.cooling = mode == RoomClimate.COOLING;
        this.h = h;
        this.rig = rig;
    }

    private BarrelBlockEntity unit(BlockPos p) { return rig.food.store(p); }

    private void build(BlockPos p) {
        rig.install(p);
        var level = h.getLevel();
        for (int x = -2; x <= 2; x++) for (int y = -1; y <= 3; y++) for (int z = 0; z <= 4; z++) {
            var at = p.offset(x, y, z);
            if (at.equals(p)) continue;
            h.assertTrue(level.isEmptyBlock(at), "Occupied room fixture");
            if (Math.abs(x) == 2 || y == -1 || y == 3 || z == 0 || z == 4)
                level.setBlockAndUpdate(at, Blocks.GLASS.defaultBlockState());
        }
        h.assertTrue(RoomClimate.volume(unit(p)) == 27, "Invalid room");
    }

    private void expect(BlockPos p, int step, int temperature, boolean demand, boolean active, int spent) {
        var expected = new RoomClimate.Reading(mode, base + step * RoomClimate.PERIOD, gap, temperature, demand, active);
        var actual = mode.read(unit(p));
        var energy = FridgeEnergy.read(unit(p));
        h.assertTrue(actual.equals(expected) && energy.spent() == spent,
                "Room " + p + " step " + step + " expected " + expected + " spent " + spent
                        + " actual " + actual + " " + energy);
    }

    private void sample() {
        for (var p : new BlockPos[]{A, B}) {
            var owner = unit(p);
            var before = FridgeEnergy.read(owner);
            mode.sample(owner);
            var reading = mode.read(owner);
            var after = FridgeEnergy.read(owner);
            int cost = reading.active() ? 10 : 0;
            mode.sample(owner);
            h.assertTrue(before.charge() - after.charge() == cost && after.spent() - before.spent() == cost
                    && after.equals(FridgeEnergy.read(owner)) && reading.equals(mode.read(owner)),
                    "Room energy or replay mismatch");
        }
    }

    private void saved(boolean restored) {
        for (var p : new BlockPos[]{A, B}) h.assertTrue(RoomClimate.volume(unit(p)) == 27, "Changed enclosure");
        int end = restored ? 20 : 55;
        if (cooling) {
            // Same 23 C at the second checkpoint, opposite demand from opposite approach directions.
            expect(A, end, restored ? 230 : 255, true, restored, restored ? 350 : 200);
            expect(B, end, restored ? 230 : 240, !restored, false, restored ? 450 : 350);
        } else {
            expect(A, end, restored ? 190 : 165, true, restored, restored ? 350 : 200);
            expect(B, end, restored ? 200 : 190, false, restored, restored ? 350 : 250);
        }
        rig.audit(A, restored ? 638 : 209, restored ? 350 : 200);
        rig.audit(B, 1100, cooling ? (restored ? 450 : 350) : (restored ? 350 : 250));
    }

    private void report(String stage) {
        for (var p : new BlockPos[]{A, B})
            LogUtils.getLogger().info("AF_ROOM {} {} volume={} {} {}", stage, p.equals(A) ? "A" : "B",
                    RoomClimate.volume(unit(p)), mode.read(unit(p)), FridgeEnergy.read(unit(p)));
    }

    private void finish(String phase) {
        report(phase);
        release();
        LogUtils.getLogger().info("AF_FOOD PASS {} {} rooms=2 tickets=0", phase, cooling ? "cooling" : "heating");
        h.succeed();
    }

    void release() {
        var level = h.getLevel();
        var forced = level.getForcedChunks();
        h.assertTrue(forced.size() == tickets.size() && forced.containsAll(tickets), "Unexpected test tickets");
        for (long key : tickets) level.setChunkForced(ChunkPos.getX(key), ChunkPos.getZ(key), false);
        h.assertTrue(level.getForcedChunks().isEmpty() && level.getServer().saveEverything(true, true, true),
                "Room checkpoint failed");
    }

    void prepare() {
        var level = h.getLevel();
        var center = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        for (long key : level.getForcedChunks().toLongArray()) {
            h.assertTrue(Math.abs(ChunkPos.getX(key) - center.x) <= 2 && Math.abs(ChunkPos.getZ(key) - center.z) <= 2,
                    "Unknown runner ticket");
            tickets.add(key);
        }
        h.assertTrue(tickets.contains(center.toLong()), "Missing current batch center");
        for (var p : new BlockPos[]{A, B}) {
            var chunk = new ChunkPos(p);
            h.assertTrue(tickets.add(chunk.toLong()), "Circuit overlaps test center");
            level.setChunkForced(chunk.x, chunk.z, true);
            level.getChunkAt(p);
        }
    }

    void run(String phase) {
        var level = h.getLevel();
        prepare();
        if (phase.equals("outage")) {
            build(A);
            build(B);
            h.runAtTickTime(20, () -> { rig.wire(A, true); rig.wire(B, true); });
            h.runAtTickTime(80, () -> { rig.shaft(A, true); rig.shaft(B, true); });
            h.runAtTickTime(100, () -> rig.shaft(A, false));
            h.runAtTickTime(120, () -> {
                rig.audit(A, 209, 0);
                base = level.getGameTime();
                mode.start(unit(A), cooling ? 260 : 160);
                mode.start(unit(B), cooling ? 290 : 170);
            });
            h.runAtTickTime(181, () -> rig.shaft(B, false));
            for (int i = 1; i <= 55; i++) {
                int step = i;
                h.runAtTickTime(120 + step * RoomClimate.PERIOD, () -> {
                    sample();
                    if (step == 20) expect(A, step, cooling ? 220 : 200, false, true, 200);
                    if (step == 40) expect(A, step, cooling ? 240 : 180, true, false, 200);
                    if (step == 41) {
                        expect(A, step, cooling ? 241 : 179, true, false, 200);
                        rig.audit(A, 209, 200);
                    }
                    if (step == 55) { saved(false); finish(phase); }
                });
            }
            return;
        }

        boolean verify = phase.equals("verify");
        h.assertTrue(verify || phase.equals("return"), "Unknown room phase");
        var prior = mode.read(unit(A));
        base = prior.through() - (verify ? 20 : 55) * RoomClimate.PERIOD;
        gap = prior.unknown();
        long delay = Math.max(60, prior.through() + 8 - level.getGameTime());
        int steps = verify ? (cooling ? 11 : 9) : 20;
        h.assertTrue(delay + steps * RoomClimate.PERIOD < 540, "Clock catch-up exceeds room fixture");
        h.runAtTickTime(delay, () -> {
            saved(verify);
            report("reopen-" + phase);
            base = level.getGameTime();
            gap += base - prior.through();
            if (verify) {
                level.removeBlock(vent, false);
                h.assertTrue(RoomClimate.volume(unit(A)) == 0 && RoomClimate.volume(unit(B)) == 27, "Wall isolation");
            }
        });
        for (int i = 1; i <= steps; i++) {
            int step = i;
            h.runAtTickTime(delay + step * RoomClimate.PERIOD, () -> {
                sample();
                if (verify) {
                    if (step == 1) {
                        expect(A, step, cooling ? 235 : 185, true, false, 350);
                        expect(B, step, cooling ? 231 : 199, false, false, cooling ? 450 : 350);
                        report("open");
                        level.setBlockAndUpdate(vent, Blocks.GLASS.defaultBlockState());
                    }
                    if (step == 2) expect(A, step, cooling ? 233 : 187, true, true, 360);
                    if (step == 9) {
                        expect(A, step, cooling ? 220 : 200, false, true, 430);
                        expect(B, step, cooling ? 239 : 191, false, false, cooling ? 450 : 350);
                    }
                    if (cooling && step == 10) expect(B, step, 240, true, false, 450);
                    if (cooling && step == 11) {
                        expect(A, step, 222, false, false, 430);
                        expect(B, step, 238, true, true, 460);
                    }
                    if (step == steps) {
                        rig.audit(A, 638, 430);
                        rig.audit(B, 1100, cooling ? 460 : 350);
                        finish(phase);
                    }
                } else {
                    if (step == 5) {
                        expect(A, step, cooling ? 260 : 160, true, false, 200);
                        if (cooling) expect(B, step, 230, true, true, 400);
                        else expect(B, step, 185, false, false, 250);
                        rig.shaft(A, true);
                    }
                    if (step == 6) expect(A, step, cooling ? 258 : 162, true, true, 210);
                    if (step == 15) rig.shaft(A, false);
                    if (step == 20) { saved(true); finish(phase); }
                }
            });
        }
    }
}
