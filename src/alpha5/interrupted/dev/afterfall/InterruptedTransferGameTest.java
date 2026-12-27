package dev.afterfall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Interrupts one transfer between two barrels: a magazine with 7 rounds moves over and gets 5 more. A restart is
 * imitated by loading a barrel's older data and reading the log again. This does not replace the crash trial, which
 * stops a real process. Bricks stand in for magazines. Each test finishes within one tick, so they can share the log.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class InterruptedTransferGameTest {
    private static final int WRITES = 4;

    private InterruptedTransferGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void everyInterruptedWriteIsUndone(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            for (int write = 1; write <= WRITES; write++) {
                boolean interrupted = false;
                try {
                    depot.move(write);
                } catch (Transfer.Interrupted expected) {
                    interrupted = true;
                }
                helper.assertTrue(interrupted, "missed write " + write);
                depot.before("after write " + write);
                helper.assertTrue(!Files.exists(depot.log()), "recorded an interrupted transfer");
            }
            helper.assertTrue(depot.move(WRITES + 1), "retry refused");
            depot.after("retry");
        });
        helper.succeed();
    }

    /** A directory in place of the log makes the real write fail on every system. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aFailedLogWriteUndoesTheTransfer(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            Files.createDirectories(depot.log());
            helper.assertTrue(!depot.move(0), "accepted without a record");
            depot.before("after the failed write");
            Files.delete(depot.log());
            helper.assertTrue(depot.move(0), "retry refused");
            depot.after("retry");
        });
        helper.succeed();
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anOlderSaveOfEitherBarrelIsFinishedOnce(GameTestHelper helper) throws IOException {
        for (boolean oldSource : List.of(false, true)) for (boolean oldTarget : List.of(false, true)) {
            run(helper, depot -> {
                var when = "old source " + oldSource + ", old target " + oldTarget;
                var registries = depot.level().registryAccess();
                var source = depot.source().saveWithFullMetadata(registries).copy();
                var target = depot.target().saveWithFullMetadata(registries).copy();
                helper.assertTrue(depot.move(0), "transfer refused");
                if (oldSource) depot.source().loadWithComponents(source, registries);
                if (oldTarget) depot.target().loadWithComponents(target, registries);

                var journal = depot.restart();
                int replays = oldSource || oldTarget ? 1 : 0;
                for (int i = 0; i < 2; i++) {
                    helper.assertTrue(journal.recover(depot.level()) && journal.replayed() == replays
                            && journal.pending() == 0, when + ": replayed " + journal.replayed());
                    depot.after(when);
                }
                // The next session finds both sides up to date and forgets the record.
                journal = depot.restart();
                helper.assertTrue(journal.recover(depot.level()) && journal.replayed() == 0 && journal.size() == 0,
                        when + ": record kept");
                depot.after(when + ", second restart");
            });
        }
        helper.succeed();
    }

    /** Someone used the slot after the older save. Neither barrel may be overwritten. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void changedStockIsHeld(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var registries = depot.level().registryAccess();
            var older = depot.source().saveWithFullMetadata(registries).copy();
            helper.assertTrue(depot.move(0), "transfer refused");
            depot.source().loadWithComponents(older, registries);
            depot.source().setItem(0, new ItemStack(Items.STICK));

            var journal = depot.restart();
            helper.assertTrue(journal.recover(depot.level()) && journal.replayed() == 0 && journal.pending() == 1,
                    "changed stock was not held");
            helper.assertTrue(!journal.ready(depot.level(), depot.source()), "held barrel still supplies");
            helper.assertTrue(journal.ready(depot.level(), depot.target()), "finished barrel is closed");
            depot.holds(depot.source(), "held source", new ItemStack(Items.STICK));
            depot.holds(depot.target(), "held target", ItemStack.EMPTY, magazine(12), ItemStack.EMPTY);
        });
        helper.succeed();
    }

    private interface Check {
        void accept(Depot depot) throws IOException;
    }

    /** Fresh barrels and an empty log. */
    private static void run(GameTestHelper helper, Check check) throws IOException {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
        var log = level.getServer().getWorldPath(LevelResource.ROOT).resolve("afterfall-transfers")
                .resolve(level.dimension().location().toDebugFileName() + ".log");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        try {
            flag.set(true);
            forget(level, log);
            var depot = new Depot(helper, level, barrel(helper, 1), barrel(helper, 2), log);
            depot.source().setItem(0, magazine(7));
            depot.target().setItem(Armory.SUPPLY, rounds(5));
            var journal = TransferJournal.get(level);
            helper.assertTrue(journal.ready(level, depot.source()) && journal.ready(level, depot.target()), "not ready");
            depot.before("start");
            check.accept(depot);
        } finally {
            flag.set(previous);
            forget(level, log);
        }
    }

    private static void forget(ServerLevel level, Path log) throws IOException {
        TransferJournal.forget(level.getServer());
        Files.deleteIfExists(log);
    }

    private static BarrelBlockEntity barrel(GameTestHelper helper, int x) {
        var pos = helper.absolutePos(new BlockPos(x, 2, 1));
        // Never keep the identity of an earlier barrel, and drop nothing into the world.
        if (helper.getLevel().getBlockEntity(pos) instanceof BarrelBlockEntity earlier) earlier.clearContent();
        helper.getLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        return (BarrelBlockEntity) helper.getLevel().getBlockEntity(pos);
    }

    private record Depot(GameTestHelper helper, ServerLevel level, BarrelBlockEntity source, BarrelBlockEntity target,
                         Path log) {
        boolean move(int interruptAt) {
            try (var tx = new Transfer(level, interruptAt)) {
                tx.put(target, Armory.MAGAZINE, tx.take(source, 0));
                helper.assertTrue(tx.fill(new Armory(target, Items.BRICK, Items.ARROW, 12), 5) == 5, "not filled");
                return tx.commit();
            }
        }

        /** Drops everything the journal knows and reads the file again. */
        TransferJournal restart() {
            TransferJournal.forget(level.getServer());
            return TransferJournal.get(level);
        }

        void before(String when) {
            holds(source, when + ", source", magazine(7));
            holds(target, when + ", target", ItemStack.EMPTY, ItemStack.EMPTY, rounds(5));
        }

        void after(String when) {
            holds(source, when + ", source");
            holds(target, when + ", target", ItemStack.EMPTY, magazine(12), ItemStack.EMPTY);
        }

        /** The first slots hold exactly these stacks and all others are empty. */
        void holds(BarrelBlockEntity barrel, String when, ItemStack... expected) {
            for (int slot = 0; slot < barrel.getContainerSize(); slot++)
                helper.assertTrue(ItemStack.matches(barrel.getItem(slot),
                        slot < expected.length ? expected[slot] : ItemStack.EMPTY),
                        when + ": slot " + slot + " holds " + barrel.getItem(slot));
        }
    }

    private static ItemStack rounds(int count) {
        var stack = new ItemStack(Items.ARROW, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Interrupted lot"));
        return stack;
    }

    private static ItemStack magazine(int count) {
        var stack = new ItemStack(Items.BRICK);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Interrupted magazine"));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(rounds(count))));
        return stack;
    }
}
