package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * One world, opened by three GameTest servers one after another, each in its own process and stopped normally.
 *
 * <ol>
 * <li>Two transfers per case. The log file of the first one fails to close. Then some barrels get their data from before
 *     both transfers, as if Minecraft had saved them earlier.
 * <li>The barrels and the log come from disk. Every missing half is finished once.
 * <li>The barrels and the log come from disk again. Nothing is left to do, and the next number is a new one.
 * </ol>
 *
 * The name does not end in GameTest, because the build leaves out those classes: they expect a new world.
 */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class TransferReloadCheck {
    private static final int A = 0, B = 1, C = 2;
    /** Magazine numbers by slot, 0 for an empty slot. */
    private static final int[][] BEFORE = {{1, 2}, {}, {3}};
    /** Both kinds of case start with A to B. Then follows A to C or C to B. */
    private static final int[][][] AFTER = {{{}, {1}, {3, 2}}, {{0, 2}, {1, 3}, {}}};
    private static final int CASES = 16;

    private TransferReloadCheck() {}

    /** Kind of the second transfer, every choice of older barrels, and two numbers per case. */
    private record Case(int index) {
        int kind() { return index / 8; }
        int from() { return kind() == 0 ? A : C; }
        int to() { return kind() == 0 ? C : B; }
        boolean older(int barrel) { return (index % 8 >> barrel & 1) != 0; }
        long first() { return 2 * index + 1; }
        long second() { return first() + 1; }
        /** Number of the last transfer of a barrel. */
        long last(int barrel) { return barrel == from() || barrel == to() ? second() : first(); }

        /** Each barrel in its own chunk, above the ground and far from the spawn point. */
        BlockPos pos(int barrel) {
            return new BlockPos(4104 + 16 * index, -50, 4104 + 16 * barrel);
        }

        ItemStack magazine(int number) {
            if (number == 0) return ItemStack.EMPTY;
            var stack = new ItemStack(Items.BRICK);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("Case " + index + " magazine " + number));
            stack.set(DataComponents.CONTAINER,
                    ItemContainerContents.fromItems(List.of(new ItemStack(Items.ARROW, 5 + number))));
            return stack;
        }
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void transfersSurviveSeparateBoots(GameTestHelper helper) throws Exception {
        var world = new World(helper);
        var marks = world.root.resolve("afterfall-reload");
        int boot = 1;
        while (Files.exists(marks.resolve("boot" + boot))) boot++;
        switch (boot) {
            case 1 -> world.transfer();
            case 2 -> world.finish();
            case 3 -> world.reopen();
            default -> helper.fail("All three boots are done. Use a new run ID");
        }
        Files.createDirectories(marks);
        Files.createFile(marks.resolve("boot" + boot));
        LogUtils.getLogger().info("AF_RELOAD boot {} passed", boot);
        helper.succeed();
    }

    /** Otherwise the next boot would keep the old test area loaded, and TestBatchChunks would take it for its own. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        if (!(event.getServer() instanceof GameTestServer server)) return;
        var level = server.overworld();
        for (long chunk : level.getForcedChunks().toLongArray())
            level.setChunkForced(net.minecraft.world.level.ChunkPos.getX(chunk), net.minecraft.world.level.ChunkPos.getZ(chunk), false);
    }

    private static final class World {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final Path root, log;
        private final List<Case> cases = new ArrayList<>();

        World(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
            root = level.getServer().getWorldPath(LevelResource.ROOT);
            log = root.resolve("afterfall-transfers").resolve(level.dimension().location().toDebugFileName() + ".log");
            for (int i = 0; i < CASES; i++) cases.add(new Case(i));
        }

        /** Boot 1. */
        void transfer() throws Exception {
            helper.assertTrue(!Files.exists(log), "not a new world");
            var journal = TransferJournal.get(level);
            for (var test : cases) for (int i = 0; i < 3; i++) {
                level.getChunk(test.pos(i));
                level.setBlockAndUpdate(test.pos(i), Blocks.BARREL.defaultBlockState());
                var barrel = barrel(test, i);
                for (int slot = 0; slot < BEFORE[i].length; slot++) barrel.setItem(slot, test.magazine(BEFORE[i][slot]));
                helper.assertTrue(journal.ready(level, barrel), "not ready");
            }
            // The journal has no way to pass in a file, and its source belongs to tests that are still waiting.
            var faulty = new FaultyFile(log);
            var field = TransferJournal.class.getDeclaredField("log");
            field.setAccessible(true);
            field.set(journal, new FrameLog(faulty.path));

            var registries = level.registryAccess();
            for (var test : cases) {
                var older = new ArrayList<net.minecraft.nbt.CompoundTag>();
                for (int i = 0; i < 3; i++) older.add(barrel(test, i).saveWithFullMetadata(registries));
                faulty.faults.add(FaultyFile.Fault.CLOSE);
                helper.assertTrue(move(test, A, B), "stored transfer refused, " + test);
                helper.assertTrue(faulty.faults.isEmpty(), "fault not reached");
                helper.assertTrue(move(test, test.from(), test.to()), "second transfer refused, " + test);
                for (int i = 0; i < 3; i++) {
                    check(test, i, false, "boot 1");
                    if (!test.older(i)) continue;
                    barrel(test, i).loadWithComponents(older.get(i), registries);
                    barrel(test, i).setChanged();
                    check(test, i, true, "boot 1, older barrel");
                }
            }
            logged(LongStream.rangeClosed(1, 2 * CASES).boxed().toList(), "boot 1");
        }

        /** Boot 2. */
        void finish() throws IOException {
            for (var test : cases) for (int i = 0; i < 3; i++) check(test, i, test.older(i), "boot 2, as loaded");
            logged(LongStream.rangeClosed(1, 2 * CASES).boxed().toList(), "boot 2, as loaded");

            var replays = replays();
            var journal = TransferJournal.get(level);
            helper.assertTrue(journal.pending() == 2 * CASES, "boot 2: " + journal.pending() + " transfers read");
            for (int i = 1; i <= 2; i++) {
                helper.assertTrue(journal.recover(level) && journal.pending() == 0 && journal.replayed() == replays.size(),
                        "boot 2, check " + i + ": pending " + journal.pending() + ", replayed " + journal.replayed());
                finished("boot 2, check " + i);
            }
            // Replayed transfers are kept until a later session has read both sides from the save.
            logged(replays, "boot 2, finished");
        }

        /** Boot 3. */
        void reopen() throws IOException {
            finished("boot 3, as loaded");
            logged(replays(), "boot 3, as loaded");

            var journal = TransferJournal.get(level);
            helper.assertTrue(journal.pending() == replays().size(), "boot 3: " + journal.pending() + " transfers read");
            helper.assertTrue(journal.recover(level) && journal.pending() == 0 && journal.size() == 0
                    && journal.replayed() == 0, "boot 3: pending " + journal.pending() + ", kept " + journal.size()
                    + ", replayed " + journal.replayed());
            finished("boot 3, checked");
            logged(List.of(), "boot 3, checked");

            helper.assertTrue(move(cases.get(0), B, A), "new transfer refused");
            logged(List.of(2L * CASES + 1), "boot 3, new transfer");
        }

        /** Transfers with at least one older side. */
        private List<Long> replays() {
            var numbers = new ArrayList<Long>();
            for (var test : cases) {
                if (test.older(A) || test.older(B)) numbers.add(test.first());
                if (test.older(test.from()) || test.older(test.to())) numbers.add(test.second());
            }
            return numbers;
        }

        private BarrelBlockEntity barrel(Case test, int barrel) {
            level.getChunk(test.pos(barrel));
            if (level.getBlockEntity(test.pos(barrel)) instanceof BarrelBlockEntity found) return found;
            throw new IllegalStateException("no barrel " + "ABC".charAt(barrel) + " in " + test);
        }

        /** The first magazine goes into the first empty slot. */
        private boolean move(Case test, int from, int to) {
            var source = barrel(test, from);
            var target = barrel(test, to);
            int taken = 0, free = 0;
            while (source.getItem(taken).isEmpty()) taken++;
            while (!target.getItem(free).isEmpty()) free++;
            try (var tx = new Transfer(level, 0)) {
                tx.put(target, free, tx.take(source, taken));
                return tx.commit();
            }
        }

        private void finished(String when) {
            for (var test : cases) for (int i = 0; i < 3; i++) check(test, i, false, when);
        }

        /** Every slot of the barrel, and the number of its last transfer. */
        private void check(Case test, int index, boolean older, String when) {
            var barrel = barrel(test, index);
            var name = when + ": " + test + ", barrel " + "ABC".charAt(index);
            var expected = older ? BEFORE[index] : AFTER[test.kind()][index];
            for (int slot = 0; slot < barrel.getContainerSize(); slot++)
                helper.assertTrue(ItemStack.matches(barrel.getItem(slot),
                        test.magazine(slot < expected.length ? expected[slot] : 0)),
                        name + ", slot " + slot + " holds " + barrel.getItem(slot));
            long number = new TransferJournal.Store(barrel).sequence();
            helper.assertTrue(number == (older ? 0 : test.last(index)), name + " has number " + number);
        }

        /** Numbers of all transfers in the real file, in order. */
        private void logged(List<Long> expected, String when) throws IOException {
            var numbers = new ArrayList<Long>();
            for (var frame : new FrameLog(log).open()) {
                var tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame)));
                if (tag.contains("at", Tag.TAG_LIST)) numbers.add(tag.getLong("last"));
            }
            helper.assertTrue(numbers.equals(expected), when + ": logged " + numbers + " instead of " + expected);
        }
    }
}
