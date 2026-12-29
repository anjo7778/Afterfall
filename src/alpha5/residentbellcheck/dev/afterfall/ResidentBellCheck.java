package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.BellDuty.Answer;
import dev.afterfall.ResidentBellDuty.Stay;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * ResidentBellDuty against Phase 4's real record. The GameTest here only shows that nobody is on duty without a grant. A grant can only
 * come from Phase 4's own steps, so its fixture calls {@code live} after granting, and {@code revoked} after revoking.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ResidentBellCheck {
    /** Ends the check if it does not hold. */
    private interface Check {
        void that(boolean holds, String otherwise);
    }

    /** What live has seen in Phase 4's fixture. After the revocation there is no grant left to look the founder up from. */
    private record Seen(Stay stay, ServerPlayer founder, int tick) {}

    private static boolean connected;
    private static Seen seen;

    private ResidentBellCheck() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void nobodyIsOnBellDutyWithoutAGrant(GameTestHelper helper) {
        isolated(helper);
        with(() -> {
            nobody(helper, Responder.Role.POLICE.type.get());
            nobody(helper, Responder.Role.SOLDIER.type.get());
            nobody(helper, Responder.Role.MEDIC.type.get());
            nobody(helper, EntityType.VILLAGER);
        });
        LogUtils.getLogger().info("AF5 resident bell none PASS residents=4");
        helper.succeed();
    }

    private static void nobody(GameTestHelper helper, EntityType<? extends Mob> type) {
        var mob = helper.spawn(type, 1, 1, 1);
        expect(helper::assertTrue, Answer.NOT_GRANTED, BellDuty.look(mob).answer(), type + " without a grant");
        mob.discard();
    }

    /** For a GameTest with a real grant. The resident is loaded and near its bell. Keep the result for {@code revoked}. */
    static Stay live(GameTestHelper helper, Responder resident) {
        isolated(helper);
        return granted(helper::assertTrue, helper.getLevel(), resident);
    }

    /** Right after Phase 4's own revocation, with the resident still loaded. */
    static void revoked(GameTestHelper helper, Stay stay) {
        isolated(helper);
        ended(helper::assertTrue, stay);
    }

    /** The same in Phase 4's own single-player fixture, on its server thread, with the founder in the world. */
    static Stay live(ServerLevel level, Responder resident) {
        fixture(level);
        seen = null;
        var stay = granted(ResidentBellCheck::require, level, resident);
        var founder = level.getServer().getPlayerList().getPlayer(stay.grant().founder());
        founder(level, founder);
        seen = new Seen(stay, founder, level.getServer().getTickCount());
        return stay;
    }

    /** In the same tick as {@code live}, so that nothing but Phase 4's revocation lies between the yes and the no. */
    static void revoked(ServerLevel level, Stay stay) {
        fixture(level);
        var before = seen;
        seen = null;
        require(before != null && before.stay == stay, "revoked without its own live");
        require(level.getServer().getTickCount() == before.tick, "revoked in a later tick than live");
        require(level.getServer().getPlayerList().getPlayer(before.founder.getUUID()) == before.founder, "the founder is another object");
        founder(level, before.founder);
        var resident = stay.duty().resident();
        require(resident.isAlive() && level.getEntity(resident.getUUID()) == resident, "the resident is no longer the loaded one");
        ended(ResidentBellCheck::require, stay);
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
    }

    private static void fixture(ServerLevel level) {
        require("true".equals(System.getenv("A4_BD2")) && "github-hosted".equals(System.getenv("AF_FOUNDER_RUNNER")),
                "only in Phase 4's hosted fixture");
        var server = level.getServer();
        require(server.isSameThread(), "not on the server thread");
        require(server.isSingleplayer() && !server.isDedicatedServer() && !server.isPublished() && server.getPlayerCount() == 1,
                "not a private single-player world");
        require(level == server.overworld() && level.dimension() == Level.OVERWORLD, "not in the overworld");
    }

    private static void founder(ServerLevel level, ServerPlayer founder) {
        require(founder != null && !founder.hasDisconnected(), "the founder is not connected");
        require(level.getServer().isSingleplayerOwner(founder.getGameProfile()), "the founder is not the player of this world");
        require(founder.serverLevel() == level && founder.isAlive() && founder.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && founder.mayBuild(), "the founder is not alive in Survival with building allowed");
    }

    private static Stay granted(Check check, ServerLevel level, Responder resident) {
        var result = new Stay[1];
        with(() -> {
            check.that(resident.level() == level, "the resident is in another level");
            var before = resident.saveWithoutId(new CompoundTag());
            var target = resident.getTarget();
            var stay = ResidentBellDuty.begin(resident).orElse(null);
            check.that(stay != null, "refused with a grant: " + BellDuty.look(resident).answer());
            expect(check, Answer.ON_DUTY, ResidentBellDuty.check(stay), "with a grant");

            var real = stay.grant();
            var used = stay.duty().grant();
            check.that(real.equals(ResidentGuardDuty.liveBell(level, resident.getUUID()).orElse(null))
                    && used.id().equals(real.id()) && used.founder().equals(real.founder()) && used.resident().equals(resident.getUUID())
                    && used.bell().equals(real.bell().pos()), "not Phase 4's grant: " + used + " for " + real);

            // The record itself stays as it is. Only the remembered copy differs.
            var otherBell = new ResidentGuardDuty.Bell(real.bell().pos(), UUID.randomUUID());
            changed(check, stay, new ResidentGuardDuty.Grant(real.id(), real.home(), real.founder(), real.member(), real.role(), otherBell),
                    "another bell at the same place");
            changed(check, stay, new ResidentGuardDuty.Grant(real.id(), UUID.randomUUID(), real.founder(), real.member(), real.role(),
                    real.bell()), "another home");
            var otherMember = new ResidentGuardDuty.Grant(real.id(), real.home(), real.founder(), UUID.randomUUID(), real.role(), real.bell());
            refused(check, resident, otherMember, "a grant for somebody else");
            var otherRole = real.role() == SettlementRoster.Role.POLICE ? SettlementRoster.Role.MILITARY : SettlementRoster.Role.POLICE;
            refused(check, resident, new ResidentGuardDuty.Grant(real.id(), real.home(), real.founder(), real.member(), otherRole,
                    real.bell()), "a grant for another role");

            check.that(resident.saveWithoutId(new CompoundTag()).equals(before) && resident.getTarget() == target,
                    "asking changed the resident");
            result[0] = stay;
        });
        LogUtils.getLogger().info("AF5 resident bell live PASS role={}", resident.role);
        return result[0];
    }

    private static void ended(Check check, Stay stay) {
        with(() -> {
            expect(check, Answer.NOT_GRANTED, ResidentBellDuty.check(stay), "revoked");
            check.that(ResidentBellDuty.begin((Responder) stay.duty().resident()).isEmpty(), "on duty although revoked");
        });
        LogUtils.getLogger().info("AF5 resident bell revoked PASS");
    }

    /** Within one tick, and with the setting as before afterwards, because other tests run next to this one. */
    private static void with(Runnable questions) {
        if (!connected) ResidentBellDuty.connect();
        connected = true;
        boolean before = AfterfallConfig.ALPHA5_LOGISTICS.get();
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        try {
            questions.run();
        } finally {
            AfterfallConfig.ALPHA5_LOGISTICS.set(before);
        }
    }

    private static void changed(Check check, Stay stay, ResidentGuardDuty.Grant remembered, String when) {
        expect(check, Answer.CHANGED, ResidentBellDuty.check(new Stay(stay.duty(), remembered)), when);
    }

    private static void refused(Check check, Responder resident, ResidentGuardDuty.Grant grant, String what) {
        boolean refused = false;
        try {
            ResidentBellDuty.accept(resident, grant);
        } catch (IllegalStateException expected) {
            refused = true;
        }
        check.that(refused, "accepted " + what);
    }

    private static void expect(Check check, Answer wanted, Answer got, String when) {
        check.that(got == wanted, when + ": expected " + wanted + " but got " + got);
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) throw new IllegalStateException("AF5 resident bell: " + otherwise);
    }
}
