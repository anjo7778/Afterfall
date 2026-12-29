package dev.afterfall;

import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;
import static dev.afterfall.RoomClimate.COOLING;
import static dev.afterfall.RoomClimate.HEATING;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** A narrow heated hall ends at the first block of chunk Z=3. The AC room stays local. */
final class RoomBounds {
    private static final BlockPos WALL = A.south(40);
    private final GameTestHelper h;
    private final HydroFood rig;
    private final RoomCheck fixture;

    RoomBounds(GameTestHelper h, HydroFood rig) {
        this.h = h;
        this.rig = rig;
        fixture = new RoomCheck(h, rig, HEATING);
    }

    private BarrelBlockEntity unit(BlockPos p) { return rig.food.store(p); }

    private void build(BlockPos p, int depth) {
        var level = h.getLevel();
        rig.install(p);
        for (int x = -1; x <= 2; x++) for (int y = -1; y <= 2; y++) for (int z = 0; z <= depth + 1; z++) {
            var at = p.offset(x, y, z);
            if (at.equals(p)) continue;
            h.assertTrue(level.isEmptyBlock(at), "Occupied room site");
            if (x == -1 || x == 2 || y == -1 || y == 2 || z == 0 || z == depth + 1)
                level.setBlockAndUpdate(at, Blocks.GLASS.defaultBlockState());
        }
    }

    private void partition(boolean closed) {
        for (int x = 0; x < 2; x++) for (int y = 0; y < 2; y++)
            h.getLevel().setBlockAndUpdate(A.offset(x, y, 4),
                    (closed ? Blocks.GLASS : Blocks.AIR).defaultBlockState());
    }

    private void absent() {
        var level = h.getLevel();
        var edge = new ChunkPos(WALL);
        h.assertTrue(level.getChunkSource().getChunkNow(edge.x, edge.z) == null
                && !level.getForcedChunks().contains(edge.toLong()), "Far wall unexpectedly loaded or forced");
    }

    private void exposeWall() {
        // Explicit fixture access only, after the negative checks. Never force a boundary ticket.
        var edge = new ChunkPos(WALL);
        var level = h.getLevel();
        var chunk = level.getChunkAt(WALL);
        h.assertTrue(chunk.getBlockState(WALL).is(Blocks.GLASS)
                && !level.getForcedChunks().contains(edge.toLong()), "Missing or forced wall");
    }

    private void pause(BlockPos p, RoomClimate mode, int reason) {
        var owner = unit(p);
        var before = mode.read(owner);
        var energy = FridgeEnergy.read(owner);
        h.assertTrue(h.getLevel().getGameTime() - before.through() >= RoomClimate.PERIOD, "Sample not due");
        for (int i = 0; i < 2; i++) {
            h.assertTrue(RoomClimate.volume(owner) == reason, "Unexpected room classification " + p);
            mode.sample(owner);
            h.assertTrue(before.equals(mode.read(owner)) && energy.equals(FridgeEnergy.read(owner)),
                    "Unresolved room advanced or spent FE");
        }
    }

    private void observe(BlockPos p, RoomClimate mode, int volume, int cost) {
        var owner = unit(p);
        var before = mode.read(owner);
        var energy = FridgeEnergy.read(owner);
        var level = h.getLevel();
        int tickets = level.getForcedChunks().size();
        h.assertTrue(RoomClimate.volume(owner) == volume, "Wrong room size " + p);
        mode.sample(owner);
        var after = mode.read(owner);
        var meter = FridgeEnergy.read(owner);
        int change = (mode == HEATING ? 1 : -1) * (cost > 0 ? 2 : -1);
        long elapsed = level.getGameTime() - before.through();
        h.assertTrue(elapsed >= 4 && after.through() == level.getGameTime()
                && after.temperature() == before.temperature() + change && after.active() == (cost > 0)
                && after.unknown() == before.unknown() + elapsed - 4
                && meter.charge() == energy.charge() - cost && meter.spent() == energy.spent() + cost,
                "Temperature or FE mismatch " + p + " " + after + " " + meter);
        mode.sample(owner);
        h.assertTrue(after.equals(mode.read(owner)) && meter.equals(FridgeEnergy.read(owner))
                && level.getForcedChunks().size() == tickets, "Replay or unexpected ticket");
    }

