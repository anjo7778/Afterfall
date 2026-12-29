package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import static dev.afterfall.GovernorSupply.Status.*;

import com.mojang.logging.LogUtils;
import dev.afterfall.GovernorInlets.Office;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;

final class OfficeCheck {
    private static final BlockPos A = new BlockPos(1032, 72, 8);
    private static final BlockPos B = new BlockPos(2056, 72, 8);
    private static UUID id(int n) { return new UUID(3, n); }
    private static final Office EAST = new Office(id(1), id(2), id(3));
    private static final Office WEST = new Office(id(4), id(5), id(6));
    private static final Office NEXT = new Office(id(1), id(2), id(7));

    private static void appoint(GameTestHelper h, SettlementData data, Office office) {
        var site = data.settlement(office.site());
        h.assertTrue(data.register(office.citizen(), Role.CIVILIAN, Role.CIVILIAN.initial,
                new Needs(0, 0, 0), Personality.PRACTICAL) && data.recruit(office.citizen(), site.id())
                && data.governors.appoint(site, office.founder(), office.citizen(), h.getLevel().getGameTime()),
                "native appointment");
    }

    private static void establish(GameTestHelper h, SettlementData data, Office office, BlockPos pos, int amount) {
        var level = h.getLevel();
        h.assertTrue(data.found(office.site(), Owner.PLAYER, office.founder(), pos.getX(), pos.getZ(),
                Optional.empty()), "player settlement");
        appoint(h, data, office);
        h.assertTrue(level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState()), "new inlet");
        var inlet = (ShelterInlet) level.getBlockEntity(pos);
        h.assertTrue(inlet.receiveEnergy(amount + 25, false) == amount + 25 && inlet.importPure(amount) == amount
                && office.link(level, pos, true) && !office.link(level, pos, true), "unique assignment");
    }

    private static void expect(GameTestHelper h, Office office, int amount, BlockPos... positions) {
        var sample = office.report(h.getLevel()).orElseThrow();
        h.assertTrue(sample.complete() && sample.observedMb() == amount
                && sample.stores().keySet().equals(java.util.Set.of(positions)), "office balance " + amount);
    }

    private static void conserved(GameTestHelper h) {
        var level = h.getLevel();
        for (var pos : List.of(A, B)) {
            var tag = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            h.assertTrue(tag.getInt("PureMb") == (pos.equals(A) ? 375 : 625) && tag.getInt("Charge") == 25,
                    "physical balance changed");
        }
    }

    static void run(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable world required");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        String phase = System.getProperty("afterfall.waterCheck");
        if ("observeWrite".equals(phase)) {
            establish(h, data, EAST, A, 375);
            establish(h, data, WEST, B, 625);
            expect(h, EAST, 375, A);
            expect(h, WEST, 625, B);
            var forged = new Office(EAST.site(), WEST.founder(), EAST.citizen());
            h.assertTrue(forged.report(level).isEmpty() && !forged.link(level, A, false)
                    && !WEST.link(level, A, true) && !WEST.link(level, A, false), "wrong founder or claim");
            var site = data.settlement(EAST.site());
            h.assertTrue(data.governors.dismiss(site, EAST.founder()) && EAST.report(level).isEmpty()
                    && !WEST.link(level, A, true), "vacancy must retain location");
            appoint(h, data, NEXT);
            h.assertTrue(EAST.report(level).isEmpty() && !EAST.link(level, A, false), "retired office");
            expect(h, NEXT, 375, A);
            h.assertTrue(WEST.link(level, B, false) && NEXT.link(level, B, true), "authorized reallocation");
            expect(h, WEST, 0);
            expect(h, NEXT, 1000, A, B);
            conserved(h);
            LogUtils.getLogger().info("AF_GOV PASS observeWrite homes=2 vacancy=held succession=1 moved=625 total=1000");
            h.succeed();
            return;
        }
        h.assertTrue("observeRead".equals(phase), "phase");
        level.getChunkAt(A);
        level.getChunkAt(B);
        expect(h, NEXT, 1000, A, B);
        expect(h, WEST, 0);
        h.assertTrue(EAST.report(level).isEmpty() && !WEST.link(level, B, false), "old authority survived");
        conserved(h);
        var old = (ShelterInlet) level.getBlockEntity(B);
        var remote = new ChunkPos(B);
        int[] count = {0};
        for (int t = 10; t <= 1100; t += 10) {
            int tick = t;
            h.runAtTickTime(tick, () -> {
                var chunks = level.getChunkSource();
                if (chunks.getChunkNow(remote.x, remote.z) != null || !old.isRemoved()) {
                    h.assertTrue(count[0] == 0 && tick < 1100, "remote failed to stay unloaded");
                    return;
                }
                var result = NEXT.report(level).orElseThrow();
                h.assertTrue(!result.complete() && result.stores().get(B).status() == UNLOADED
                        && result.observedMb() == (result.stores().get(A).status() == LIVE ? 375 : 0)
                        && !WEST.link(level, B, true), "stale or contested supply");
                expect(h, WEST, 0);
                h.assertTrue(chunks.getChunkNow(remote.x, remote.z) == null
                        && !level.getForcedChunks().contains(remote.toLong()), "observation woke chunk");
                if (++count[0] < 5) return;
                // Explicit fixture access only, after all detached observations.
                level.getChunkAt(A);
                level.getChunkAt(B);
                h.assertTrue(level.getBlockEntity(B) != old, "old machine instance");
                expect(h, NEXT, 1000, A, B);
                h.assertTrue(NEXT.link(level, B, false) && WEST.link(level, B, true), "return assignment");
                expect(h, NEXT, 375, A);
                expect(h, WEST, 625, B);
                conserved(h);
                LogUtils.getLogger().info("AF_GOV PASS observeRead persisted=1000 detached=5 restored=375+625 fe=25+25");
                h.succeed();
            });
        }
    }
}
