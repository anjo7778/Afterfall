package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.BellDuty.Answer;
import dev.afterfall.BellDuty.Duty;
import dev.afterfall.BellDuty.Grant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * BellDuty with a made-up authority and an ordinary villager as the resident. Every unclear case has to mean no, a revoked grant has to
 * count at once, and after a real chunk unload only the new object can be on duty. No gun, no barrel, no guard and no Phase 4 code.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class BellDutyCheck {
    private static final TicketType<ChunkPos> TICKET = TicketType.create("afterfall_bell_duty", Comparator.comparingLong(ChunkPos::toLong));
    /** Far from the spawn point, so that nothing else keeps it loaded. */
    private static final ChunkPos CHUNK = new ChunkPos(410, 410);
    private static final BlockPos BELL = CHUNK.getBlockAt(5, -60, 5), HOME = CHUNK.getBlockAt(7, -60, 7);
    private static final int PATIENCE = 600;

    private enum Stage { LOADING, KEPT, KEPT_BACK, REVOKED, REVOKED_BACK }

    /** Stands in for the settlement code. */
    private static final class MadeUp implements BellDuty.Authority {
        final Map<UUID, Grant> grants = new HashMap<>();
        /** Instead of the grants, for a broken authority. */
        Supplier<Optional<Grant>> broken;
        int calls;

        @Override public Optional<Grant> current(ServerLevel level, UUID resident) {
            calls++;
            return broken != null ? broken.get() : Optional.ofNullable(grants.get(resident));
        }
    }

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final MadeUp founder = new MadeUp();
    private final UUID player = UUID.randomUUID();
    private Stage stage = Stage.LOADING;
    private int waited, cases;
    private Villager resident;
    private UUID id;
    private Duty duty;

    private BellDutyCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
    }

    @GameTest(template = "empty", timeoutTicks = 3000)
    @PrefixGameTestTemplate(false)
    public static void onlyALiveGrantPutsAResidentOnDuty(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        // Runs alone, so it stays on.
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        var check = new BellDutyCheck(helper);
        check.hold(true);
        helper.onEachTick(check::tick);
    }

    private void hold(boolean on) {
        if (on) level.getChunkSource().addRegionTicket(TICKET, CHUNK, 2, CHUNK);
        else level.getChunkSource().removeRegionTicket(TICKET, CHUNK, 2, CHUNK);
    }

    private void tick() {
        helper.assertTrue(++waited < PATIENCE, "stuck while " + stage + ", chunk "
                + level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) + ", resident " + (resident == null ? null : resident.getRemovalReason()));
        switch (stage) {
            case LOADING -> {
                if (!level.areEntitiesLoaded(CHUNK.toLong()) || !level.isPositionEntityTicking(BELL)) return;
                level.setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
                resident = villager();
                id = resident.getUUID();
                answers();
                enter(Stage.KEPT);
            }
            case KEPT -> {
                if (!unloaded()) return;
                enter(Stage.KEPT_BACK);
            }
            case KEPT_BACK -> {
                if (!back()) return;
                // The grant was never touched. The old stay is over all the same, and a new one may begin.
                expect(Answer.NOT_HERE, BellDuty.check(duty), "the old object after the return");
                duty = begin("after the return");
                expect(Answer.ON_DUTY, BellDuty.check(duty), "the new object");
                enter(Stage.REVOKED);
            }
            case REVOKED -> {
                if (!unloaded()) return;
                // Nobody is there to be told.
                founder.grants.remove(id);
                enter(Stage.REVOKED_BACK);
            }
            case REVOKED_BACK -> {
                if (!back()) return;
                expect(Answer.NOT_GRANTED, BellDuty.look(resident).answer(), "revoked while unloaded");
                helper.assertTrue(BellDuty.begin(resident).isEmpty(), "on duty although revoked while unloaded");
                expect(Answer.NOT_HERE, BellDuty.check(duty), "the old object, revoked");
                LogUtils.getLogger().info("AF5 bell duty PASS cases={} unloads=2", cases);
                resident.discard();
                hold(false);
                helper.succeed();
            }
        }
    }

    private void enter(Stage next) {
        // Both ways: gone for an unload, there again for a return.
        if (next == Stage.KEPT || next == Stage.REVOKED) hold(false);
        else {
            hold(true);
            level.getChunk(CHUNK.x, CHUNK.z);
        }
        stage = next;
        waited = 0;
    }

    /** All within one tick, so whatever differs in the resident was changed by a question. */
    private void answers() {
        var before = saved();
        expect(Answer.NOT_CONNECTED, BellDuty.look(resident).answer(), "without an authority");
        helper.assertTrue(BellDuty.begin(resident).isEmpty(), "on duty without an authority");
        BellDuty.connect(founder);
        try {
            BellDuty.connect(new MadeUp());
            throw new AssertionError();
        } catch (IllegalStateException expected) {
            cases++;
        } catch (AssertionError none) {
            helper.fail("two authorities");
        }
        expect(Answer.NOT_GRANTED, BellDuty.look(resident).answer(), "without a grant");

        var grant = grant(UUID.randomUUID(), player, id);
        founder.grants.put(id, grant);
        duty = begin("with a grant");
        expect(Answer.ON_DUTY, BellDuty.check(duty), "with a grant");

        founder.broken = () -> { throw new IllegalStateException("made-up failure"); };
        expect(Answer.UNREADABLE, BellDuty.check(duty), "the authority fails");
        founder.broken = () -> null;
        expect(Answer.UNREADABLE, BellDuty.check(duty), "no answer at all");
        founder.broken = () -> Optional.of(grant(grant.id(), player, UUID.randomUUID()));
        expect(Answer.UNREADABLE, BellDuty.check(duty), "a grant for somebody else");
        founder.broken = () -> Optional.of(grant(grant.id(), null, id));
        expect(Answer.UNREADABLE, BellDuty.check(duty), "a grant without a founder");
        founder.broken = null;
        expect(Answer.ON_DUTY, BellDuty.check(duty), "the authority works again");

        founder.grants.put(id, new Grant(grant.id(), player, id, Level.NETHER, BELL));
        expect(Answer.NO_BELL, BellDuty.check(duty), "a bell in another dimension");
        founder.grants.put(id, new Grant(grant.id(), player, id, Level.OVERWORLD, HOME));
        expect(Answer.NO_BELL, BellDuty.check(duty), "no bell at that place");
        var unloaded = BELL.offset(4000, 0, 0);
        founder.grants.put(id, new Grant(grant.id(), player, id, Level.OVERWORLD, unloaded));
        expect(Answer.NO_BELL, BellDuty.check(duty), "a bell far away");
        helper.assertTrue(level.getChunkSource().getChunkNow(unloaded.getX() >> 4, unloaded.getZ() >> 4) == null, "a question loaded a chunk");

        founder.grants.put(id, grant(grant.id(), UUID.randomUUID(), id));
        expect(Answer.CHANGED, BellDuty.check(duty), "another founder");
        founder.grants.remove(id);
        expect(Answer.NOT_GRANTED, BellDuty.check(duty), "revoked");
        helper.assertTrue(BellDuty.begin(resident).isEmpty(), "on duty although revoked");
        founder.grants.put(id, grant(UUID.randomUUID(), player, id));
        expect(Answer.CHANGED, BellDuty.check(duty), "revoked and granted anew");
        duty = begin("granted anew");
        expect(Answer.ON_DUTY, BellDuty.check(duty), "granted anew");

        AfterfallConfig.ALPHA5_LOGISTICS.set(false);
        var off = BellDuty.check(duty);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        expect(Answer.SWITCHED_OFF, off, "the setting off");
        helper.assertTrue(saved().equals(before), "asking changed the resident");

        // Another resident, who can be changed and killed.
        var other = villager();
        expect(Answer.NOT_GRANTED, BellDuty.look(other).answer(), "a neighbor of the guard");
        founder.grants.put(other.getUUID(), grant(UUID.randomUUID(), player, other.getUUID()));
        var second = BellDuty.begin(other).orElse(null);
        helper.assertTrue(second != null, "the second resident is refused");
        other.setBaby(true);
        expect(Answer.NOT_HERE, BellDuty.check(second), "a child");
        other.setBaby(false);
        other.setNoAi(true);
        expect(Answer.NOT_HERE, BellDuty.check(second), "without AI");
        other.setNoAi(false);
        expect(Answer.ON_DUTY, BellDuty.check(second), "as before");
        other.discard();
        expect(Answer.NOT_HERE, BellDuty.check(second), "gone");
        expect(Answer.ON_DUTY, BellDuty.check(duty), "the first one is not affected");
    }

    private Duty begin(String when) {
        var begun = BellDuty.begin(resident);
        helper.assertTrue(begun.isPresent(), "refused " + when + ", " + BellDuty.look(resident).answer());
        return begun.orElseThrow();
    }

    private void expect(Answer wanted, Answer got, String when) {
        helper.assertTrue(got == wanted, when + ": expected " + wanted + " but got " + got);
        cases++;
    }

    /** Asking must work without the resident, without the authority and without bringing the chunk back. */
    private boolean unloaded() {
        if (level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) != null
                || resident.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK) return false;
        int calls = founder.calls;
        expect(Answer.NOT_HERE, BellDuty.check(duty), "unloaded");
        helper.assertTrue(founder.calls == calls && level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) == null, "asked for an unloaded resident");
        return true;
    }

    private boolean back() {
        if (!(level.getEntity(id) instanceof Villager found)) return false;
        helper.assertTrue(found != resident, "the same object");
        resident = found;
        return true;
    }

    private Villager villager() {
        var made = EntityType.VILLAGER.create(level);
        made.moveTo(HOME.getBottomCenter());
        helper.assertTrue(level.addFreshEntity(made), "no resident");
        return made;
    }

    private CompoundTag saved() {
        return resident.saveWithoutId(new CompoundTag());
    }

    private static Grant grant(UUID grant, UUID founder, UUID resident) {
        return new Grant(grant, founder, resident, Level.OVERWORLD, BELL);
    }
}
