package dev.afterfall;

import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Saved;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The Nether case of GuardWitnessCheck, which never got past its setup there. The barrel comes back from before a collection, and
 * the guard with those rounds ticks in the Nether. The depot must hand out nothing. <b>By reading, the present code fails this.</b>
 * It records an open gap, proposes no recovery and must not be made to pass by a guess.
 *
 * <p>The Nether has real terrain, which other threads create, while a GameTest server does not wait between its ticks. So the
 * chunks are loaded before any guard exists, and {@link GuardReloadPace} holds the server to 20 ticks a second. Every fault of the
 * setup says which condition was missing. Made-up gun: a bow that always holds 5 of 30 rounds. Nobody shoots.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardNetherCheck {
    private static final TicketType<BlockPos> TICKET =
            TicketType.create("afterfall_guard_nether", Comparator.comparingLong((BlockPos pos) -> pos.asLong()));
    private static final int STOCK = 64, WANTED = 25;
    /** As in GuardHold. */
    private static final int REACH = 32;
    /** Ticks for the chunks, for the guards, in which nothing may be handed out, and after a withdrawal. */
    private static final int LOADING = 4800, SETTLING = 400, BLOCKED = 120, LATER = 5;
    private static final BlockPos AWAY = new BlockPos(8, 100, 8);

    private enum Stage { LOADING, SETTLING, ASKING, HANDED, DONE }

    static {
        GuardWeapon.KNOWN.add(new GuardWeapon() {
            @Override public Optional<Gun> gun(Responder guard) {
                return guard.getMainHandItem().is(Items.BOW) ? Optional.of(new Gun("test:flint", 5, 30)) : Optional.empty();
            }
            @Override public String ammo(ItemStack stack) { return stack.is(Items.FLINT) ? "test:flint" : ""; }
            @Override public void reload(Responder guard) {}
        });
    }

    private final GameTestHelper helper;
    private final ServerLevel level, nether;
    private final BlockPos depot;
    private final long started = System.nanoTime();
    private BarrelBlockEntity barrel;
    /** The guard with the 25 rounds, in the Nether. */
    private Responder witness;
    private Responder drawer;
    private GuardGoal goal;
    private Stage stage = Stage.LOADING;
    private int waited, age;

    private GuardNetherCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
        require(level.getServer() instanceof GameTestServer, "isolated test only");
        nether = level.getServer().getLevel(Level.NETHER);
        require(nether != null, "no Nether");
        depot = helper.absolutePos(new BlockPos(7, 1, 7));
        // The depot also waits for its surroundings, which a GameTest does not load by itself.
        level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        // A forced chunk and not only a ticket. Without one and without a player the Nether stops ticking its entities.
        nether.setChunkForced(AWAY.getX() >> 4, AWAY.getZ() >> 4, true);
    }

    @GameTest(template = "dispatch", timeoutTicks = 6000)
    @PrefixGameTestTemplate(false)
    public static void aWitnessTickingInTheNetherIsNotForgotten(GameTestHelper helper) {
        helper.onEachTick(new GuardNetherCheck(helper)::tick);
    }

    private void enter(Stage next) {
        System.out.println("AF5 nether " + stage + " ended after " + waited + " ticks, " + millis() + " ms in total");
        stage = next;
        waited = 0;
    }

    private void tick() {
        if (stage == Stage.DONE) return;
        waited++;
        switch (stage) {
            case LOADING -> {
                boolean here = missing() == 0, there = nether.isPositionEntityTicking(AWAY) && nether.areEntitiesLoaded(ChunkPos.asLong(AWAY));
                require(here && there || waited < LOADING, "chunks did not load");
                if (!here || !there) return;
                prepare();
                enter(Stage.SETTLING);
            }
            case SETTLING -> {
                require(stock() == STOCK && carried(drawer) == 0, "something moved before the guard asked");
                // GuardHold also blocks for a moment while something is still loading. That has to be over.
                boolean ready = missing() == 0 && present() && witness.tickCount >= LATER && drawer.tickCount >= LATER && !waiting();
                require(ready || waited < SETTLING, "the guards did not settle");
                if (!ready) return;
                age = witness.tickCount;
                enter(Stage.ASKING);
            }
            case ASKING -> {
                watched();
                goal.duty().tick(goal, level.getGameTime());
                if (stock() != STOCK || carried(drawer) != 0) {
                    require(stock() == STOCK - WANTED && carried(drawer) == WANTED, "not one plain withdrawal");
                    enter(Stage.HANDED);
                } else if (waited >= BLOCKED) {
                    // No withdrawal is only worth something if the guard has really tried.
                    require(goal.duty().saved().request() != null, "the guard never tried");
                    finish(true);
                }
            }
            case HANDED -> {
                watched();
                if (waited >= LATER) finish(false);
            }
            case DONE -> { }
        }
    }

    /** As in GuardWitnessCheck: the guard is saved after its collection, the barrel before it. */
    private void prepare() {
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.ALPHA5_LOGISTICS))
            setting.set(true);
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.BELL);
        helper.setBlock(new BlockPos(7, 1, 7), Blocks.BARREL);
        barrel = (BarrelBlockEntity) level.getBlockEntity(depot);
        barrel.setItem(0, new ItemStack(Items.FLINT, STOCK));
        // Otherwise the older save would have no record at all, and loading it would keep the newer one.
        GuardGoal.write(barrel, GuardGoal.ledger(barrel));

        var original = guard(new BlockPos(2, 1, 2));
        var first = GuardGoal.assign(original, barrel);
        var olderBarrel = barrel.saveWithFullMetadata(level.registryAccess()).copy();
        var request = UUID.randomUUID();
        require(first.reserve(request, null) == Answer.READY && first.collect(request, null) == Answer.READY
                && stock() == STOCK - WANTED && carried(original) == WANTED, "nothing collected");
        first.save(new Saved(null, request, false));
        var newerGuard = original.saveWithoutId(new CompoundTag()).copy();
        original.discard();
        barrel.loadWithComponents(olderBarrel, level.registryAccess());
        require(stock() == STOCK && GuardGoal.ledger(barrel).save().isEmpty(), "the barrel is not from before the collection");

        drawer = guard(new BlockPos(6, 1, 7));
        goal = GuardGoal.assign(drawer, barrel);

        witness = Responder.Role.SOLDIER.type.get().create(nether);
        witness.load(newerGuard);
        still(witness);
        witness.moveTo(AWAY.getBottomCenter());
        require(nether.addFreshEntity(witness), "no witness");
        // The evidence is there for anybody who looks: this very depot, and a receipt it does not know.
        var tag = witness.getPersistentData().getCompound(GuardGoal.GUARD);
        require(carried(witness) == WANTED && tag.getLong("depot") == depot.asLong() && tag.hasUUID("last")
                && tag.getUUID("last").equals(request) && GuardGoal.ledger(barrel).receipt(witness.getUUID()) == null,
                "the witness lost its rounds or its receipt");
    }

    /** In every tick that counts, the witness is in the Nether with its rounds and ticks. */
    private void watched() {
        require(present() && witness.tickCount > age && carried(witness) == WANTED, "the witness did not tick in the Nether");
        age = witness.tickCount;
    }

    private void finish(boolean kept) {
        boolean blocked = GuardGoal.ledger(barrel).save().stream().anyMatch(entry -> entry.until() == Long.MAX_VALUE);
        var state = "handed=" + carried(drawer) + " barrel=" + stock() + " witness=" + carried(witness)
                + " held=" + goal.duty().saved().held() + " blocked=" + blocked;
        System.out.println("AF5 nether NETHER " + state);
        stage = Stage.DONE;
        witness.discard();
        drawer.discard();
        level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        nether.setChunkForced(AWAY.getX() >> 4, AWAY.getZ() >> 4, false);
        helper.assertTrue(kept, "the depot handed out doubled rounds: NETHER " + state);
        helper.assertTrue(blocked || goal.duty().saved().held(), "nothing handed out, but for no reason: NETHER " + state);
        helper.succeed();
    }

    private Responder guard(BlockPos pos) {
        var guard = Responder.Role.SOLDIER.type.get().create(level);
        still(guard);
        guard.station(helper.absolutePos(new BlockPos(4, 1, 4)));
        guard.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        guard.moveTo(helper.absolutePos(pos).getBottomCenter());
        require(level.addFreshEntity(guard), "no guard");
        return guard;
    }

    /** Stays where it is put, also inside a wall of the Nether. */
    private static void still(Responder guard) {
        guard.setNoAi(true);
        guard.setNoGravity(true);
        guard.setInvulnerable(true);
    }

    /** Chunks around the depot whose entities are not loaded, as GuardHold counts them. */
    private int missing() {
        int count = 0;
        for (int x = depot.getX() - REACH >> 4; x <= depot.getX() + REACH >> 4; x++)
            for (int z = depot.getZ() - REACH >> 4; z <= depot.getZ() + REACH >> 4; z++)
                if (!level.areEntitiesLoaded(ChunkPos.asLong(x, z))) count++;
        return count;
    }

    private boolean waiting() {
        return GuardGoal.ledger(barrel).save().stream()
                .anyMatch(entry -> entry.until() != Long.MAX_VALUE && entry.until() > level.getGameTime());
    }

    private boolean present() { return nether.getEntity(witness.getUUID()) == witness; }

    private int stock() { return barrel.countItem(Items.FLINT); }

    private static int carried(Responder guard) {
        return guard.getOffhandItem().is(Items.FLINT) ? guard.getOffhandItem().getCount() : 0;
    }

    private long millis() { return (System.nanoTime() - started) / 1_000_000; }

    /** For the fixture. Its messages must never look like the gap itself. */
    private void require(boolean ok, String reason) {
        if (ok) return;
        var text = "fault of this test, NETHER " + stage + " after " + waited + " ticks, " + millis() + " ms: " + reason;
        if (depot != null) text += ", depot chunks missing " + missing() + ", Nether chunk full "
                + nether.hasChunk(AWAY.getX() >> 4, AWAY.getZ() >> 4) + " entities " + nether.areEntitiesLoaded(ChunkPos.asLong(AWAY))
                + " ticking " + nether.isPositionEntityTicking(AWAY);
        if (witness != null) text += ", witness present " + present() + " age " + witness.tickCount + " removed "
                + witness.getRemovalReason() + " rounds " + carried(witness);
        if (drawer != null) text += ", drawer age " + drawer.tickCount + " removed " + drawer.getRemovalReason() + " rounds "
                + carried(drawer) + ", barrel " + stock() + ", short block " + waiting();
        helper.fail(text);
    }
}
