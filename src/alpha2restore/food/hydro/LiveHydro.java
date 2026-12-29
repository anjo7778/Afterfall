package dev.afterfall;

import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;
import static dev.afterfall.HydroFood.gen;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;

/** Read-only comparison against twin direct-fed rotors in the same ticking chunks. */
final class LiveHydro {
    private final GameTestHelper h;
    private final HydroFood rig;
    private final FridgeGameCheck food;
    private final BlockPos[] lanes = {A, B};
    private final int[] previous = new int[2];
    private final int[] delivered = new int[2];
    private final String phase;
    private final Set<Long> tickets = new HashSet<>();
    // Keep ticking through the flush without writing persistent forced chunks into the next boot.
    private static final TicketType<Long> CONTINUITY =
            TicketType.create("afterfall_live_hydro", Long::compare, 40);
    private boolean cutFlushed;
    private int activeAfterFlush;
    private boolean resumed;
    private long cold;
    private long warm;
    private int temperature = 20;

    LiveHydro(GameTestHelper helper, HydroFood rig, String phase) {
        h = helper;
        this.rig = rig;
        this.phase = phase;
        food = rig.food;
    }

    private BlockPos twin(BlockPos p) { return gen(p).east(8); }

    private void power(BlockPos p, boolean on) {
        rig.shaft(p, on);
        rig.shaft(p.east(8), on);
    }

    private int reference(BlockPos p) {
        var meter = FridgeEnergy.read(food.store(twin(p).west()));
        h.assertTrue(!meter.source() && meter.spent() == 0, "Direct control changed");
        return meter.charge();
    }

    private void keepTicking() {
        var source = h.getLevel().getChunkSource();
        for (var p : lanes) {
            var chunk = new ChunkPos(p);
            source.addRegionTicket(CONTINUITY, chunk, 2, chunk.toLong());
        }
    }

    private void traceChunks(String stage) {
        var level = h.getLevel();
        var center = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        LogUtils.getLogger().info("AF_CONTINUITY {} stage={} time={} forced={} runnerTick={} A={} B={}",
                phase, stage, level.getGameTime(), level.getForcedChunks().size(),
                level.shouldTickBlocksAt(center.toLong()),
                level.shouldTickBlocksAt(new ChunkPos(A).toLong()), level.shouldTickBlocksAt(new ChunkPos(B).toLong()));
    }

    private void audit(boolean flowing, boolean log) {
        String failure = null;
        for (int i = 0; i < lanes.length; i++) {
            var p = lanes[i];
            var sink = FridgeEnergy.read(food.store(p));
            var grid = rig.measure(p);
            int generated = reference(p);
            int credit = sink.spent() + sink.charge();
            if (log || credit + grid.rotor() + grid.wire() != generated)
                LogUtils.getLogger().info("AF_LIVE {} lane={} generated={} rotor={} wire={} spent={} held={} age={}",
                        phase, i, generated, grid.rotor(), grid.wire(), sink.spent(), sink.charge(),
                        FridgeAging.read(food.store(p).getItem(0)).age());
            h.assertTrue(!sink.source() && generated == credit + grid.rotor() + grid.wire(),
                    "Wired FE diverged from independent generator " + i);
            if (flowing) {
                int produced = generated - previous[i];
                int received = credit - delivered[i];
                var level = h.getLevel();
                boolean ticking = level.shouldTickBlocksAt(new ChunkPos(p).toLong());
                boolean shaft = !level.isEmptyBlock(gen(p).south());
                boolean active = ticking && shaft && grid.wire() > 0 && produced == 11 && received == 11;
                if (log || !active || cutFlushed)
                    LogUtils.getLogger().info("AF_FLOW {} time={} lane={} ticking={} shaft={} produced={} received={} rotor={} wire={} spent={} held={}",
                            phase, level.getGameTime(), i, ticking, shaft, produced, received, grid.rotor(),
                            grid.wire(), sink.spent(), sink.charge());
                if (!active && failure == null) failure = "Inactive lane " + i + " generated " + produced
                        + " delivered " + received + " wire " + grid.wire() + " ticking " + ticking + " shaft " + shaft;
            }
            previous[i] = generated;
            delivered[i] = credit;
        }
        if (failure != null) throw new IllegalStateException(failure);
        if (flowing && cutFlushed) {
            h.assertTrue(h.getLevel().getForcedChunks().isEmpty(), "Unexpected persistent tickets after checkpoint");
            activeAfterFlush++;
        }
    }

