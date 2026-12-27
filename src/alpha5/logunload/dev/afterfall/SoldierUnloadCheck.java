package dev.afterfall;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Soldiers and barrels in one chunk that really unloads and loads again. Minecraft brings the barrels back with the chunk
 * and the soldiers some ticks later. In between, a transfer that reached only one side must wait. It has to finish by
 * itself when the soldier arrives, through the events in {@link TransferWatch}.
 *
 * <p>The log file fails to close at every transfer. Reading the log again stands in for a restart. The soldiers have no
 * AI here, because their settings are off except while their duty is checked.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class SoldierUnloadCheck {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_unload_check", Comparator.comparingLong(ChunkPos::toLong));
    /** Far from the spawn point. Not a forced chunk, because TestBatchChunks would keep its surroundings loaded. */
    private static final ChunkPos CHUNK = new ChunkPos(400, 400);
    private static final int PATIENCE = 700;

    private enum Stage { LOADING, UNLOADING, RETURNING }

    /** @param issue from the barrel to the soldier, otherwise back. @param olderSoldier otherwise the barrel is older */
    private record Case(int index, boolean issue, boolean olderSoldier) {
        BlockPos post() { return CHUNK.getBlockAt(4, -60, 2 + 4 * index); }
        BlockPos store() { return post().east(2); }
        BlockPos stand() { return post().east(4); }
        long number() { return index + 1; }

        ItemStack magazine() {
            var stack = new ItemStack(Items.BRICK);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("Unload magazine " + index));
            stack.set(DataComponents.CONTAINER,
                    ItemContainerContents.fromItems(List.of(new ItemStack(Items.ARROW, 5 + index))));
            return stack;
        }

        /** What one side holds with or without the transfer. */
        ItemStack held(boolean soldier, boolean done) {
            return (issue == soldier) == done ? magazine() : ItemStack.EMPTY;
        }
    }

    private static final List<Case> CASES = List.of(new Case(0, true, true), new Case(1, true, false),
            new Case(2, false, true), new Case(3, false, false));

    private final GameTestHelper helper;
    private final ServerLevel level;
    private final List<UUID> ids = new ArrayList<>();
    private List<Responder> soldiers = new ArrayList<>();
    private List<BarrelBlockEntity> barrels = new ArrayList<>();
    private Stage stage = Stage.LOADING;
    private int waited, round = 1;

    private SoldierUnloadCheck(GameTestHelper helper) {
        this.helper = helper;
        level = helper.getLevel();
    }

    @GameTest(template = "empty", timeoutTicks = 3600)
    @PrefixGameTestTemplate(false)
    public static void soldiersFinishTransfersWhenTheyReturn(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        settings(false);
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        var check = new SoldierUnloadCheck(helper);
        check.hold();
        helper.onEachTick(check::tick);
    }

    private static void settings(boolean staff) {
        AfterfallConfig.ALPHA1_OUTBREAK.set(staff);
        AfterfallConfig.PERSONNEL.set(staff);
    }

    private void hold() {
        level.getChunkSource().addRegionTicket(TICKET, CHUNK, 2, CHUNK);
    }

    private void enter(Stage next) {
        if (next == Stage.UNLOADING) level.getChunkSource().removeRegionTicket(TICKET, CHUNK, 2, CHUNK);
        stage = next;
        waited = 0;
    }

    private void tick() {
        // This server does not pause between ticks, but files are read and written on other threads.
        LockSupport.parkNanos(10_000_000);
        helper.assertTrue(++waited < PATIENCE, "round " + round + " is stuck while " + stage);
        switch (stage) {
            case LOADING -> {
                if (!level.areEntitiesLoaded(CHUNK.toLong()) || !level.isPositionEntityTicking(CASES.get(0).post())) return;
                transfer();
                enter(Stage.UNLOADING);
            }
            case UNLOADING -> {
                if (!unloaded()) return;
                reopen();
                enter(Stage.RETURNING);
            }
            case RETURNING -> {
                // Nothing here calls the recovery. The arriving soldiers have to start it.
                if (TransferJournal.get(level).pending() > 0) return;
                finished();
                if (round++ == 1) enter(Stage.UNLOADING);
                else helper.succeed();
            }
        }
    }

    /** One transfer per case, then one of its sides is put back to how an older save would hold it. */
    private void transfer() {
        var journal = TransferJournal.get(level);
        helper.assertTrue(journal.size() == 0, "not a new world");
        for (var test : CASES) {
            level.setBlockAndUpdate(test.post(), Blocks.BELL.defaultBlockState());
            level.setBlockAndUpdate(test.store(), Blocks.BARREL.defaultBlockState());
            var barrel = barrel(test);
            barrel.setItem(0, test.held(false, false));
            var soldier = Responder.Role.SOLDIER.type.get().create(level);
            soldier.moveTo(test.stand().getBottomCenter());
            soldier.station(test.post());
            soldier.setItemSlot(EquipmentSlot.OFFHAND, test.held(true, false));
            helper.assertTrue(level.addFreshEntity(soldier), "no soldier for " + test);
            helper.assertTrue(journal.ready(level, barrel), "not ready");
            barrels.add(barrel);
            soldiers.add(soldier);
            ids.add(soldier.getUUID());
        }

        var faulty = new FaultyFile(level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("afterfall-transfers").resolve(level.dimension().location().toDebugFileName() + ".log"));
        try {
            // The journal has no way to pass in a file, and its source belongs to tests that are still waiting.
            var field = TransferJournal.class.getDeclaredField("log");
            field.setAccessible(true);
            field.set(journal, new FrameLog(faulty.path));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
        for (var test : CASES) {
            var barrel = barrels.get(test.index());
            var soldier = soldiers.get(test.index());
            var older = barrel.saveWithFullMetadata(level.registryAccess());
            faulty.faults.add(FaultyFile.Fault.CLOSE);
            try (var tx = new Transfer(level, 0)) {
                if (test.issue()) {
                    tx.hand(soldier, tx.take(barrel, 0));
                } else {
                    var magazine = soldier.getOffhandItem();
                    tx.hand(soldier, ItemStack.EMPTY);
                    tx.put(barrel, 0, magazine);
                }
                helper.assertTrue(tx.commit(), "stored transfer refused, " + test);
            }
            helper.assertTrue(faulty.faults.isEmpty(), "fault not reached");
            check(test, true, true, "after the transfer");

            if (test.olderSoldier()) {
                var hand = new TransferJournal.Hand(soldier);
                hand.set(0, test.held(true, false));
                hand.stamp(0);
            } else {
                barrel.loadWithComponents(older, level.registryAccess());
                barrel.setChanged();
            }
            check(test, test.olderSoldier(), !test.olderSoldier(), "older side");
        }
    }

    /** The old objects are gone for good, so whatever comes back was read from saved data. */
    private boolean unloaded() {
        return level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) == null
                && barrels.stream().allMatch(BarrelBlockEntity::isRemoved)
                && soldiers.stream().allMatch(old -> old.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK);
    }

    /** Reads the log again, then loads the chunk. Its soldiers cannot be there before the next level tick. */
    private void reopen() {
        var when = "round " + round + ", soldiers away";
        TransferJournal.forget(level.getServer());
        var journal = TransferJournal.get(level);
        helper.assertTrue(journal.recover(level) && journal.pending() == CASES.size() && journal.replayed() == 0,
                "round " + round + ", all away: pending " + journal.pending() + ", replayed " + journal.replayed());
        helper.assertTrue(level.getChunkSource().getChunkNow(CHUNK.x, CHUNK.z) == null, "recovery loaded the chunk");

        hold();
        level.getChunk(CHUNK.x, CHUNK.z);
        var old = barrels;
        barrels = new ArrayList<>();
        for (var test : CASES) {
            barrels.add(barrel(test));
            helper.assertTrue(barrels.get(test.index()) != old.get(test.index()), when + ": the same barrel object");
            helper.assertTrue(level.getEntity(ids.get(test.index())) == null, when + ": soldier is already there");
        }
        helper.assertTrue(journal.recover(level) && journal.pending() == CASES.size() && journal.replayed() == 0,
                when + ": pending " + journal.pending() + ", replayed " + journal.replayed());
        for (var test : CASES) {
            boolean older = round == 1 && !test.olderSoldier();
            checkBarrel(test, !older, when);
            // An older barrel may still hold a magazine that the soldier already has. It must not hand that out.
            helper.assertTrue(journal.ready(level, barrels.get(test.index())) != older, when + ": access to " + test);
        }
    }

    private void finished() {
        var when = "round " + round + ", soldiers back";
        var journal = TransferJournal.get(level);
        // Round 2 finds both sides in the save, forgets the records and moves nothing.
        int expected = round == 1 ? CASES.size() : 0;
        for (int i = 0; i < 2; i++)
            helper.assertTrue(journal.recover(level) && journal.replayed() == expected && journal.size() == expected,
                    when + ": replayed " + journal.replayed() + ", kept " + journal.size());

        var old = soldiers;
        soldiers = new ArrayList<>();
        for (var test : CASES) {
            helper.assertTrue(level.getEntity(ids.get(test.index())) instanceof Responder, when + ": no soldier for " + test);
            var soldier = (Responder) level.getEntity(ids.get(test.index()));
            soldiers.add(soldier);
            helper.assertTrue(soldier != old.get(test.index()), when + ": the same soldier object");
            check(test, true, true, when);
            helper.assertTrue(!journal.departed(soldier.getUUID())
                    && !journal.departed(new TransferJournal.Store(barrels.get(test.index())).id()),
                    when + ": unloading was logged as a loss");
            duty(test, soldier, when);
        }
        var area = new AABB(CHUNK.getMinBlockX(), -64, CHUNK.getMinBlockZ(),
                CHUNK.getMaxBlockX() + 1, -40, CHUNK.getMaxBlockZ() + 1);
        helper.assertTrue(level.getEntitiesOfClass(Responder.class, area).size() == CASES.size(), when + ": extra soldiers");
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, area).isEmpty(), when + ": items on the ground");
    }

    /** Everything a soldier saves about its patrol: role, bell and the area around it. */
    private void duty(Case test, Responder soldier, String when) {
        helper.assertTrue(soldier.role == Responder.Role.SOLDIER && soldier.assignedTo(test.post())
                && soldier.getRestrictCenter().equals(test.post()) && soldier.getRestrictRadius() == 5
                && soldier.blockPosition().equals(test.stand()) && soldier.getMainHandItem().is(Items.IRON_SWORD),
                when + ": lost its post, " + test);
        settings(true);
        try {
            helper.assertTrue(soldier.onDuty(), when + ": not on duty, " + test);
        } finally {
            settings(false);
        }
    }

    private BarrelBlockEntity barrel(Case test) {
        if (level.getBlockEntity(test.store()) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("no barrel for " + test);
    }

    /** @param barrelDone whether the barrel includes the transfer. @param soldierDone the same for the soldier */
    private void check(Case test, boolean barrelDone, boolean soldierDone, String when) {
        checkBarrel(test, barrelDone, when);
        var hand = new TransferJournal.Hand(soldiers.get(test.index()));
        helper.assertTrue(ItemStack.matches(hand.get(0), test.held(true, soldierDone))
                && hand.sequence() == (soldierDone ? test.number() : 0),
                when + ": " + test + ", soldier holds " + hand.get(0) + ", number " + hand.sequence());
    }

    private void checkBarrel(Case test, boolean done, String when) {
        var barrel = barrels.get(test.index());
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            helper.assertTrue(ItemStack.matches(barrel.getItem(slot), slot == 0 ? test.held(false, done) : ItemStack.EMPTY),
                    when + ": " + test + ", slot " + slot + " holds " + barrel.getItem(slot));
        long number = new TransferJournal.Store(barrel).sequence();
        helper.assertTrue(number == (done ? test.number() : 0), when + ": " + test + ", barrel has number " + number);
    }
}
