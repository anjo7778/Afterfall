package dev.afterfall;

import static dev.afterfall.OfficeCheck.*;

import com.mojang.logging.LogUtils;
import dev.afterfall.GovernorInlets.Office;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;

/** Public disposable ledger only. Phase 4 has no founder transfer command. */
final class AuthorityCheck {
    private static final Office NEW_OWNER = new Office(EAST.site(), new UUID(4, 1), EAST.citizen());
    private static final Office SUCCESSOR = new Office(WEST.site(), WEST.founder(), new UUID(4, 2));

    private static SettlementData changedOwner(GameTestHelper h, SettlementData data) {
        var level = h.getLevel();
        var tag = data.save(new CompoundTag(), level.registryAccess());
        var sites = tag.getList("Settlements", Tag.TAG_COMPOUND);
        for (int i = 0; i < sites.size(); i++) {
            var site = sites.getCompound(i);
            if (EAST.site().toString().equals(site.getString("Id")))
                site.putString("Owner", NEW_OWNER.founder().toString());
        }
        var revised = SettlementData.load(tag, level.registryAccess());
        revised.setDirty();
        level.getDataStorage().set(SettlementData.FILE_NAME, revised);
        return revised;
    }

    private static void held(GameTestHelper h, SettlementData data) {
        var level = h.getLevel();
        var home = data.settlement(EAST.site());
        h.assertTrue(home.owner().equals(NEW_OWNER.founder())
                && data.governors.office(home).citizen().equals(NEW_OWNER.citizen())
                && data.civilianHome(NEW_OWNER.citizen()) == home, "transfer fixture lost office");
        for (var actor : new Office[]{EAST, NEW_OWNER}) {
            h.assertTrue(actor.report(level).isEmpty() && !actor.link(level, A, false)
                    && !actor.link(level, A, true), "former link visible or editable");
        }
        h.assertTrue(data.governors.office(data.settlement(WEST.site())) == null
                && WEST.report(level).isEmpty() && !WEST.link(level, B, false), "lost office retained authority");
    }

    static void run(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable server only");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        var phase = System.getProperty("afterfall.waterCheck");
        if ("observeWrite".equals(phase)) {
            establish(h, data, EAST, A, 375);
            establish(h, data, WEST, B, 625);
            data = changedOwner(h, data);
            expect(h, WEST, 625, B);
            data.residentKilled(WEST.citizen(), level.getGameTime());
            held(h, data);
            conserved(h);
            LogUtils.getLogger().info("AF_GOV PASS observeWrite founderMismatch=held lostOffice=denied unaffected=625");
        } else {
            h.assertTrue("observeRead".equals(phase), "phase");
            var remote = new ChunkPos(A);
            var chunks = level.getChunkSource();
            h.assertTrue(chunks.getChunkNow(remote.x, remote.z) == null, "expected detached location");
            held(h, data);
            h.assertTrue(chunks.getChunkNow(remote.x, remote.z) == null
                    && !level.getForcedChunks().contains(remote.toLong()), "authority check woke location");
            level.getChunkAt(A);
            level.getChunkAt(B);
            held(h, data);
            appoint(h, data, SUCCESSOR);
            expect(h, SUCCESSOR, 625, B);
            h.assertTrue(!SUCCESSOR.link(level, A, true), "unrelated home took held link");
            h.assertTrue(data.found(new UUID(4, 3), SettlementRoster.Owner.PLAYER, WEST.founder(),
                    3080, 8, Optional.empty()), "second founder home");
            h.assertTrue(SUCCESSOR.report(level).isEmpty() && !SUCCESSOR.link(level, B, false),
                    "retained office ignored ambiguous founder");
            conserved(h);
            LogUtils.getLogger().info("AF_GOV PASS observeRead detached=held successor=625 ambiguous=denied stored=1000");
        }
        h.succeed();
    }
}
