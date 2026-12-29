package dev.afterfall;

import static dev.afterfall.GovernorSupply.Status.*;
import static dev.afterfall.OfficeCheck.*;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.block.Blocks;

/** A replacement at the old coordinate cannot volunteer its stock to a previous assignment. */
final class ReplacementCheck {
    private static final BlockPos SLOT = A.east();
    private static final String MARK = "afterfall:governor_inlet_link";

    private static void partial(GameTestHelper h, GovernorSupply.Status status) {
        var sample = EAST.report(h.getLevel()).orElseThrow();
        h.assertTrue(!sample.complete() && sample.stores().size() == 2 && sample.observedMb() == 375
                && new GovernorSupply.Reading(LIVE, 375).equals(sample.stores().get(A))
                && new GovernorSupply.Reading(status, 0).equals(sample.stores().get(SLOT)),
                "unexpected coverage " + status);
        expect(h, WEST, 625, B);
    }

    private static void untouched(GameTestHelper h, ShelterInlet inlet) {
        var tag = inlet.saveWithFullMetadata(h.getLevel().registryAccess());
        h.assertTrue(tag.getInt("PureMb") == 275 && tag.getInt("Charge") == 35 && inlet.getEnergyStored() == 35,
                "replacement balances changed");
        conserved(h);
    }

    static void run(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server only");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
        var phase = System.getProperty("afterfall.waterCheck");
        if ("observeWrite".equals(phase)) {
            var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
            establish(h, data, EAST, A, 375);
            establish(h, data, WEST, B, 625);
            var state = ShelterInlet.BLOCK.get().defaultBlockState();
            h.assertTrue(level.setBlockAndUpdate(SLOT, state) && EAST.link(level, SLOT, true), "empty link");
            var original = (ShelterInlet) level.getBlockEntity(SLOT);
            expect(h, EAST, 375, A, SLOT);
            h.assertTrue(original.getPersistentData().hasUUID(MARK)
                    && level.setBlockAndUpdate(SLOT, Blocks.AIR.defaultBlockState()), "remove empty original");
            partial(h, UNKNOWN);
            h.assertTrue(level.setBlockAndUpdate(SLOT, state), "fresh inlet");
            var replacement = (ShelterInlet) level.getBlockEntity(SLOT);
            h.assertTrue(replacement != original && replacement.receiveEnergy(310, false) == 310
                    && replacement.importPure(275) == 275, "replacement seed");
        } else {
            h.assertTrue("observeRead".equals(phase), "phase");
            // Only the fixture reopens the two synthetic chunks.
            level.getChunkAt(A);
            level.getChunkAt(B);
        }

        var current = (ShelterInlet) level.getBlockEntity(SLOT);
        partial(h, STALE);
        h.assertTrue(!EAST.link(level, SLOT, true) && !WEST.link(level, SLOT, true)
                && !WEST.link(level, SLOT, false) && !current.getPersistentData().contains(MARK),
                "automatic adoption or foreign release");
        untouched(h, current);
        if ("observeWrite".equals(phase)) {
            LogUtils.getLogger().info("AF_GOV PASS observeWrite missing=unknown replacement=stale partial=375");
        } else {
            h.assertTrue(EAST.link(level, SLOT, false) && !current.getPersistentData().contains(MARK),
                    "release stale claim");
            expect(h, EAST, 375, A);
            h.assertTrue(EAST.link(level, SLOT, true), "explicit fresh assignment");
            expect(h, EAST, 650, A, SLOT);
            h.assertTrue(EAST.link(level, SLOT, false) && !current.getPersistentData().contains(MARK)
                    && EAST.link(level, SLOT, true), "matched unlink and relink");
            // Simulate conflicting metadata. Do not disclose, rewrite or erase another link's marker.
            var other = level.getBlockEntity(B).getPersistentData().getUUID(MARK);
            current.getPersistentData().putUUID(MARK, other);
            partial(h, STALE);
            h.assertTrue(!EAST.link(level, SLOT, false) && !WEST.link(level, SLOT, true)
                    && other.equals(current.getPersistentData().getUUID(MARK)), "foreign marker overwritten");
            partial(h, STALE);
            untouched(h, current);
            LogUtils.getLogger().info("AF_GOV PASS observeRead stale=held explicit=650 conflict=preserved fe=35");
        }
        h.succeed();
    }
}
