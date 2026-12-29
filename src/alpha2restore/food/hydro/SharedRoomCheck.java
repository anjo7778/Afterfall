package dev.afterfall;

import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;
import static dev.afterfall.RoomClimate.COOLING;
import static dev.afterfall.RoomClimate.HEATING;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Two actual supplies. A shared enclosure must pause both units, regardless of call order. */
final class SharedRoomCheck {
    private final GameTestHelper h;
    private final HydroFood rig;
    private final RoomCheck fixture;
    private final String profile;
    private final RoomClimate left, right;

    SharedRoomCheck(GameTestHelper helper, HydroFood rig, String profile) {
        h = helper;
        this.rig = rig;
        this.profile = profile;
        left = profile.equals("SHARED_COOLING") ? COOLING : HEATING;
        right = profile.equals("SHARED_HEATING") ? HEATING : COOLING;
        fixture = new RoomCheck(h, rig, left);
    }

    private BarrelBlockEntity unit(BlockPos p) { return rig.food.store(p); }
    private RoomClimate mode(BlockPos p) { return p.equals(A) ? left : right; }
    private int initial(BlockPos p) { return mode(p) == COOLING ? 260 : 160; }
    private int delta(BlockPos p) { return mode(p) == COOLING ? -2 : 2; }

    private void build() {
        var level = h.getLevel();
        rig.install(A);
        rig.install(B);
        // Two short legs and a passage behind the wheel troughs. The bridge crosses a chunk seam.
        var air = new HashSet<BlockPos>();
        for (int x = 0; x < 18; x++) for (int y = 0; y < 2; y++) for (int z = 1; z <= 7; z++)
            if (z >= 6 || x < 2 || x >= 16) air.add(A.offset(x, y, z));
        h.assertTrue(air.size() == 112 && air.contains(B.south()), "Unexpected footprint");
        var walls = new HashSet<BlockPos>();
        for (var cell : air) {
            h.assertTrue(level.isEmptyBlock(cell), "Obstructed room");
            for (var direction : Direction.values()) {
                var side = cell.relative(direction);
                if (!air.contains(side) && !side.equals(A) && !side.equals(B)) walls.add(side);
            }
        }
        for (var side : walls) {
            h.assertTrue(level.isEmptyBlock(side), "Dirty shell at " + side);
            level.setBlockAndUpdate(side, Blocks.GLASS.defaultBlockState());
        }
        partition(8, true);
    }

