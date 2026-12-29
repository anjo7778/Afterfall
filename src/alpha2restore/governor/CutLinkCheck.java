package dev.afterfall;

import static dev.afterfall.OfficeCheck.*;
import static dev.afterfall.SplitLinkCheck.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.block.Blocks;

/** Hosted process interruption after a native chunk flush, before assignment storage saves. */
final class CutLinkCheck {
    static boolean enabled() {
        return "github-hosted".equals(System.getenv("AF_LINK_RUNNER"));
    }

    private static final String CUT = "link-cut";
    private static final String REPLACEMENT_REGION = "world/region/r.4.0.mca";
    private static volatile boolean unchanged;

    static void beforeOpen(Path copy, Path original) throws IOException {
        if (unchanged || Files.exists(copy.resolve("world/session.lock")))
            throw new IOException("Expected unopened interrupted world");
        for (var name : List.of(LEDGER, REGION, REPLACEMENT_REGION))
            if (Files.mismatch(original.resolve(name), copy.resolve(name)) != -1)
                throw new IOException("Changed interruption input");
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
        UUID previous = stamp(ledger, NEW);
        physical(h, NEW, previous, 0, 0);
        Files.copy(ledger, root.resolve("baseline.dat"));

        h.assertTrue(level.setBlockAndUpdate(NEW, Blocks.AIR.defaultBlockState())
                && WEST.link(level, NEW, false), "release empty original");
        seed(h, NEW, 425, 45);
        h.assertTrue(EAST.link(level, NEW, true), "new assignment");
        UUID replacement = level.getBlockEntity(NEW).getPersistentData().getUUID(MARK);
        h.assertTrue(!previous.equals(replacement) && level.getForcedChunks().isEmpty(), "unsafe cut");

        // Save chunks alone. A whole-server flush would also commit the new office assignment.
        level.getChunkSource().save(true);
        expect(h, EAST, 1075, A, OLD, NEW);
        expect(h, WEST, 625, B);
        physical(h, OLD, stamp(ledger, OLD), 275, 35);
        physical(h, NEW, replacement, 425, 45);
        conserved(h);
        h.assertTrue(level.getForcedChunks().isEmpty() && stamp(ledger, NEW).equals(previous)
                && Files.mismatch(ledger, root.resolve("baseline.dat")) == -1, "ledger advanced before cut");

        // The external witness is comparison-only. Never write it into the world.
        Files.writeString(root.resolve(CUT), replacement.toString(), StandardOpenOption.CREATE_NEW);
        System.err.println("AF_GOV_CUT chunk=flushed ledger=old replacements=1 tickets=0 exit=86");
        System.err.flush();
        Runtime.getRuntime().halt(86);
        throw new IllegalStateException("Expected process interruption");
    }

    private static void reopen(GameTestHelper h, Path copy) throws IOException {
        var original = copy.resolveSibling("observeWrite");
        var baseline = original.resolve("baseline.dat");
        var ledger = copy.resolve(LEDGER);
        var replacement = UUID.fromString(Files.readString(original.resolve(CUT)));
        h.assertTrue(unchanged && Files.mismatch(baseline, ledger) == -1
                && !replacement.equals(stamp(ledger, NEW)), "missing interrupted generation");
        releaseRunner(h);
        var level = h.getLevel();
        level.getChunkAt(A);
        level.getChunkAt(B);
        for (int pass = 0; pass < 2; pass++) {
            expect(h, EAST, 650, A, OLD);
            partial(h, WEST, B, 625, NEW);
            physical(h, OLD, stamp(baseline, OLD), 275, 35);
            physical(h, NEW, replacement, 425, 45);
            conserved(h);
            h.assertTrue(level.getForcedChunks().isEmpty(), "unexpected ticket");
            if (pass == 0) {
                for (var office : List.of(EAST, WEST))
                    h.assertTrue(!office.link(level, NEW, false) && !office.link(level, NEW, true),
                            "disputed assignment changed");
                h.assertTrue(level.getServer().saveEverything(true, true, true), "post-cut save");
                h.assertTrue(Files.mismatch(baseline, ledger) == -1, "saved dispute changed");
            }
        }
        LogUtils.getLogger().info("AF_GOV PASS observeRead cut=86 stale=1 denied=4 live=650+625 excluded=425 fe=25+25+35+45 tickets=0");
    }
}
