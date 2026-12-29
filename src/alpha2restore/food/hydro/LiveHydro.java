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
    private final SharedRoomCheck room;
    private final Set<Long> tickets = new HashSet<>();
    // Keep ticking through the flush without writing persistent forced chunks into the next boot.
    private static final TicketType<Long> CONTINUITY =
            TicketType.create("afterfall_live_hydro", Long::compare, 40);
    private boolean cutFlushed;
    private int limitedTicks;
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
        room = "true".equals(System.getenv("AF_LIVE_SHARED")) ? new SharedRoomCheck(h, rig, "SHARED_MIXED") : null;
    }

    // Shift the reference trough north within the same chunk to clear the shared enclosure.
    private BlockPos twinSite(BlockPos p) { return p.east(8).north(room == null ? 0 : 7); }
    private BlockPos twin(BlockPos p) { return gen(twinSite(p)); }

    private void power(BlockPos p, boolean on) {
        rig.shaft(p, on);
        rig.shaft(twinSite(p), on);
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
                        room == null ? FridgeAging.read(food.store(p).getItem(0)).age() : "n/a");
            h.assertTrue(!sink.source() && generated == credit + grid.rotor() + grid.wire(),
                    "Wired FE diverged from independent generator " + i);
            if (flowing) {
                int produced = generated - previous[i];
                int received = credit - delivered[i];
                var level = h.getLevel();
                boolean ticking = level.shouldTickBlocksAt(new ChunkPos(p).toLong());
                boolean shaft = !level.isEmptyBlock(gen(p).south());
                int rate = limitedTicks == 0 ? 11 : i == 0 ? 7 : 9;
                boolean active = ticking && shaft && grid.wire() > 0 && produced == 11 && received == rate;
                if (limitedTicks > 0)
                    active &= grid.rotor() == 0 && grid.wire() == 11 + limitedTicks * (11 - rate);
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

    private void installReference(BlockPos p) {
        rig.rotor(twin(p));
        h.getLevel().setBlockAndUpdate(twin(p).west(), Blocks.BARREL.defaultBlockState());
        food.store(twin(p).west()).getPersistentData().putBoolean("afterfall:direct_reference", true);
        FridgeEnergy.install(food.store(twin(p).west()), false);
    }

    private void start() {
        var level = h.getLevel();
        for (var p : lanes) {
            rig.install(p);
            installReference(p);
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
        if (room != null) { runRoom(); return; }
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

    private TornRoom fault;
    private final boolean[] newer = new boolean[2];
    private final String order = System.getenv("AF_TORN_ORDER");

    private String checkpointName(String name) {
        return TornRoom.ENABLED && (name.equals("recover") || name.equals("verify")) ? name + "-" + order : name;
    }

    // Read only. A newer chunk must contain its entire matching meter and thermostat, or neither.
    private void tornProof(String name, boolean write) {
        var value = room.image();
        try {
            for (int i = 0; i < 2; i++) {
                String image = i == 0 ? value.a() + " " + value.feA() : value.b() + " " + value.feB();
                Path file = Path.of("snapshot-" + name + "-" + i);
                if (write) Files.writeString(file, image, StandardOpenOption.CREATE_NEW);
                else {
                    boolean old = Files.readString(file).equals(image);
                    newer[i] = Files.readString(Path.of("snapshot-next-" + i)).equals(image);
                    h.assertTrue(old != newer[i], "Mixed or missing lane state");
                    h.assertTrue(TornRoom.GUARD ? old :
                            "N".equals(order) || (i == 0 ? "A" : "B").equals(order) == newer[i],
                            "Unexpected chunk generation " + order);
                }
            }
            if (!write) {
                String mask = (newer[0] ? "1" : "0") + (newer[1] ? "1" : "0");
                Files.writeString(Path.of("mask-" + order), mask, StandardOpenOption.CREATE_NEW);
                LogUtils.getLogger().info("AF_TORN recovered order={} mask={}", order, mask);
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private void loadMask() {
        try {
            var mask = Files.readString(Path.of("mask-" + order));
            h.assertTrue(mask.matches("[01]{2}"), "Bad recovery mask");
            for (int i = 0; i < 2; i++) newer[i] = mask.charAt(i) == '1';
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    // Hold only thermostat state and spent FE fixed during normal shutdown. Generators may
    // continue to run until the last tick. A hard cut must also recover the exact buffers.
    private void roomProof(String name, boolean write) {
        var value = room.image();
        String proof = value.a() + " " + value.b() + " " + value.feA().spent() + " " + value.feB().spent();
        if (name.equals("cut")) proof = value.toString();
        var path = Path.of("room-proof-" + checkpointName(name));
        try {
            if (write) Files.writeString(path, proof, StandardOpenOption.CREATE_NEW);
            else h.assertTrue(proof.equals(Files.readString(path)), "Changed room checkpoint " + name);
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private void roomState(int steps, boolean tentative) {
        var value = room.image();
        int a = tentative ? 70 : 20 * steps + (newer[0] ? 30 : 0);
        int b = tentative ? 80 : 30 * steps + (newer[1] ? 20 : 0);
        h.assertTrue(value.a().temperature() == 160 + 2 * steps + (newer[0] ? 2 : 0)
                && value.b().temperature() == 260 - 2 * steps - (newer[1] ? 2 : 0)
                && value.feA().spent() == a && value.feB().spent() == b, "Replayed debit or temperature");
        LogUtils.getLogger().info("AF_LIVE_ROOM {} steps={} tentative={} {}", phase, steps, tentative, value);
    }

    private void split(boolean tentative) {
        int x = tentative ? 12 : 8;
        room.partition(x, true);
        room.independent(B, tentative ? 40 : 56, tentative ? 20 : 30);
        room.independent(A, tentative ? 68 : 52, tentative ? 30 : 20);
        room.partition(x, false);
    }

    private void finishRoom(int steps) {
        room.conflict(true);
        roomState(steps, false);
        roomProof(phase, true);
        saveTotals();
        flush();
        LogUtils.getLogger().info("AF_FOOD PASS {} live-room controllers=2 tickets=0", phase);
        h.succeed();
    }

    private void runRoom() {
        var level = h.getLevel();
        if (phase.equals("live")) {
            room.build();
            for (var p : lanes) installReference(p);
            h.runAtTickTime(20, () -> { for (var p : lanes) rig.wire(p, true); });
            h.runAtTickTime(80, () -> power(A, true));
            h.runAtTickTime(96, () -> power(B, true));
            h.runAtTickTime(110, () -> {
                RoomClimate.HEATING.start(food.store(A), 160);
                RoomClimate.COOLING.start(food.store(B), 260);
            });
            h.runAtTickTime(114, () -> {
                room.independent(A, 52, 20);
                room.independent(B, 56, 30);
                room.partition(8, false);
            });
            for (int i = 0; i <= 6; i++) {
                int tick = i;
                h.runAtTickTime(120 + i, () -> {
                    room.conflict(tick % 2 == 0);
                    audit(tick > 0, true);
                    if (tick == 6) {
                        h.assertTrue(previous[0] == 495 && previous[1] == 319, "Incorrect initial generation");
                        finishRoom(1);
                    }
                });
            }
            return;
        }
        boolean cut = phase.equals("cut");
        boolean recover = phase.equals("recover");
        h.assertTrue(cut || recover || phase.equals("verify"), "Unexpected live room phase");
        String prior = cut ? "live" : recover ? "cut" : "recover";
        int steps = cut ? 1 : recover ? 2 : 3;
        if (TornRoom.ENABLED && recover) tornProof("cut", false);
        else {
            if (TornRoom.ENABLED && !cut) loadMask();
            roomProof(prior, false);
        }
        roomState(steps, false);
        for (int i = 0; i < lanes.length; i++) {
            int checkpoint = saved(prior, i) + (recover && newer[i] ? 66 : 0);
            int actual = reference(lanes[i]);
            LogUtils.getLogger().info("AF_LIVE_ROOM {} lane={} saved={} opened={}", phase, i, checkpoint, actual);
            h.assertTrue(recover ? actual == checkpoint : actual >= checkpoint && (actual - checkpoint) % 11 == 0,
                    "Unexpected generation at room reopen");
            previous[i] = actual;
        }
        long through = Math.max(room.image().a().through(), room.image().b().through());
        long delay = Math.max(60, through + 5 - level.getGameTime());
        h.assertTrue(delay < 400, "Room clock rollback");
        h.runAtTickTime(40, () -> {
            for (int i = 0; i < lanes.length; i++) {
                int delta = reference(lanes[i]) - previous[i];
                h.assertTrue(delta >= 0 && delta <= 41 * 11 && delta % 11 == 0, "Room startup credit");
            }
            audit(false, true);
        });
        h.runAtTickTime(delay, () -> {
            room.conflict(false);
            roomState(steps, false);
            audit(false, true);
        });
        for (int i = 1; i <= 36; i++) {
            int tick = i;
            h.runAtTickTime(delay + tick, () -> {
                if (tick == 10 || (cut && tick == 31)) {
                    room.conflict(true);
                    split(tick == 31);
                    roomState(steps + (tick == 31 ? 2 : 1), tick == 31);
                } else if (tick < 10 || tick >= 14 && (!cut || tick <= 30 || tick >= 35)) {
                    room.conflict(tick % 2 == 0);
                }
                if (cut && tick == 20) keepTicking();
                audit(true, tick == 10 || tick >= 29);
                if (TornRoom.GUARD && cut && tick >= 28 && tick < 36) {
                    FridgeEnergy.limitNextReceipt(food.store(A), 7);
                    FridgeEnergy.limitNextReceipt(food.store(B), 9);
                    limitedTicks++;
                }
                if (cut && tick == 30) {
                    roomProof("cut", true);
                    if (TornRoom.ENABLED) tornProof("cut", true);
                    saveTotals();
                    traceChunks("before");
                    flush();
                    traceChunks("after");
                    if (TornRoom.ENABLED) fault = new TornRoom(level);
                    cutFlushed = true;
                }
                if (tick == 36) {
                    if (cut) {
                        roomState(3, true);
                        traceChunks("interrupt");
                        if (TornRoom.ENABLED) {
                            tornProof("next", true);
                            fault.duringSave(this::crash);
                        } else crash();
                    } else finishRoom(steps + 1);
                }
            });
        }
    }

    private void saveTotals() {
        try {
            Files.writeString(Path.of("totals-" + checkpointName(phase)), previous[0] + " " + previous[1], StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private int saved(String checkpoint, int i) {
        try {
            return Integer.parseInt(Files.readString(Path.of("totals-" + checkpointName(checkpoint))).split(" ")[i]);
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
}