    private void partition(int x, boolean closed) {
        for (int y = 0; y < 2; y++) for (int z = 6; z <= 7; z++) {
            var pos = A.offset(x, y, z);
            h.assertTrue(h.getLevel().isEmptyBlock(pos) == closed, "Unexpected partition");
            h.getLevel().setBlockAndUpdate(pos, (closed ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
        }
    }

    private record Image(RoomClimate.Reading a, RoomClimate.Reading b,
                         FridgeEnergy.State feA, FridgeEnergy.State feB) {}

    private Image image() {
        return new Image(left.read(unit(A)), right.read(unit(B)),
                FridgeEnergy.read(unit(A)), FridgeEnergy.read(unit(B)));
    }

    private void conflict(boolean reverse) {
        var before = image();
        long now = h.getLevel().getGameTime();
        for (var p : new BlockPos[]{A, B}) {
            var owner = unit(p);
            var reading = mode(p).read(owner);
            h.assertTrue(RoomClimate.volume(owner) == RoomClimate.CONFLICT && reading.demand()
                    && now - reading.through() >= RoomClimate.PERIOD && FridgeEnergy.read(owner).charge() >= 50,
                    "Conflict requires two funded, due controllers");
        }
        for (var p : reverse ? new BlockPos[]{B, A, A, B} : new BlockPos[]{A, B, B, A}) {
            mode(p).sample(unit(p));
            h.assertTrue(before.equals(image()), "Shared room mutated on " + p);
        }
    }

    private void independent(BlockPos p, int volume, int debit) {
        var owner = unit(p);
        var mode = mode(p);
        var before = mode.read(owner);
        var power = FridgeEnergy.read(owner);
        long now = h.getLevel().getGameTime();
        h.assertTrue(RoomClimate.volume(owner) == volume && now - before.through() >= 4, "Expected split");
        mode.sample(owner);
        var expected = new RoomClimate.Reading(mode, now, before.unknown() + now - before.through() - 4,
                before.temperature() + delta(p), true, true);
        var meter = FridgeEnergy.read(owner);
        h.assertTrue(mode.read(owner).equals(expected) && meter.spent() == power.spent() + debit
                && meter.charge() == power.charge() - debit, "Incorrect independent temperature or charge");
        var once = image();
        mode.sample(owner);
        h.assertTrue(once.equals(image()), "Duplicate independent update");
    }

    private final int[] credits = new int[2];

    private void moving(int tick) {
        conflict(tick % 2 == 0);
        for (var p : new BlockPos[]{A, B}) {
            var flow = rig.measure(p);
            var sink = FridgeEnergy.read(unit(p));
            int lane = p.equals(A) ? 0 : 1;
            int credit = sink.charge() + sink.spent();
            h.assertTrue(flow.wire() > 0 && (tick == 118 || credit == credits[lane] + 11) && sink.spent() == (p.equals(A) ? 20 : 30)
                    && credit + flow.rotor() + flow.wire() == (tick - 81) * 11, "Unbalanced active feed");
            credits[lane] = credit;
            LogUtils.getLogger().info("AF_SHARED {} tick={} lane={} wire={} held={} spent={}", profile,
                    tick, p.equals(A) ? "A" : "B", flow.wire(), sink.charge(), sink.spent());
        }
    }

    private void check(String stage, int steps, int paidA, int paidB) {
        rig.audit(A, 649, paidA);
        rig.audit(B, 869, paidB);
        var state = image();
        h.assertTrue(state.a.temperature() == initial(A) + steps * delta(A)
                && state.b.temperature() == initial(B) + steps * delta(B), "Duplicate thermal effect");
        LogUtils.getLogger().info("AF_SHARED {} {} steps={} {}", profile, stage, steps, state);
    }

    // The independent checkpoint is a comparison only. Nothing is injected on reopen.
    private void witness(String phase, boolean write) {
        var file = Path.of("shared-" + phase);
        try {
            if (write) Files.writeString(file, image().toString(), StandardOpenOption.CREATE_NEW);
            else h.assertTrue(Files.readString(file).equals(image().toString()), "Reopen changed controller state");
        } catch (IOException error) { throw new UncheckedIOException(error); }
    }

    private void finish(String phase) {
        if (!phase.equals("verify")) witness(phase, true);
        fixture.release();
        LogUtils.getLogger().info("AF_FOOD PASS {} {} rooms=2 tickets=0", phase, profile.toLowerCase(Locale.ROOT));
        h.succeed();
    }

    void run(String phase) {
        fixture.prepare();
        if (phase.equals("outage")) {
            build();
            h.runAtTickTime(20, () -> { rig.wire(A, true); rig.wire(B, true); });
            h.runAtTickTime(80, () -> { rig.shaft(A, true); rig.shaft(B, true); });
            h.runAtTickTime(110, () -> { left.start(unit(A), initial(A)); right.start(unit(B), initial(B)); });
            h.runAtTickTime(114, () -> {
                independent(A, 52, 20);
                independent(B, 56, 30);
                partition(8, false);
            });
            h.runAtTickTime(118, () -> moving(118));
            h.runAtTickTime(119, () -> moving(119));
            h.runAtTickTime(140, () -> rig.shaft(A, false));
            h.runAtTickTime(160, () -> rig.shaft(B, false));
            h.runAtTickTime(190, () -> {
                conflict(false);
                check(phase, 1, 20, 30);
                finish(phase);
            });
            return;
        }
        boolean last = phase.equals("verify");
        h.assertTrue(last || phase.equals("return"), "Wrong shared phase");
        String prior = last ? "return" : "outage";
        witness(prior, false);
        long through = Math.max(image().a.through(), image().b.through());
        long delay = Math.max(60, through + 12 - h.getLevel().getGameTime());
        h.assertTrue(delay + 44 < 540, "Clock behind shared checkpoint");
        for (int offset : new int[]{0, 8, 20}) h.runAtTickTime(delay + offset, () -> {
            witness(prior, false);
            conflict(offset != 8);
            check("reopen-" + phase, last ? 2 : 1, last ? 40 : 20, last ? 60 : 30);
        });
        int x = last ? 12 : 8;
        h.runAtTickTime(delay + 24, () -> {
            conflict(false);
            partition(x, true);
            independent(B, last ? 40 : 56, last ? 20 : 30);
            independent(A, last ? 68 : 52, last ? 30 : 20);
            var once = image();
            partition(x, false);
            left.sample(unit(A));
            right.sample(unit(B));
            h.assertTrue(once.equals(image()), "Same-tick merge charged again");
        });
        h.runAtTickTime(delay + 40, () -> {
            conflict(true);
            check(phase, last ? 3 : 2, last ? 70 : 40, last ? 80 : 60);
            finish(phase);
        });
    }
}
