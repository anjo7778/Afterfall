package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.SettlementRoster.Needs;
import dev.afterfall.SettlementRoster.Owner;
import dev.afterfall.SettlementRoster.Personality;
import dev.afterfall.SettlementRoster.Role;
import dev.afterfall.SettlementRoster.Settlement;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A full player pantry must neither destroy a reservation nor allow a second return. */
@GameTestHolder(Afterfall.MOD_ID)
public final class WarehouseBreadGameTest {
    private static final UUID HOME = new UUID(17, 1);
    private static final UUID OWNER = new UUID(17, 2);
    private static final UUID RESIDENT = new UUID(17, 3);
    private static final BlockPos PICKUP = new BlockPos(8, 64, 0);
    private static final Depot DEPOT = new Depot(0, 64, 0, 1, 0, 0, Optional.empty(), false);

    private final GameTestHelper h;
    private final Path file;
    private DimensionDataStorage storage;
    private SettlementData data;
    private Settlement site;
    private byte[] previous;
    private int reopens;

    private WarehouseBreadGameTest(GameTestHelper helper) throws IOException {
        h = helper;
        var dir = Files.createTempDirectory("afterfall-bread-");
        file = dir.resolve(SettlementData.FILE_NAME + ".dat");
        dir.toFile().deleteOnExit();
        file.toFile().deleteOnExit();
        open();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 2000)
    public static void fullPantryPreservesOneReturn(GameTestHelper h) throws IOException {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "isolated GameTest server required");
        new WarehouseBreadGameTest(h).start();
    }

    private void open() {
        storage = new DimensionDataStorage(file.getParent().toFile(), DataFixers.getDataFixer(),
                h.getLevel().registryAccess());
        data = SettlementData.fromStorage(storage).orElseThrow();
        site = data.settlement(HOME);
    }

    private void checkpoint(String phase, Runnable next) {
        h.assertTrue(data.isDirty(), phase + " did not schedule a save");
        storage.save();
        awaitWrite(phase, next, 200);
    }

    // NeoForge publishes asynchronously. Only retry waiting for a new file generation.
    // Never retry a mutation or a failed state assertion.
    private void awaitWrite(String phase, Runnable next, int remaining) {
        byte[] bytes;
        try {
            bytes = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        } catch (IOException e) {
            throw new UncheckedIOException(phase, e);
        }
        if (bytes == null || Arrays.equals(previous, bytes)) {
            h.assertTrue(remaining > 0, phase + " save did not arrive");
            h.runAfterDelay(1, () -> awaitWrite(phase, next, remaining - 1));
            return;
        }
        previous = bytes;
        open();
        reopens++;
        h.assertTrue(site != null && !data.isDirty(), phase + " missing or dirty on reopen");
        next.run();
    }

    private void check(int pantry, int reserved, int personal, int intervals, int hunger) {
        var store = data.warehouse.get(site);
        var office = data.governors.office(site);
        String at = " after reopen " + reopens;
        h.assertTrue(OWNER.equals(site.owner()) && data.civilianHome(RESIDENT) == site
                && office != null && office.citizen().equals(RESIDENT) && office.mode() == Governor.Mode.PAUSED,
                "ownership or assignment changed" + at);
        h.assertTrue(DEPOT.equals(data.depot(site)) && store != null && PICKUP.equals(store.pickup)
                && store.drop.equals(new BlockPos(0, 64, 0)) && store.trip == null, "depot or trip changed" + at);
        for (var good : SupplyWarehouse.Good.values()) {
            int expected = good == SupplyWarehouse.Good.BREAD ? reserved : 0;
            h.assertTrue(store.count(good) == expected, "wrong warehouse " + good + at);
        }
        h.assertTrue(data.camps.bread(site) == pantry, "wrong pantry balance" + at);
        h.assertTrue(new Ration(personal, (long) intervals * Ration.INTERVAL, false).equals(data.ration(RESIDENT)),
                "wrong personal stock or clock" + at);
        var people = data.survivors();
        h.assertTrue(people.size() == 1 && people.getFirst().needs().equals(new Needs(hunger, 0, 0)),
                "resident needs changed" + at);
    }

    private void start() {
        h.assertTrue(data.found(HOME, Owner.PLAYER, OWNER, 0, 0, Optional.empty()), "founding failed");
        site = data.settlement(HOME);
        h.assertTrue(data.register(RESIDENT, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                Personality.PRACTICAL) && data.recruit(RESIDENT, HOME), "resident unavailable");
        h.assertTrue(data.governors.appoint(site, OWNER, RESIDENT, 0)
                && data.governors.setMode(site, OWNER, Governor.Mode.PAUSED), "cannot pause governor");
        h.assertTrue(data.update(site, null, DEPOT) && data.warehouse.mark(site, OWNER, PICKUP),
                "cannot mark warehouse");
        h.assertTrue(data.deposit(site, OWNER, 0), "initial deposit failed");
        checkpoint("deposit", this::reserve);
    }

    private void reserve() {
        check(1, 0, 0, 0, 0);
        h.assertTrue(data.warehouse.reserve(site, OWNER, SupplyWarehouse.Good.BREAD), "last loaf refused");
        check(0, 1, 0, 0, 0);
        checkpoint("reserve", this::refill);
    }

    private void refill() {
        check(0, 1, 0, 0, 0);
        h.assertTrue(!data.warehouse.reserve(site, OWNER, SupplyWarehouse.Good.BREAD) && !data.isDirty(),
                "empty pantry funded another reservation");
        for (int i = 0; i < 64; i++) {
            h.assertTrue(data.deposit(site, OWNER, 1), "refill failed at " + i);
        }
        check(64, 1, 0, 0, 0);
        checkpoint("refill", this::refuse);
    }

    private void refuse() {
        check(64, 1, 0, 0, 0);
        h.assertTrue(!data.warehouse.recall(site, OWNER, 2) && !data.isDirty(), "full pantry accepted recall");
        check(64, 1, 0, 0, 0);
        h.assertTrue(data.simulate(RESIDENT, Ration.INTERVAL, true, true), "resident did not draw a ration");
        check(63, 1, 1, 1, 4);
        checkpoint("ration", this::recall);
    }

    private void recall() {
        check(63, 1, 1, 1, 4);
        h.assertTrue(!data.warehouse.recall(site, RESIDENT, Ration.INTERVAL) && !data.isDirty(),
                "non-owner recalled bread");
        check(63, 1, 1, 1, 4);
        h.assertTrue(data.warehouse.recall(site, OWNER, Ration.INTERVAL), "valid recall refused");
        check(64, 0, 1, 1, 4);
        checkpoint("return", this::eat);
    }

    private void eat() {
        check(64, 0, 1, 1, 4);
        // The fifth interval consumes one loaf and draws another, opening a real slot for a replay.
        for (int i = 2; i <= 5; i++) {
            h.assertTrue(data.simulate(RESIDENT, (long) i * Ration.INTERVAL, true, true), "missed interval " + i);
        }
        check(63, 0, 1, 5, 0);
        checkpoint("meal", this::rejectReplay);
    }

    private void rejectReplay() {
        check(63, 0, 1, 5, 0);
        long now = 5L * Ration.INTERVAL;
        h.assertTrue(!data.simulate(RESIDENT, now, true, true) && !data.isDirty(), "meal replayed");
        h.assertTrue(!data.warehouse.recall(site, OWNER, now) && !data.isDirty(), "duplicate return");
        check(63, 0, 1, 5, 0);
        h.assertTrue(reopens == 6, "missing checkpoint");
        LogUtils.getLogger().info("AF_BREAD PASS reopens=6 deposited=65 returned=1 eaten=1 pantry=63 personal=1 reserved=0 replay=0");
        h.succeed();
    }
}