    // Independent evidence outside the world. Never write it back into the game.
    private void witness(String name, boolean write) {
        StringBuilder value = new StringBuilder();
        for (var p : lanes) {
            var store = food.store(p);
            if (name.equals("cut")) {
                var meter = Path.of("buffer-" + p.getX());
                try {
                    int held = FridgeEnergy.read(store).charge();
                    if (write) Files.writeString(meter, Integer.toString(held), StandardOpenOption.CREATE_NEW);
                    else if (!resumed) h.assertTrue(Integer.parseInt(Files.readString(meter)) == held, "Cut buffer");
                } catch (IOException ex) { throw new UncheckedIOException(ex); }
            }
            value.append(FridgeEnergy.read(store).spent()).append(' ').append(FridgeAging.sensor(store));
            for (int slot = 0; slot < 2; slot++) {
                var stack = store.getItem(slot);
                value.append(' ').append(stack.getCount());
                if (!stack.isEmpty()) value.append(FridgeAging.read(stack));
            }
        }
        var path = Path.of("live-" + name);
        try {
            if (write) Files.writeString(path, value, StandardOpenOption.CREATE_NEW);
            else h.assertTrue(Files.readString(path).equals(value.toString()), "Food, meter or sensor rollback " + name);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void stock(boolean split) {
        food.cabinets(temperature, food.start + food.gap + cold + warm);
        food.check(A, 0, split ? 3 : 4, cold, warm);
        food.check(B, 0, 3, cold + warm, 0);
        if (split) food.check(B, 1, 1, cold, warm);
        food.emptyFrom(split ? 2 : 1);
    }

    private void step(boolean split, boolean full) {
        var before = FridgeEnergy.read(food.store(A));
        temperature = Math.clamp(temperature + (before.charge() >= 10 ? -2 : 2), 20, 80);
        if (temperature <= 40) cold++; else warm++;
        rig.sample(full);
        stock(split);
    }

    // This namespace runs one empty structure. Capture its padded footprint before forcing either lane.
    private void identifyTickets() {
        var level = h.getLevel();
        var center = new ChunkPos(h.absolutePos(BlockPos.ZERO));
        var forced = level.getForcedChunks();
        // A placement on a chunk boundary can have more than one runner center.
        int centers = 0;
        for (int x = center.x - 1; x <= center.x + 1; x++) {
            for (int z = center.z - 1; z <= center.z + 1; z++) {
                Set<Long> square = new HashSet<>();
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) square.add(ChunkPos.asLong(x + dx, z + dz));
                if (forced.containsAll(square)) {
                    tickets.addAll(square);
                    centers++;
                } else if (x == center.x && z == center.z) {
                    throw new IllegalStateException("Current GameTest center lacks its margin " + center);
                }
            }
        }
        h.assertTrue(forced.size() == tickets.size() && level.getChunkSource().getChunkNow(center.x, center.z) != null,
                "Unexpected tickets outside current runner footprint");
        LogUtils.getLogger().info("AF_LIVE center {} current={} centers={} padded={}", phase, center, centers, tickets.size());
        for (var p : lanes)
            h.assertTrue(tickets.add(new ChunkPos(p).toLong()), "Circuit overlaps runner or other lane");
    }

    private void flush() {
        var level = h.getLevel();
        var forced = level.getForcedChunks();
        h.assertTrue(level.getServer() instanceof GameTestServer && FridgeEnergy.LIVE
                && forced.size() == tickets.size() && forced.containsAll(tickets), "Ticket ownership changed");
        for (long ticket : tickets) level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        h.assertTrue(level.getForcedChunks().isEmpty(), "Temporary checkpoint tickets remained");
        h.assertTrue(level.getServer().saveEverything(true, true, true), "Live flush failed");
        LogUtils.getLogger().info("AF_LIVE flush {} cleared={} remaining=0", phase, tickets.size());
    }

    private void crash() {
        if (!cutFlushed || activeAfterFlush != 6 || !(h.getLevel().getServer() instanceof GameTestServer) || !"cut".equals(phase)
                || !"true".equals(System.getenv("GITHUB_ACTIONS"))
                || !"github-hosted".equals(System.getenv("AF_LIVE_RUNNER"))
                || !Path.of("").toAbsolutePath().equals(Path.of(System.getenv("RUNNER_TEMP"), "food-restart")))
            throw new IllegalStateException("Not the disposable hosted process");
        try {
            Files.writeString(Path.of("live-cut-marker"), "active-86", StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        System.err.println("AF_LIVE verified active cut exit=86");
        System.err.flush();
        Runtime.getRuntime().halt(86);
    }

    private void finish() {
        flush();
        LogUtils.getLogger().info("AF_FOOD PASS {} live stock=7 drops=0 cold={} warm={} gap={}",
                phase, cold, warm, food.gap);
        h.succeed();
    }

    private void start() {
        var level = h.getLevel();
        for (var p : lanes) {
            rig.install(p);
            rig.rotor(twin(p));
            level.setBlockAndUpdate(twin(p).west(), Blocks.BARREL.defaultBlockState());
            food.store(twin(p).west()).getPersistentData().putBoolean("afterfall:direct_reference", true);
            FridgeEnergy.install(food.store(twin(p).west()), false);
        }
        h.runAtTickTime(20, () -> { for (var p : lanes) rig.wire(p, true); });
        h.runAtTickTime(80, () -> power(B, true));
        h.runAtTickTime(100, () -> {
            food.start = level.getGameTime();
            for (var p : lanes) new FridgeAging.Sensor(food.start, 20).save(food.store(p));
            var lot = new ItemStack(Items.BEEF, 7);
            CustomData.update(DataComponents.CUSTOM_DATA, lot, tag -> tag.putString("other", "retained"));
            FridgeAging.enroll(lot, 40, food.start);
            food.store(A).setItem(0, lot);
            food.move(3, 0);
            stock(false);
        });
        for (int i = 1; i <= 80; i++) {
            int tick = i;
            h.runAtTickTime(100 + i, () -> {
                step(false, false);
                if (tick == 20) power(A, true);
                if (tick >= 75) audit(tick > 75, tick >= 79);
                if (tick == 80) {
                    h.assertTrue(reference(A) == 649 && reference(B) == 1089 && warm > 0 && temperature == 20,
                            "Initial generation or temperature");
                    witness("live", true);
                    saveTotals();
                    finish();
                }
            });
        }
    }

    void run() {
        var level = h.getLevel();
        identifyTickets();
        for (var p : lanes) {
            level.setChunkForced(p.getX() >> 4, p.getZ() >> 4, true);
            level.getChunkAt(p);
        }
        if (phase.equals("live")) { start(); return; }
        boolean cut = phase.equals("cut");
        boolean verify = phase.equals("verify");
        String prior = cut ? "live" : verify ? "recover" : "cut";
        witness(prior, false);
        resumed = true;
        for (int i = 0; i < 2; i++) {
            int expected = saved(prior, i);
            int actual = reference(lanes[i]);
            LogUtils.getLogger().info("AF_LIVE {} opened lane={} checkpoint={} direct={}", phase, i, expected, actual);
            // An orderly GameTest shutdown can finish additional ticks. A hard cut must match exactly.
            h.assertTrue(cut ? actual >= expected && (actual - expected) % 11 == 0 : actual == expected,
                    "Unexpected direct generation at reopen");
            previous[i] = actual;
        }
        var history = FridgeAging.read(food.store(A).getItem(0)).history();
        food.start = history.startTick();
        cold = history.coldTicks();
        warm = history.warmTicks();
        food.gap = history.unknownTicks();
        stock(!cut);
        if (verify) {
            for (int tick : new int[]{40, 120}) h.runAtTickTime(tick, () -> {
                witness(prior, false);
                stock(true);
                audit(false, true);
                for (int i = 0; i < 2; i++) rig.audit(lanes[i], saved("recover", i), FridgeEnergy.read(food.store(lanes[i])).spent());
                if (tick == 120) finish();
            });
            return;
        }
        h.assertTrue(cut || phase.equals("recover"), "Unexpected live phase");
        // The server harness can reopen behind the saved game clock. Replayed samples must be inert.
        long delay = Math.max(60, history.throughTick() + 5 - level.getGameTime());
        h.assertTrue(delay < 400, "Unexpected clock rollback");
        h.runAtTickTime(40, () -> {
            if (level.getGameTime() <= history.throughTick()) {
                for (var p : lanes) FridgeAging.sample(food.store(p));
                witness(prior, false);
            }
            for (int i = 0; i < 2; i++) {
                int delta = reference(lanes[i]) - previous[i];
                h.assertTrue(delta >= 0 && delta <= 41 * 11 && delta % 11 == 0, "Unexplained startup credit");
            }
            audit(false, true);
        });
        h.runAtTickTime(delay, () -> {
            witness(prior, false);
            audit(false, true);
            food.gap += level.getGameTime() - history.throughTick();
        });
        for (int i = 1; i <= 36; i++) {
            int tick = i;
            h.runAtTickTime(delay + i, () -> {
                step(!cut || tick > 10, true);
                if (cut && tick == 10) {
                    food.move(1, 1);
                    stock(true);
                }
                // Overlap the normal circuit tickets for ten ticks before withdrawing them.
                if (cut && tick == 20) keepTicking();
                audit(true, tick >= 29 && (tick <= 30 || tick == 36));
                if (cut && tick == 30) {
                    witness("cut", true);
                    saveTotals();
                    traceChunks("before");
                    flush();
                    traceChunks("after");
                    cutFlushed = true;
                }
                if (tick == 36) {
                    if (cut) {
                        traceChunks("interrupt");
                        crash();
                    }
                    else {
                        saveTotals();
                        for (var p : lanes) power(p, false);
                    }
                }
            });
        }
        if (!cut) h.runAtTickTime(delay + 76, () -> {
            for (int i = 0; i < 2; i++) rig.audit(lanes[i], previous[i], FridgeEnergy.read(food.store(lanes[i])).spent());
            stock(true);
            witness("recover", true);
            finish();
        });
    }

    private void saveTotals() {
        try {
            Files.writeString(Path.of("totals-" + phase), previous[0] + " " + previous[1], StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private int saved(String checkpoint, int i) {
        try {
            return Integer.parseInt(Files.readString(Path.of("totals-" + checkpoint)).split(" ")[i]);
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
}