    private void audit(int spentA, int spentB, int heat, int cool, String stage) {
        rig.audit(A, 649, spentA);
        rig.audit(B, 649, spentB);
        var a = HEATING.read(unit(A));
        var b = COOLING.read(unit(B));
        h.assertTrue(a.temperature() == heat && b.temperature() == cool && a.demand() && b.demand(),
                "Lost temperature or thermostat state");
        LogUtils.getLogger().info("AF_BOUNDS {} A={} B={} paid={}/{}", stage, a, b, spentA, spentB);
    }

    private void finish(String phase) {
        fixture.release();
        LogUtils.getLogger().info("AF_FOOD PASS {} bounds rooms=2 tickets=0", phase);
        h.succeed();
    }

    private void first() {
        var level = h.getLevel();
        build(A, 39);
        build(B, 3);
        partition(true);
        h.runAtTickTime(20, () -> { rig.wire(A, true); rig.wire(B, true); });
        h.runAtTickTime(80, () -> { rig.shaft(A, true); rig.shaft(B, true); });
        h.runAtTickTime(140, () -> { rig.shaft(A, false); rig.shaft(B, false); });
        h.runAtTickTime(170, () -> {
            rig.audit(A, 649, 0);
            rig.audit(B, 649, 0);
            HEATING.start(unit(A), 160);
            COOLING.start(unit(B), 260);
        });
        for (int i = 1; i <= 10; i++) {
            int step = i;
            h.runAtTickTime(170 + 4 * step, () -> {
                if (step == 2) partition(false);
                if (step > 1) exposeWall();
                observe(A, HEATING, step == 1 ? 12 : 156, step == 1 ? 10 : 60);
                observe(B, COOLING, 12, 10);
                if (step == 10) {
                    audit(550, 100, 180, 240, "expanded");
                    finish("outage");
                }
            });
        }
    }

    void run(String phase) {
        fixture.prepare();
        if (phase.equals("outage")) { first(); return; }
        boolean last = phase.equals("verify");
        h.assertTrue(last || phase.equals("return"), "Unknown boundary phase");
        var level = h.getLevel();
        long prior = Math.max(HEATING.read(unit(A)).through(), COOLING.read(unit(B)).through());
        long delay = Math.max(80, prior + 12 - level.getGameTime());
        h.assertTrue(delay + 52 < 540, "Clock catch-up exceeds bounds trial");
        for (int i = 0; i <= 36; i++) {
            int offset = i;
            h.runAtTickTime(delay + offset, () -> {
                absent();
                if (offset == 0) {
                    var edge = new ChunkPos(WALL);
                    h.assertTrue(level.getChunkSource().getChunkNow(edge.x, edge.z - 1) != null,
                            "Hall interior unavailable");
                    if (last) audit(610, 130, 182, 234, "reopen-verify");
                    else audit(550, 100, 180, 240, "reopen-return");
                }
                if (offset == 0 || offset == 12 || offset == 24) {
                    pause(A, HEATING, RoomClimate.UNKNOWN);
                    observe(B, COOLING, 12, 10);
                    absent();
                    LogUtils.getLogger().info("AF_BOUNDS {} retry={} wallLoaded=false forced=false paid={}/{}",
                            phase, offset, FridgeEnergy.read(unit(A)).spent(), FridgeEnergy.read(unit(B)).spent());
                }
                if (offset != 36) return;
                exposeWall();
                observe(A, HEATING, 156, last ? 0 : 60);
                if (!last) {
                    audit(610, 130, 182, 234, "resumed");
                    finish(phase);
                } else {
                    audit(610, 160, 181, 228, "insufficient");
                    partition(true);
                    HEATING.sample(unit(A));
                    audit(610, 160, 181, 228, "same-tick-resize");
                    var spare = A.east();
                    level.setBlockAndUpdate(spare, Blocks.BARREL.defaultBlockState());
                    FridgeEnergy.install(unit(spare), false);
                    HEATING.start(unit(spare), 160);
                }
            });
        }
        if (!last) return;
        h.runAtTickTime(delay + 40, () -> {
            pause(A, HEATING, RoomClimate.CONFLICT);
            pause(A.east(), HEATING, RoomClimate.CONFLICT);
            level.setBlockAndUpdate(A.east(), Blocks.GLASS.defaultBlockState());
        });
        h.runAtTickTime(delay + 44, () -> {
            observe(A, HEATING, 12, 10);
            audit(620, 160, 183, 228, "resized");
            finish(phase);
        });
    }
}
