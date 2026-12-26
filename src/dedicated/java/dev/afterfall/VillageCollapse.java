package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Properties;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;

/** Check one unbroken calendar, a client-emptied chest and the original roster across a restart. */
final class VillageCollapse {
    private static final Path CHECKPOINT = Path.of("afterfall-village.properties");
    private final EnumSet<District.Stage> seen = EnumSet.noneOf(District.Stage.class);
    private final Properties snapshot = new Properties();
    private BlockPos bell;
    private BlockPos chest;
    private District district;
    private RegionalOutbreak data;
    private long lastTime;
    private long lastDay;
    private long firstTime;
    private final VillageJourney journey = new VillageJourney();
    private boolean looted;

    void start(ServerLevel level, BlockPos meeting, List<Responder> team) {
        bell = meeting;
        district = District.at(bell.getX(), bell.getZ());
        data = RegionalOutbreak.get(level);
        lastTime = firstTime = level.getDayTime();
        for (var person : team) snapshot.setProperty(person.role.id, person.getStringUUID());
        chest = findChest(level);
    }

    private BlockPos findChest(ServerLevel level) {
        var center = new ChunkPos(bell);
        var positions = new ArrayList<BlockPos>();
        for (int x = center.x - 3; x <= center.x + 3; x++) {
            for (int z = center.z - 3; z <= center.z + 3; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk != null) positions.addAll(chunk.getBlockEntitiesPos());
            }
        }
        positions.sort(Comparator.comparingDouble(bell::distSqr));
        for (var pos : positions) {
            if (!(level.getBlockEntity(pos) instanceof ChestBlockEntity box)) continue;
            var table = box.getLootTable();
            if (table == null || !table.location().getPath().startsWith("chests/village/")) continue;
            LogUtils.getLogger().info("AF_COLLAPSE unopened={} table={}", pos, table.location());
            return pos.immutable();
        }
        throw new IllegalStateException("AF_COLLAPSE no generated village loot near " + bell);
    }

    boolean tick(ServerLevel level) throws IOException {
        long now = level.getDayTime();
        require(now == lastTime + 1, "clock jumped from " + lastTime + " to " + now);
        lastTime = now;
        require(now <= 193_000L, "district never closed");
        if (!looted) {
            if (!journey.prepare(level, bell, chest, snapshot)) return false;
            looted = true;
            inspectDay(level);
            // Return to normal tick speed for the Day 5 wound and Day 7 medication.
            level.getServer().tickRateManager().requestGameToSprint(96_040 - (int) now);
            return false;
        }
        require(level.players().size() == 1 && level.players().getFirst().isAlive(), "player died or disconnected");
        journey.awaitAction(level.players().getFirst(), now, snapshot);
        // The actual broadcaster samples the calendar every 20 ticks. Do not advance its ledger here.
        if (now < 24_000L || now % 24_000L != 40) return false;
        inspectDay(level);
        if (data.report(level.getSeed(), district).stage() != District.Stage.OFFLINE) return false;
        require(seen.size() == District.Stage.values().length, "missing stages " + seen);
        checkClosed(level);
        var survivor = level.players().getFirst();
        snapshot.setProperty("infection", Integer.toString(Infection.remaining(survivor)));
        snapshot.setProperty("health", Float.toString(survivor.getHealth()));
        snapshot.setProperty("food", Integer.toString(survivor.getFoodData().getFoodLevel()));
        snapshot.setProperty("bell", Long.toString(bell.asLong()));
        snapshot.setProperty("chest", Long.toString(chest.asLong()));
        snapshot.setProperty("day", Long.toString(lastDay));
        snapshot.setProperty("time", Long.toString(now));
        try (var output = Files.newOutputStream(CHECKPOINT)) {
            snapshot.store(output, "Expected values only. Never write these into the world.");
        }
        LogUtils.getLogger().info("AF_COLLAPSE PASS day={} continuousTicks={} connectedTicks={} stages={} empty={}",
                lastDay, now - firstTime, survivor.tickCount, seen, chest);
        return true;
    }

    private void inspectDay(ServerLevel level) {
        require(data.readable() && data.day() == lastDay + 1 && data.day() == OutbreakCalendar.day(lastTime),
                "calendar mismatch at " + lastTime + ", ledger day " + data.day());
        lastDay = data.day();
        var report = data.report(level.getSeed(), district);
        seen.add(report.stage());
        VillageJourney.checkPlayer(level.players().getFirst(), snapshot, lastDay);
        journey.dawn(level.players().getFirst(), lastDay);
        require(level.getBlockEntity(chest) instanceof ChestBlockEntity box && box.getLootTable() == null
                && box.isEmpty(), "chest replenished on day " + lastDay);
        var survivor = level.players().getFirst();
        LogUtils.getLogger().info("AF_COLLAPSE day={} tick={} stage={} health={} food={} kits={} hospital={} rations={}",
                lastDay, lastTime, report.stage(), survivor.getHealth(), survivor.getFoodData().getFoodLevel(), report.aid(),
                data.remaining(level.getSeed(), district, DistrictService.HOSPITAL),
                data.remaining(level.getSeed(), district, DistrictService.MILITARY));
    }

    BlockPos open() throws IOException {
        try (var input = Files.newInputStream(CHECKPOINT)) {
            snapshot.load(input);
        }
        bell = BlockPos.of(Long.parseLong(snapshot.getProperty("bell")));
        chest = BlockPos.of(Long.parseLong(snapshot.getProperty("chest")));
        district = District.at(bell.getX(), bell.getZ());
        lastDay = Long.parseLong(snapshot.getProperty("day"));
        return bell;
    }

    void verifyReload(ServerLevel level) {
        require(level.getDayTime() >= Long.parseLong(snapshot.getProperty("time")), "world rewound");
        data = RegionalOutbreak.get(level);
        require(data.readable() && data.day() == lastDay && data.posted(district), "lost district history");
        require(level.getBlockEntity(chest) instanceof ChestBlockEntity box && box.getLootTable() == null
                && box.isEmpty(), "chest regenerated on restart");
        checkClosed(level);
        var survivor = level.players().getFirst();
        VillageJourney.checkPlayer(survivor, snapshot, lastDay);
        int saved = Integer.parseInt(snapshot.getProperty("infection"));
        int remaining = Infection.remaining(survivor);
        require(Infection.enabled() && remaining > 0 && Infection.reserve(survivor) == 0
                && Math.abs(saved - remaining - survivor.tickCount / 20) <= 2, "infection changed across restart");
        LogUtils.getLogger().info("AF_COURSE restart saved={} active={} ticks={}", saved, remaining, survivor.tickCount);
        require(survivor.getHealth() == Float.parseFloat(snapshot.getProperty("health"))
                && survivor.getFoodData().getFoodLevel() == Integer.parseInt(snapshot.getProperty("food")),
                "health or hunger changed on restart");
        LogUtils.getLogger().info("AF_REOPEN PASS day={} bell={} chest={} empty=true services=closed", lastDay, bell, chest);
    }

    private void checkClosed(ServerLevel level) {
        long seed = level.getSeed();
        require(level.getBlockState(bell).is(Blocks.BELL) && data.posted(district)
                && data.report(seed, district).equals(new District.Report(District.Stage.OFFLINE, 0)),
                "lost post or closure");
        for (var service : DistrictService.values()) {
            require(data.remaining(seed, district, service) == 0, "stock available after closure " + service);
        }
        var team = level.getEntitiesOfClass(Responder.class, new AABB(bell).inflate(32), person -> person.assignedTo(bell));
        require(team.size() == 4 && team.stream().map(person -> person.role).distinct().count() == 4, "roster changed " + team.size());
        for (var person : team) {
            require(person.getStringUUID().equals(snapshot.getProperty(person.role.id)) && !person.onDuty(),
                    "unexpected replacement or active duty " + person.role.id);
        }
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new IllegalStateException("AF_COLLAPSE " + why);
    }
}
