package dev.afterfall;

import static dev.afterfall.SquadSupply.Status.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The supply rounds of {@link SquadSupply} with real soldiers and barrels, without a trial server or a weapon mod. Bricks
 * stand in for magazines. Both calibers are arrows and differ only in their data, as with a weapon mod that has one item
 * for all rounds. Each test finishes within one tick, so nobody walks and the tests can share the transfer log.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class SquadSupplyCheck {
    private static final int CAPACITY = 12, OWN = 1, OTHER = 2;
    private static final BlockPos POST = new BlockPos(4, 1, 3), BENCH = new BlockPos(4, 1, 4);

    private SquadSupplyCheck() {}

    /** Magazines that do not fit must not count as stock, and two of three soldiers must not be served alone. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aShortRackIssuesNothing(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var otherCaliber = magazine("other", rounds(OTHER, "A", CAPACITY));
            var stacked = own("stacked", CAPACITY).copyWithCount(2);
            depot.bench().setItem(3, own("M0", CAPACITY));
            depot.bench().setItem(4, otherCaliber.copy());
            depot.bench().setItem(5, own("partial", 11));
            depot.bench().setItem(6, own("M1", CAPACITY));
            depot.bench().setItem(7, stacked.copy());
            var before = depot.snapshot();
            depot.issued(SHORT, 1, "one short");
            depot.same(before, "one short");
            depot.recorded(0, "one short");

            depot.bench().setItem(8, own("M2", CAPACITY));
            depot.issued(ISSUED, 3, "complete");
            for (int repeat = 0; repeat < 2; repeat++) {
                for (int i = 0; i < 3; i++) depot.hand(i, own("M" + i, CAPACITY), "issued");
                depot.holds(depot.bench(), "issued", Map.of(4, otherCaliber, 5, own("partial", 11), 7, stacked));
                depot.recorded(1, "issued");
                depot.issued(FULL, 0, "repeated");
            }
        });
        helper.succeed();
    }

    /** The last soldier is the obstacle each time, so the first two would already have been served. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aRefusedRosterMovesNothing(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            for (int slot = 3; slot < 6; slot++) depot.bench().setItem(slot, own("M" + slot, CAPACITY));
            var level = depot.level();
            var last = depot.soldiers().get(2);
            for (var held : List.of(new ItemStack(Items.STICK), own("partial", 7),
                    magazine("other", rounds(OTHER, "A", CAPACITY)))) {
                last.setItemSlot(EquipmentSlot.OFFHAND, held);
                refused(depot, BLOCKED, "hand holds " + held.getHoverName().getString());
            }
            last.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);

            var before = depot.snapshot();
            var twice = List.of(depot.soldiers().get(0), last, last);
            helper.assertTrue(depot.supply().issue(level, twice).status() == UNAVAILABLE
                    && depot.supply().issue(level, List.of()).status() == UNAVAILABLE, "accepted a wrong roster");
            depot.same(before, "wrong roster");

            var place = last.position();
            last.moveTo(helper.absolutePos(BENCH.south(5)).getBottomCenter());
            refused(depot, UNAVAILABLE, "too far away");
            last.moveTo(place);
            last.station(helper.absolutePos(POST.west()));
            refused(depot, UNAVAILABLE, "another post");
            last.station(helper.absolutePos(POST));

            for (var setting : List.of(AfterfallConfig.PERSONNEL, AfterfallConfig.ALPHA5_LOGISTICS)) {
                setting.set(false);
                refused(depot, UNAVAILABLE, "switched off");
                helper.assertTrue(depot.supply().refillNext(level).status() == SquadSupply.Refill.BLOCKED
                        && !depot.supply().rack(level) && !depot.supply().queueNext(level, depot.inbox())
                        && !depot.supply().acceptReturn(level, last), "works while switched off");
                depot.same(before, "switched off");
                setting.set(true);
            }
            depot.recorded(0, "refused");
            depot.issued(ISSUED, 3, "after all refusals");
        });
        helper.succeed();
    }

    /** One soldier used 5 rounds. Only its magazine goes back, is filled from stock and is issued again. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aUsedMagazineComesBackOnce(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var level = depot.level();
            var supply = depot.supply();
            var user = depot.soldiers().get(1);
            depot.give(0, own("M0", CAPACITY));
            depot.give(2, own("M2", CAPACITY));
            depot.bench().setItem(Armory.SUPPLY, rounds(OWN, "A", 5));

            depot.give(1, magazine("other", rounds(OTHER, "A", 7)));
            var before = depot.snapshot();
            helper.assertTrue(!supply.acceptReturn(level, user), "took another caliber");
            depot.same(before, "another caliber");
            depot.give(1, own("M1", 7));
            depot.bench().setItem(Armory.MAGAZINE, new ItemStack(Items.STICK));
            before = depot.snapshot();
            helper.assertTrue(!supply.acceptReturn(level, user), "bench was in use");
            depot.same(before, "bench in use");
            depot.bench().setItem(Armory.MAGAZINE, ItemStack.EMPTY);
            helper.assertTrue(!supply.acceptReturn(level, depot.soldiers().get(0)), "took a full magazine");
            depot.hand(0, own("M0", CAPACITY), "full magazine");

            helper.assertTrue(supply.acceptReturn(level, user) && !supply.acceptReturn(level, user), "not returned once");
            depot.hand(1, ItemStack.EMPTY, "returned");
            depot.holds(depot.bench(), "returned",
                    Map.of(Armory.MAGAZINE, own("M1", 7), Armory.SUPPLY, rounds(OWN, "A", 5)));
            helper.assertTrue(!supply.rack(level), "racked a partial magazine");
            helper.assertTrue(supply.bench().fill(CAPACITY) == 5 && supply.rack(level) && !supply.rack(level),
                    "not filled and racked once");
            depot.holds(depot.bench(), "racked", Map.of(SquadSupply.FIRST, own("M1", CAPACITY)));
            depot.issued(ISSUED, 1, "again");
            depot.issued(FULL, 0, "repeated");
            for (int i = 0; i < 3; i++) depot.hand(i, own("M" + i, CAPACITY), "at the end");
            depot.holds(depot.bench(), "at the end", Map.of());
            depot.recorded(3, "at the end");
        });
        helper.succeed();
    }

    /** The fullest magazine of the loaded lot goes first. Other lots and calibers wait and are never mixed. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void refillsNeverMixLotsOrCalibers(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var otherCaliber = magazine("other", rounds(OTHER, "A", 11));
            var bench = depot.bench();
            bench.setItem(15, own("A4", 4));
            bench.setItem(16, magazine("B11", rounds(OWN, "B", 11)));
            bench.setItem(17, own("A9", 9));
            bench.setItem(18, otherCaliber.copy());
            bench.setItem(Armory.SUPPLY, rounds(OWN, "A", 2));
            var before = depot.snapshot();
            refill(depot, SquadSupply.Refill.SHORT, 1);
            depot.same(before, "short");

            bench.setItem(Armory.SUPPLY, rounds(OTHER, "A", CAPACITY));
            before = depot.snapshot();
            refill(depot, SquadSupply.Refill.NO_MATCH, 0);
            depot.same(before, "other caliber");

            bench.setItem(Armory.SUPPLY, rounds(OWN, "A", 11));
            refill(depot, SquadSupply.Refill.READY, 0);
            depot.holds(bench, "fullest first", Map.of(Armory.SUPPLY, rounds(OWN, "A", 8), 3, own("A9", CAPACITY),
                    15, own("A4", 4), 16, magazine("B11", rounds(OWN, "B", 11)), 18, otherCaliber));
            refill(depot, SquadSupply.Refill.READY, 0);
            refill(depot, SquadSupply.Refill.SHORT, 1);
            bench.setItem(Armory.SUPPLY, rounds(OWN, "B", 1));
            refill(depot, SquadSupply.Refill.READY, 0);
            for (int repeat = 0; repeat < 2; repeat++) {
                refill(depot, SquadSupply.Refill.NO_MATCH, 0);
                depot.holds(bench, "all filled", Map.of(3, own("A9", CAPACITY), 4, own("A4", CAPACITY),
                        5, magazine("B11", rounds(OWN, "B", CAPACITY)), 18, otherCaliber));
            }
            depot.recorded(3, "all filled");
        });
        helper.succeed();
    }

    /** Two benches share one inbox. Whatever neither of them can read stays there. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void sortingTakesOnlyItsOwnCaliber(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var level = depot.level();
            var inbox = depot.inbox();
            var left = Map.of(2, magazine("mixed", rounds(OWN, "A", 3), rounds(OWN, "B", 3)),
                    5, own("stacked", 5).copyWithCount(2), 6, own("overfull", 13), 7, new ItemStack(Items.STICK));
            left.forEach((slot, stack) -> inbox.setItem(slot, stack.copy()));
            inbox.setItem(0, magazine("X12", rounds(OTHER, "A", 12)));
            inbox.setItem(1, own("M4", 4));
            inbox.setItem(3, own("M10", 10));
            inbox.setItem(4, magazine("X7", rounds(OTHER, "A", 7)));

            for (int slot = SquadSupply.RETURNS; slot < SquadSupply.END; slot++)
                depot.bench().setItem(slot, new ItemStack(Items.STICK));
            var before = depot.snapshot();
            helper.assertTrue(!depot.supply().queueNext(level, inbox), "queue was full");
            helper.assertTrue(!depot.supply().queueNext(level, depot.bench()), "bench took from itself");
            depot.same(before, "queue full");
            depot.bench().clearContent();

            for (int i = 0; i < 2; i++)
                helper.assertTrue(depot.supply().queueNext(level, inbox) && depot.otherSupply().queueNext(level, inbox),
                        "not sorted, round " + i);
            helper.assertTrue(!depot.supply().queueNext(level, inbox) && !depot.otherSupply().queueNext(level, inbox),
                    "sorted twice");
            depot.holds(inbox, "sorted", left);
            depot.holds(depot.bench(), "sorted", Map.of(15, own("M10", 10), 16, own("M4", 4)));
            depot.holds(depot.other(), "sorted", Map.of(15, magazine("X12", rounds(OTHER, "A", 12)),
                    16, magazine("X7", rounds(OTHER, "A", 7))));
            depot.recorded(4, "sorted");
        });
        helper.succeed();
    }

    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void everyInterruptedSupplyStepIsUndone(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var level = depot.level();
            var bench = depot.bench();
            depot.inbox().setItem(0, own("M0", 7));
            bench.setItem(Armory.SUPPLY, rounds(OWN, "A", 5));
            undone(depot, "queue", 2, supply -> supply.queueNext(level, depot.inbox()));
            undone(depot, "refill", 6, supply -> supply.refillNext(level).status() == SquadSupply.Refill.READY);
            depot.holds(depot.inbox(), "refilled", Map.of());
            depot.holds(bench, "refilled", Map.of(3, own("M0", CAPACITY)));

            bench.setItem(Armory.MAGAZINE, own("M1", CAPACITY));
            undone(depot, "rack", 2, supply -> supply.rack(level));
            bench.setItem(5, own("M2", CAPACITY));
            undone(depot, "issue", 6, supply -> supply.issue(level, depot.soldiers()).status() == ISSUED);
            depot.holds(bench, "issued", Map.of());
            for (int i = 0; i < 3; i++) depot.hand(i, own("M" + i, CAPACITY), "issued");

            depot.give(1, own("M1", 7));
            undone(depot, "return", 2, supply -> supply.acceptReturn(level, depot.soldiers().get(1)));
            depot.hand(1, ItemStack.EMPTY, "returned");
            depot.holds(bench, "returned", Map.of(Armory.MAGAZINE, own("M1", 7)));
            depot.recorded(5, "all steps");
        });
        helper.succeed();
    }

    /** A directory in place of the log makes the real write fail. No step may report success or move anything. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void aSupplyStepThatCannotBeRecordedIsUndone(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            for (int slot = 3; slot < 6; slot++) depot.bench().setItem(slot, own("M" + slot, CAPACITY));
            unrecorded(depot, "issue", supply -> supply.issue(depot.level(), depot.soldiers()).status(), UNAVAILABLE, ISSUED);
        });
        run(helper, depot -> {
            depot.give(1, own("M1", 7));
            unrecorded(depot, "return", supply -> supply.acceptReturn(depot.level(), depot.soldiers().get(1)), false, true);
        });
        run(helper, depot -> {
            depot.bench().setItem(SquadSupply.RETURNS, own("M1", 7));
            depot.bench().setItem(Armory.SUPPLY, rounds(OWN, "A", 5));
            unrecorded(depot, "refill", supply -> supply.refillNext(depot.level()).status(),
                    SquadSupply.Refill.BLOCKED, SquadSupply.Refill.READY);
        });
        helper.succeed();
    }

    /** Worn gear in its own slot survives supply next to it and saving, and is never overwritten. */
    @GameTest(template = "dispatch")
    @PrefixGameTestTemplate(false)
    public static void equipmentStaysApartFromSupply(GameTestHelper helper) throws IOException {
        run(helper, depot -> {
            var level = depot.level();
            var bench = depot.bench();
            var armory = depot.supply().bench();
            var helmet = new ItemStack(Items.IRON_HELMET);
            helmet.setDamageValue(17);
            helmet.set(DataComponents.CUSTOM_NAME, Component.literal("Worn helmet"));
            var expected = helmet.copy();
            for (var supplies : List.of(rounds(OWN, "A", 1), own("M", 7))) {
                var before = supplies.copy();
                helper.assertTrue(!armory.depositEquipment(supplies) && ItemStack.matches(supplies, before),
                        "supplies taken as equipment");
            }
            AfterfallConfig.ALPHA5_LOGISTICS.set(false);
            helper.assertTrue(!armory.depositEquipment(helmet) && ItemStack.matches(helmet, expected), "taken while off");
            AfterfallConfig.ALPHA5_LOGISTICS.set(true);
            helper.assertTrue(armory.depositEquipment(helmet) && helmet.isEmpty(), "helmet refused");
            var spare = new ItemStack(Items.IRON_HELMET);
            helper.assertTrue(!armory.depositEquipment(spare) && spare.getCount() == 1, "helmet replaced");

            bench.setItem(SquadSupply.RETURNS, own("M0", 7));
            bench.setItem(Armory.SUPPLY, rounds(OWN, "A", 6));
            refill(depot, SquadSupply.Refill.READY, 0);
            depot.issued(SHORT, 2, "next to equipment");
            helper.assertTrue(depot.supply().issue(level, List.of(depot.soldiers().get(0)))
                    .equals(new SquadSupply.Result(ISSUED, 1)), "not issued next to equipment");
            var rest = Map.of(Armory.EQUIPMENT, expected, Armory.SUPPLY, rounds(OWN, "A", 1));
            depot.holds(bench, "after supply", rest);

            var copy = new BarrelBlockEntity(bench.getBlockPos(), bench.getBlockState());
            copy.loadWithComponents(bench.saveWithoutMetadata(level.registryAccess()), level.registryAccess());
            depot.holds(copy, "saved", rest);
        });
        helper.succeed();
    }

    private static void refused(Depot depot, SquadSupply.Status status, String when) {
        var before = depot.snapshot();
        depot.issued(status, 0, when);
        depot.same(before, when);
    }

    private static void refill(Depot depot, SquadSupply.Refill status, int missing) {
        var result = depot.supply().refillNext(depot.level());
        depot.helper().assertTrue(result.equals(new SquadSupply.RefillResult(status, missing)),
                "expected " + status + " " + missing + ", got " + result);
    }

    /** Fails at each write in turn. One write later than the last one, the same step has to succeed. */
    private static void undone(Depot depot, String step, int writes, Predicate<SquadSupply> action) {
        var journal = TransferJournal.get(depot.level());
        int records = journal.size();
        for (int write = 1; write <= writes; write++) {
            var before = depot.snapshot();
            boolean interrupted = false;
            try {
                action.test(depot.interrupted(write));
            } catch (Transfer.Interrupted expected) {
                interrupted = true;
            }
            depot.helper().assertTrue(interrupted, step + ": missed write " + write);
            depot.same(before, step + ", write " + write);
            depot.recorded(records, step + ", write " + write);
        }
        depot.helper().assertTrue(action.test(depot.interrupted(writes + 1)), step + ": retry refused");
        depot.recorded(records + 1, step + ", retry");
    }

    private interface Step<T> {
        T run(SquadSupply supply);
    }

    private static <T> void unrecorded(Depot depot, String name, Step<T> step, T failure, T success) throws IOException {
        var before = depot.snapshot();
        Files.createDirectories(depot.log());
        var result = step.run(depot.supply());
        depot.helper().assertTrue(result.equals(failure), name + " without a record: " + result);
        depot.same(before, name + " without a record");
        depot.recorded(0, name + " without a record");
        Files.delete(depot.log());
        result = step.run(depot.supply());
        depot.helper().assertTrue(result.equals(success), name + " again: " + result);
        depot.recorded(1, name + " again");
    }

    private interface Check {
        void accept(Depot depot) throws IOException;
    }

    /** Fresh barrels, three soldiers with empty hands and an empty log. */
    private static void run(GameTestHelper helper, Check check) throws IOException {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
        var log = level.getServer().getWorldPath(LevelResource.ROOT).resolve("afterfall-transfers")
                .resolve(level.dimension().location().toDebugFileName() + ".log");
        var settings = List.of(AfterfallConfig.ALPHA1_OUTBREAK, AfterfallConfig.PERSONNEL, AfterfallConfig.ALPHA5_LOGISTICS);
        var previous = settings.stream().map(setting -> setting.get()).toList();
        var soldiers = new ArrayList<Responder>();
        try {
            settings.forEach(setting -> setting.set(true));
            forget(level, log);
            helper.setBlock(POST, Blocks.BELL);
            var depot = new Depot(helper, level, barrel(helper, BENCH), barrel(helper, new BlockPos(6, 1, 3)),
                    barrel(helper, new BlockPos(2, 1, 3)), soldiers, log);
            for (var pos : List.of(BENCH.west(), BENCH.east(), BENCH.south())) {
                var soldier = Responder.Role.SOLDIER.type.get().create(level);
                soldier.moveTo(helper.absolutePos(pos).getBottomCenter());
                soldier.station(helper.absolutePos(POST));
                soldiers.add(soldier);
                helper.assertTrue(level.addFreshEntity(soldier) && level.getEntity(soldier.getUUID()) == soldier
                        && soldier.onDuty(), "fixture: soldier not on duty");
            }
            var journal = TransferJournal.get(level);
            for (var barrel : depot.barrels()) helper.assertTrue(journal.ready(level, barrel), "fixture: barrel not ready");
            check.accept(depot);
        } finally {
            soldiers.forEach(Entity::discard);
            for (int i = 0; i < settings.size(); i++) settings.get(i).set(previous.get(i));
            forget(level, log);
        }
    }

    private static void forget(ServerLevel level, Path log) throws IOException {
        TransferJournal.forget(level.getServer());
        Files.deleteIfExists(log);
    }

    private static BarrelBlockEntity barrel(GameTestHelper helper, BlockPos relative) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(relative);
        // Never keep the identity of an earlier barrel, and drop nothing into the world.
        if (level.getBlockEntity(pos) instanceof BarrelBlockEntity earlier) earlier.clearContent();
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        return (BarrelBlockEntity) level.getBlockEntity(pos);
    }

    private static Predicate<ItemStack> caliber(int number) {
        var wanted = new CustomModelData(number);
        return stack -> stack.is(Items.ARROW) && wanted.equals(stack.get(DataComponents.CUSTOM_MODEL_DATA));
    }

    private static ItemStack rounds(int caliber, String lot, int count) {
        var stack = new ItemStack(Items.ARROW, count);
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(caliber));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Lot " + lot));
        return stack;
    }

    private static ItemStack magazine(String name, ItemStack... contents) {
        var stack = new ItemStack(Items.BRICK);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }

    private static ItemStack own(String name, int count) {
        return magazine(name, rounds(OWN, "A", count));
    }

    private record Depot(GameTestHelper helper, ServerLevel level, BarrelBlockEntity bench, BarrelBlockEntity other,
                         BarrelBlockEntity inbox, List<Responder> soldiers, Path log) {
        SquadSupply supply() { return interrupted(0); }

        SquadSupply interrupted(int write) {
            return new SquadSupply(new Armory(bench, Items.BRICK, caliber(OWN), CAPACITY), helper.absolutePos(POST), write);
        }

        SquadSupply otherSupply() {
            return new SquadSupply(new Armory(other, Items.BRICK, caliber(OTHER), CAPACITY), helper.absolutePos(POST));
        }

        List<BarrelBlockEntity> barrels() { return List.of(bench, other, inbox); }

        void give(int soldier, ItemStack stack) {
            soldiers.get(soldier).setItemSlot(EquipmentSlot.OFFHAND, stack);
        }

        void issued(SquadSupply.Status status, int count, String when) {
            var result = supply().issue(level, soldiers);
            helper.assertTrue(result.equals(new SquadSupply.Result(status, count)),
                    when + ": expected " + status + " " + count + ", got " + result);
        }

        void recorded(int count, String when) {
            int size = TransferJournal.get(level).size();
            helper.assertTrue(size == count, when + ": " + size + " records instead of " + count);
        }

        /** Every slot of all barrels, then the hands. */
        List<ItemStack> snapshot() {
            var stacks = new ArrayList<ItemStack>();
            for (var barrel : barrels())
                for (int slot = 0; slot < barrel.getContainerSize(); slot++) stacks.add(barrel.getItem(slot).copy());
            for (var soldier : soldiers) stacks.add(soldier.getOffhandItem().copy());
            return stacks;
        }

        void same(List<ItemStack> before, String when) {
            var now = snapshot();
            for (int i = 0; i < before.size(); i++)
                helper.assertTrue(ItemStack.matches(now.get(i), before.get(i)),
                        when + ": place " + i + " changed from " + before.get(i) + " to " + now.get(i));
        }

        void hand(int soldier, ItemStack expected, String when) {
            var held = soldiers.get(soldier).getOffhandItem();
            helper.assertTrue(ItemStack.matches(held, expected), when + ": soldier " + soldier + " holds " + held);
        }

        /** These slots hold exactly these stacks and all others are empty. */
        void holds(BarrelBlockEntity barrel, String when, Map<Integer, ItemStack> expected) {
            for (int slot = 0; slot < barrel.getContainerSize(); slot++)
                helper.assertTrue(ItemStack.matches(barrel.getItem(slot), expected.getOrDefault(slot, ItemStack.EMPTY)),
                        when + ": slot " + slot + " holds " + barrel.getItem(slot));
        }
    }
}
