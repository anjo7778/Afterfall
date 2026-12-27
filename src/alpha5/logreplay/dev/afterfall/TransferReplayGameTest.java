package dev.afterfall;

import static dev.afterfall.FaultyFile.Fault.*;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Two real transfers between three barrels, with a fault while the first one is logged. Then a restart is imitated by
 * loading any of the barrels from before both transfers and reading the log again. No process is stopped. Bricks stand
 * in for magazines. Each test finishes within one tick, so it can share the log with others.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class TransferReplayGameTest {
    private static final int A = 0, B = 1, C = 2;

    private TransferReplayGameTest() {}

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aFailedCloseNeverReusesATransferNumber(GameTestHelper helper) throws Exception {
        var depot = new Depot(helper);
        try {
            depot.reset();
            boolean first = depot.failing(Set.of(CLOSE), A, B);
            boolean second = depot.move(A, C);
            var numbers = depot.numbers();
            helper.assertTrue(new HashSet<>(numbers).size() == numbers.size(), "transfer number used twice: " + numbers);
            helper.assertTrue(first && second && numbers.size() == 2, "accepted " + first + " and " + second
                    + ", logged " + numbers);
        } finally {
            depot.forget();
        }
        helper.succeed();
    }

    /** If the first transfer was undone but stays in the log, B gets a magazine that is already in C. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aFailedCloseNeverDuplicatesAMagazine(GameTestHelper helper) throws Exception {
        survivesRestart(helper, Set.of(CLOSE), A, C);
    }

    /** If the first transfer was undone but stays in the log, A is emptied although B never got its magazine. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aFailedCloseNeverLosesAMagazine(GameTestHelper helper) throws Exception {
        survivesRestart(helper, Set.of(CLOSE), C, B);
    }

    /** Here the entry was not stored, so the first transfer must still be undone. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aFailedWriteIsStillUndone(GameTestHelper helper) throws Exception {
        var depot = new Depot(helper);
        try {
            depot.reset();
            var before = depot.contents();
            helper.assertTrue(!depot.failing(Set.of(FORCE, CLOSE), A, B), "accepted without a record");
            depot.same(before, "after the failed write");
            helper.assertTrue(depot.numbers().isEmpty(), "record left behind");
        } finally {
            depot.forget();
        }
        survivesRestart(helper, Set.of(FORCE, CLOSE), A, C);
    }

    /** The first transfer is always from A to B. Every choice of older barrels must end with the same stock. */
    private static void survivesRestart(GameTestHelper helper, Set<FaultyFile.Fault> faults, int from, int to)
            throws Exception {
        var depot = new Depot(helper);
        try {
            for (int older = 0; older < 8; older++) {
                depot.reset();
                depot.failing(faults, A, B);
                helper.assertTrue(depot.move(from, to), "second transfer refused");
                depot.conserved("before the restart");
                var expected = depot.contents();

                for (int i = 0; i < 3; i++) if ((older >> i & 1) != 0) depot.loadOlder(i);
                // The second restart finds everything finished and forgets both records.
                for (int restart = 1; restart <= 2; restart++) {
                    var when = "older barrels " + Integer.toBinaryString(older) + ", restart " + restart;
                    var journal = depot.restart();
                    helper.assertTrue(journal.recover(depot.level()) && journal.pending() == 0,
                            when + ": " + journal.pending() + " unfinished");
                    depot.conserved(when);
                    depot.same(expected, when);
                    if (restart == 2) helper.assertTrue(journal.replayed() == 0 && journal.size() == 0, when + ": record kept");
                }
            }
        } finally {
            depot.forget();
        }
        helper.succeed();
    }

    private static final class Depot {
        private final GameTestHelper helper;
        private final Path log;
        private final List<BarrelBlockEntity> barrels = new ArrayList<>();
        private final List<CompoundTag> older = new ArrayList<>();
        private final List<ItemStack> magazines = List.of(magazine(1), magazine(2), magazine(3));

        /** Two magazines in A, one in C. The barrels already have their identity, but no transfer yet. */
        Depot(GameTestHelper helper) throws IOException {
            this.helper = helper;
            helper.assertTrue(level().getServer() instanceof GameTestServer, "isolated test only");
            log = level().getServer().getWorldPath(LevelResource.ROOT).resolve("afterfall-transfers")
                    .resolve(level().dimension().location().toDebugFileName() + ".log");
            forget();
            for (int x = 2; x <= 6; x += 2) {
                var pos = helper.absolutePos(new BlockPos(x, 2, 4));
                // Never keep the identity of an earlier barrel, and drop nothing into the world.
                if (level().getBlockEntity(pos) instanceof BarrelBlockEntity earlier) earlier.clearContent();
                level().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
                level().setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
                barrels.add((BarrelBlockEntity) level().getBlockEntity(pos));
            }
            barrels.get(A).setItem(0, magazines.get(0).copy());
            barrels.get(A).setItem(1, magazines.get(1).copy());
            barrels.get(C).setItem(0, magazines.get(2).copy());
            for (var barrel : barrels) {
                helper.assertTrue(TransferJournal.get(level()).ready(level(), barrel), "not ready");
                older.add(barrel.saveWithFullMetadata(level().registryAccess()));
            }
        }

        net.minecraft.server.level.ServerLevel level() {
            return helper.getLevel();
        }

        void forget() throws IOException {
            TransferJournal.forget(level().getServer());
            Files.deleteIfExists(log);
        }

        void reset() throws IOException {
            forget();
            for (int i = 0; i < 3; i++) loadOlder(i);
            conserved("start");
        }

        /** A copy, because the barrel keeps using parts of the data it is loaded from. */
        void loadOlder(int barrel) {
            barrels.get(barrel).loadWithComponents(older.get(barrel).copy(), level().registryAccess());
        }

        /** Drops everything the journal knows and reads the real file again. */
        TransferJournal restart() {
            TransferJournal.forget(level().getServer());
            return TransferJournal.get(level());
        }

        /** Moves the first magazine through a log on the same file that fails as requested. */
        boolean failing(Set<FaultyFile.Fault> faults, int from, int to) throws ReflectiveOperationException {
            var faulty = new FaultyFile(log);
            // The journal has no way to pass in a file, and its source belongs to tests that are still waiting.
            var field = TransferJournal.class.getDeclaredField("log");
            field.setAccessible(true);
            field.set(TransferJournal.get(level()), new FrameLog(faulty.path));
            faulty.faults.addAll(faults);
            boolean accepted = move(from, to);
            helper.assertTrue(faulty.faults.isEmpty(), "fault not reached: " + faulty.faults);
            return accepted;
        }

        /** The first magazine goes into the first empty slot. */
        boolean move(int from, int to) {
            var source = barrels.get(from);
            var target = barrels.get(to);
            int taken = 0, free = 0;
            while (source.getItem(taken).isEmpty()) taken++;
            while (!target.getItem(free).isEmpty()) free++;
            try (var tx = new Transfer(level(), 0)) {
                tx.put(target, free, tx.take(source, taken));
                return tx.commit();
            }
        }

        /** Numbers of all transfers in the real file. */
        List<Long> numbers() throws IOException {
            var numbers = new ArrayList<Long>();
            for (var frame : new FrameLog(log).open()) {
                var tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame)));
                if (tag.contains("at", Tag.TAG_LIST)) numbers.add(tag.getLong("last"));
            }
            return numbers;
        }

        List<ItemStack> contents() {
            var contents = new ArrayList<ItemStack>();
            for (var barrel : barrels)
                for (int slot = 0; slot < barrel.getContainerSize(); slot++) contents.add(barrel.getItem(slot).copy());
            return contents;
        }

        /** Each magazine exists exactly once with its own rounds, and there is nothing else. */
        void conserved(String when) {
            var found = contents().stream().filter(stack -> !stack.isEmpty()).toList();
            for (int i = 0; i < magazines.size(); i++) {
                var magazine = magazines.get(i);
                long count = found.stream().filter(stack -> ItemStack.matches(stack, magazine)).count();
                helper.assertTrue(count == 1, when + ": magazine " + (i + 1) + " exists " + count + " times");
            }
            helper.assertTrue(found.size() == magazines.size(), when + ": " + found.size() + " stacks");
        }

        void same(List<ItemStack> expected, String when) {
            var actual = contents();
            for (int i = 0; i < expected.size(); i++)
                helper.assertTrue(ItemStack.matches(expected.get(i), actual.get(i)),
                        when + ": barrel " + "ABC".charAt(i / 27) + " slot " + i % 27 + " holds " + actual.get(i));
        }
    }

    private static ItemStack magazine(int number) {
        var stack = new ItemStack(Items.BRICK);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Replay magazine " + number));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.ARROW, 5 + number))));
        return stack;
    }
}
