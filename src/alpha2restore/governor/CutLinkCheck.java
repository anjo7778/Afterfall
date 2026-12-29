package dev.afterfall;

import static dev.afterfall.OfficeCheck.*;
import static dev.afterfall.SplitLinkCheck.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.IOUtilities;

/** Hosted process interruption after saving assignments alone, leaving both inlet regions untouched. */
final class CutLinkCheck {
    static boolean enabled() {
        return "github-hosted".equals(System.getenv("AF_LINK_RUNNER"));
    }

    private static final String REPLACEMENT_REGION = "world/region/r.4.0.mca";
    private static volatile boolean unchanged;

    static void beforeOpen(Path copy, Path original) throws IOException {
        if (unchanged || Files.exists(copy.resolve("world/session.lock")))
            throw new IOException("Expected unopened interrupted world");
        for (var name : List.of(LEDGER, REGION, REPLACEMENT_REGION))
            if (Files.mismatch(original.resolve(name), copy.resolve(name)) != -1)
                throw new IOException("Changed interruption input");
        for (var region : List.of(REGION, REPLACEMENT_REGION))
            if (Files.mismatch(witness(original, region), copy.resolve(region)) != -1)
                throw new IOException("Interrupted region differs from baseline");
        unchanged = true;
    }

    static void run(GameTestHelper h) throws IOException {
        if (!enabled() || !(h.getLevel().getServer() instanceof GameTestServer))
            throw new IllegalStateException("Hosted GameTest required");
        switch (System.getProperty("afterfall.waterCheck")) {
            case "observeWrite" -> interrupt(h, profile("observeWrite"));
            case "observeRead" -> reopen(h, profile("observeRead"));
            default -> throw new IllegalStateException("Unexpected cut profile");
        }
    }

    private static void interrupt(GameTestHelper h, Path root) throws IOException {
        releaseRunner(h);
        var level = h.getLevel();
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        establish(h, data, EAST, A, 375);
        establish(h, data, WEST, B, 625);
        seed(h, OLD, 275, 35);
        h.assertTrue(EAST.link(level, OLD, true)
                && level.setBlockAndUpdate(NEW, ShelterInlet.BLOCK.get().defaultBlockState())
                && WEST.link(level, NEW, true), "initial assignments");
        expect(h, EAST, 650, A, OLD);
        expect(h, WEST, 625, B, NEW);
        flush(h, "baseline");
        var ledger = root.resolve(LEDGER);
        physical(h, NEW, stamp(ledger, NEW), 0, 0);
        physical(h, OLD, stamp(ledger, OLD), 275, 35);
        var baseline = Files.copy(ledger, root.resolve("baseline.dat"));
        for (var region : List.of(REGION, REPLACEMENT_REGION))
            Files.copy(root.resolve(region), witness(root, region));

        // Replace only an empty machine. Reverse the other binding with its full balance intact.
        h.assertTrue(level.setBlockAndUpdate(NEW, Blocks.AIR.defaultBlockState())
                && WEST.link(level, NEW, false)
                && level.setBlockAndUpdate(NEW, ShelterInlet.BLOCK.get().defaultBlockState())
                && EAST.link(level, NEW, true), "replace empty inlet");
        h.assertTrue(EAST.link(level, OLD, false) && WEST.link(level, OLD, true), "reassign stocked inlet");
        expect(h, EAST, 375, A, NEW);
        expect(h, WEST, 900, B, OLD);
        h.assertTrue(level.getForcedChunks().isEmpty(), "unexpected ticket before save");

        // Use native saved data only. No chunk flush, save substitution or injected metadata.
        level.getDataStorage().save();
        // NeoForge queues SavedData writes. Join that queue once before inspecting either assignment.
        IOUtilities.waitUntilIOWorkerComplete();
        var stocked = stamp(ledger, OLD);
        var replaced = stamp(ledger, NEW);
        boolean stockedChanged = !stocked.equals(stamp(baseline, OLD));
        boolean stockedMatches = stocked.equals(level.getBlockEntity(OLD).getPersistentData().getUUID(MARK));
        boolean replacedChanged = !replaced.equals(stamp(baseline, NEW));
        boolean replacedMatches = replaced.equals(level.getBlockEntity(NEW).getPersistentData().getUUID(MARK));
        System.err.println("AF_GOV flush joined stocked changed=" + stockedChanged + " live=" + stockedMatches);
        System.err.println("AF_GOV flush joined replacement changed=" + replacedChanged + " live=" + replacedMatches);
        h.assertTrue(stockedChanged, "stocked assignment unchanged");
        h.assertTrue(stockedMatches, "stocked assignment differs from live marker");
        h.assertTrue(replacedChanged, "replacement assignment unchanged");
        h.assertTrue(replacedMatches, "replacement assignment differs from live marker");
        physical(h, OLD, stocked, 275, 35);
        physical(h, NEW, replaced, 0, 0);
        conserved(h);
        for (var region : List.of(REGION, REPLACEMENT_REGION))
            h.assertTrue(Files.mismatch(root.resolve(region), witness(root, region)) == -1,
                    "region advanced before cut");
        h.assertTrue(level.getForcedChunks().isEmpty(), "unsafe cut");
        System.err.println("AF_GOV_CUT ledger=flushed regions=old changed=2 tickets=0 exit=86");
        System.err.flush();
        Runtime.getRuntime().halt(86);
        throw new IllegalStateException("Expected process interruption");
    }

    // Comparison only. Never install these snapshots into a world.
    private static Path witness(Path root, String region) {
        return root.resolve("baseline-" + Path.of(region).getFileName());
    }

    private static void reopen(GameTestHelper h, Path copy) throws IOException {
        var original = copy.resolveSibling("observeWrite");
        var baseline = original.resolve("baseline.dat");
        var ledger = copy.resolve(LEDGER);
        h.assertTrue(unchanged && Files.mismatch(original.resolve(LEDGER), ledger) == -1,
                "changed interrupted ledger");
        for (var pos : List.of(OLD, NEW))
            h.assertTrue(!stamp(baseline, pos).equals(stamp(ledger, pos)), "missing advanced claim");
        releaseRunner(h);
        var level = h.getLevel();
        level.getChunkAt(A);
        level.getChunkAt(B);
        for (int pass = 0; pass < 2; pass++) {
            partial(h, EAST, A, 375, NEW);
            partial(h, WEST, B, 625, OLD);
            physical(h, OLD, stamp(baseline, OLD), 275, 35);
            physical(h, NEW, stamp(baseline, NEW), 0, 0);
            conserved(h);
            h.assertTrue(level.getForcedChunks().isEmpty(), "unexpected ticket");
            if (pass == 0) {
                for (var office : List.of(EAST, WEST))
                    for (var pos : List.of(OLD, NEW))
                        h.assertTrue(!office.link(level, pos, false) && !office.link(level, pos, true),
                                "disputed assignment changed");
                h.assertTrue(level.getServer().saveEverything(true, true, true), "post-cut save");
                h.assertTrue(Files.mismatch(original.resolve(LEDGER), ledger) == -1, "saved dispute changed");
            }
        }
        LogUtils.getLogger().info("AF_GOV PASS observeRead ledger-first=86 stale=2 denied=8 live=375+625 excluded=275+0 fe=25+25+35+0 tickets=0");
    }
}
