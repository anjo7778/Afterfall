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
 * A barrel comes back from before a collection, so it holds rounds that a guard already has. {@link GuardHold} notices that by
 * the guard's receipt, so that guard is the only witness. Here the witness is somewhere else, forgotten or not there at all.
 *
 * <p>All four tests demand the same: such a depot hands out nothing. <b>By reading, only the first can pass with the present
 * code.</b> The others record an open gap. They propose no recovery and must not be made to pass by a guess.
 *
 * <p>Real save data, no stopped process. Made-up gun: a bow that always holds 5 of 30 rounds, so a guard wants 25. The guards
 * have no AI. The drawing guard stands at the barrel, and its ordinary {@link GuardDuty} is asked once a tick. Nobody shoots.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class GuardWitnessCheck {
    private static final TicketType<BlockPos> TICKET =
            TicketType.create("afterfall_guard_witness", Comparator.comparingLong((BlockPos pos) -> pos.asLong()));
    private static final int STOCK = 64, WANTED = 25;
    /** As in GuardHold. */
    private static final int REACH = 32;
    /** Ticks for loading, ticks in which nothing may be handed out, ticks after a withdrawal. */
    private static final int PATIENCE = 600, BLOCKED = 120, LATER = 5;

    private enum Where {
        /** Out of reach, but loaded and ticking in the same world. */
        FAR,
        /** Loaded and ticking in the Nether. */
        NETHER,
        /** In a chunk that is not loaded, or gone for good. The depot cannot tell which. */
        UNLOADED,
        /** Next to the depot with its rounds, but assigned to another barrel since. That replaces its last receipt. */
        REASSIGNED
    }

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
    private final ServerLevel level;
    private final Where where;
    private final BlockPos depot;
    private final BarrelBlockEntity barrel;
    /** The guard with the 25 rounds. Not in the world for UNLOADED. */
    private final Responder witness;
    private final Responder drawer;
    private final GuardGoal goal;
    private int waited, asked, drawn = -1;

    private GuardWitnessCheck(GameTestHelper helper, Where where) {
        this.helper = helper;
        this.where = where;
        level = helper.getLevel();
        require(level.getServer() instanceof GameTestServer, "isolated test only");
        for (var setting : List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.ALPHA5_LOGISTICS))
            setting.set(true);
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
        helper.setBlock(new BlockPos(4, 1, 4), Blocks.BELL);
        depot = helper.absolutePos(new BlockPos(7, 1, 7));
        // The depot also waits for its surroundings, which a GameTest does not load by itself.
        level.getChunkSource().addRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        barrel = barrel(new BlockPos(7, 1, 7));
        barrel.setItem(0, new ItemStack(Items.FLINT, STOCK));
        // Otherwise the older save would have no record at all, and loading it would keep the newer one.
        GuardGoal.write(barrel, GuardGoal.ledger(barrel));

        var original = guard();
        original.moveTo(helper.absolutePos(new BlockPos(2, 1, 2)).getBottomCenter());
        require(level.addFreshEntity(original), "no guard");
        var first = GuardGoal.assign(original, barrel);
        var olderBarrel = barrel.saveWithFullMetadata(level.registryAccess()).copy();
        var request = UUID.randomUUID();
        require(first.reserve(request, null) == Answer.READY && first.collect(request, null) == Answer.READY
                && stock() == STOCK - WANTED && carried(original) == WANTED, "nothing collected");
        first.save(new Saved(null, request, false));
        if (where == Where.REASSIGNED) GuardGoal.assign(original, barrel(new BlockPos(1, 1, 7)));
        var newerGuard = original.saveWithoutId(new CompoundTag()).copy();
        original.discard();

        // From here on as after a crash: the guard was saved after its collection, the barrel before it.
        barrel.loadWithComponents(olderBarrel, level.registryAccess());
        require(stock() == STOCK && GuardGoal.ledger(barrel).save().isEmpty(), "the barrel is not from before the collection");
        drawer = guard();
        drawer.moveTo(helper.absolutePos(new BlockPos(6, 1, 7)).getBottomCenter());
        require(level.addFreshEntity(drawer), "no second guard");
        goal = GuardGoal.assign(drawer, barrel);

        var world = where == Where.NETHER ? level.getServer().getLevel(Level.NETHER) : level;
        require(world != null, "no Nether");
        witness = restore(world, newerGuard);
        require(carried(witness) == WANTED && witness.getUUID().equals(original.getUUID()), "the witness lost its rounds");
        switch (where) {
            case FAR -> {
                witness.moveTo(depot.offset(100, 20, 0).getBottomCenter());
                level.getChunkSource().addRegionTicket(TICKET, witness.chunkPosition(), 2, witness.blockPosition());
                require(level.addFreshEntity(witness), "no witness");
            }
            case NETHER -> {
                witness.moveTo(8.5, 100, 8.5);
                // Without a player or a forced chunk the Nether soon stops ticking its entities.
                world.setChunkForced(0, 0, true);
                require(world.addFreshEntity(witness), "no witness");
            }
            case REASSIGNED -> require(level.addFreshEntity(witness), "no witness");
            case UNLOADED -> { }
        }
    }

    /** The control: a witness that ticks reports its own receipt, however far away it is. */
    @GameTest(template = "dispatch", timeoutTicks = 1000)
    @PrefixGameTestTemplate(false)
    public static void aWitnessFarAwayStillBlocksItsDepot(GameTestHelper helper) {
        start(helper, Where.FAR);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1000)
    @PrefixGameTestTemplate(false)
    public static void aWitnessInTheNetherIsNotForgotten(GameTestHelper helper) {
        start(helper, Where.NETHER);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1000)
    @PrefixGameTestTemplate(false)
    public static void aMovedOrMissingWitnessIsNotForgotten(GameTestHelper helper) {
        start(helper, Where.UNLOADED);
    }

    @GameTest(template = "dispatch", timeoutTicks = 1000)
    @PrefixGameTestTemplate(false)
    public static void aReassignedWitnessIsNotForgotten(GameTestHelper helper) {
        start(helper, Where.REASSIGNED);
    }

    private static void start(GameTestHelper helper, Where where) {
        helper.onEachTick(new GuardWitnessCheck(helper, where)::tick);
    }

    private void tick() {
        waited++;
        if (drawn >= 0) {
            if (waited >= drawn + LATER) finish(false);
            return;
        }
        if (asked == 0 && !ready()) {
            require(waited < PATIENCE, "the surroundings or the witness did not load");
            require(stock() == STOCK && carried(drawer) == 0, "something moved before the guard asked");
            return;
        }
        asked++;
        goal.duty().tick(goal, level.getGameTime());
        if (stock() != STOCK || carried(drawer) != 0) {
            require(stock() == STOCK - WANTED && carried(drawer) == WANTED, "not one plain withdrawal");
            drawn = waited;
            // Too late, but it shows that the witness only had to be seen.
            if (where == Where.UNLOADED) require(level.addFreshEntity(witness), "the witness did not return");
            return;
        }
        if (asked < BLOCKED) return;
        // No withdrawal is only worth something if the guard has really tried and the depot has a reason.
        require(goal.duty().saved().request() != null, "the guard never tried");
        finish(true);
    }

    /** Surroundings loaded, GuardHold's short block for that is over, and a witness in the world has been ticking. */
    private boolean ready() {
        for (int x = depot.getX() - REACH >> 4; x <= depot.getX() + REACH >> 4; x++)
            for (int z = depot.getZ() - REACH >> 4; z <= depot.getZ() + REACH >> 4; z++)
                if (!level.areEntitiesLoaded(ChunkPos.asLong(x, z))) return false;
        if (drawer.tickCount < LATER) return false;
        if (where != Where.UNLOADED && witness.tickCount < LATER) return false;
        return GuardGoal.ledger(barrel).save().stream()
                .noneMatch(entry -> entry.until() != Long.MAX_VALUE && entry.until() > level.getGameTime());
    }

    private void finish(boolean kept) {
        boolean blocked = GuardGoal.ledger(barrel).save().stream().anyMatch(entry -> entry.until() == Long.MAX_VALUE);
        var state = where + " handed=" + carried(drawer) + " barrel=" + stock() + " witness=" + carried(witness)
                + " held=" + goal.duty().saved().held() + " blocked=" + blocked;
        System.out.println("AF5 witness " + state);
        witness.discard();
        drawer.discard();
        level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(depot), 4, depot);
        if (where == Where.FAR) level.getChunkSource().removeRegionTicket(TICKET, witness.chunkPosition(), 2, witness.blockPosition());
        if (where == Where.NETHER) level.getServer().getLevel(Level.NETHER).setChunkForced(0, 0, false);
        helper.assertTrue(kept, "the depot handed out doubled rounds: " + state);
        helper.assertTrue(blocked || goal.duty().saved().held(), "nothing handed out, but for no reason: " + state);
        helper.succeed();
    }

    private BarrelBlockEntity barrel(BlockPos pos) {
        helper.setBlock(pos, Blocks.BARREL);
        return (BarrelBlockEntity) level.getBlockEntity(helper.absolutePos(pos));
    }

    private Responder guard() {
        var guard = still(Responder.Role.SOLDIER.type.get().create(level));
        guard.station(helper.absolutePos(new BlockPos(4, 1, 4)));
        guard.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        return guard;
    }

    private static Responder restore(ServerLevel world, CompoundTag data) {
        var guard = Responder.Role.SOLDIER.type.get().create(world);
        guard.load(data);
        return still(guard);
    }

    /** Stays where it is put, also inside a wall of the Nether. */
    private static Responder still(Responder guard) {
        guard.setNoAi(true);
        guard.setNoGravity(true);
        guard.setInvulnerable(true);
        return guard;
    }

    private int stock() {
        return barrel.countItem(Items.FLINT);
    }

    private static int carried(Responder guard) {
        return guard.getOffhandItem().is(Items.FLINT) ? guard.getOffhandItem().getCount() : 0;
    }

    /** For the fixture. Its messages must never look like the gap itself. */
    private void require(boolean ok, String reason) {
        helper.assertTrue(ok, "fault of this test, " + where + " after " + waited + ": " + reason);
    }
}
