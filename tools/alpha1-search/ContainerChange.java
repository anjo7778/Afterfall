package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Engine-only delayed operations on real vanilla block entities. No pathfinding or actor code. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ContainerChange {
    private enum Change { POSITION_ONLY, STABLE, SWAP, NEW_TABLE, NEW_SEED, OTHER_OPENER, AFTER_UNPACK }
    private static final int DELAY = 4;
    private static final long SEED = 7211L;

    private ContainerChange() {}

    private record Reading(RandomizableContainerBlockEntity entity, ResourceKey<LootTable> key, long seed) {
        static Reading at(ServerLevel level, BlockPos pos) {
            if (!level.hasChunkAt(pos) || !(level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity box)
                    || box.isRemoved()) throw new IllegalStateException("missing loaded test container");
            return new Reading(box, box.getLootTable(), box.getLootTableSeed());
        }
    }

    private static final class Sample {
        final GameTestHelper h;
        final ServerLevel level;
        final BlockPos pos;
        final Change change;
        final SimpleContainer received = new SimpleContainer(1);
        final Block type;
        Reading start;
        long due;
        int attempts, taken;
        List<ItemStack> inventory;

        Sample(GameTestHelper h, Block type, Change change, BlockPos relative) {
            this.h = h;
            this.level = h.getLevel();
            this.change = change;
            this.type = type;
            pos = h.absolutePos(relative);
            h.setBlock(relative, type);
            var box = Reading.at(level, pos).entity();
            box.setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, SEED);
            box.setChanged();
            begin();
        }

        void check(boolean ok, String why) {
            h.assertTrue(ok, type + " " + change + " " + why);
        }

        void begin() {
            start = Reading.at(level, pos);
            check(start.key() != null && received.isEmpty(), "expected unopened site");
            due = level.getGameTime() + DELAY;
        }

        void replace() {
            var state = level.getBlockState(pos);
            var next = (RandomizableContainerBlockEntity) ((EntityBlock) type).newBlockEntity(pos, state);
            level.removeBlockEntity(pos);
            level.setBlockEntity(next);
            next.setLootTable(start.key(), start.seed());
            next.setChanged();
            var live = Reading.at(level, pos);
            check(start.entity().isRemoved() && start.entity() != next && live.entity() == next
                    && live.key().equals(start.key()) && live.seed() == start.seed()
                    && level.getBlockState(pos).equals(state), "replacement did not preserve site and table");
        }

        void interrupt() {
            check(level.getGameTime() == due - 1 && start.equals(Reading.at(level, pos)), "early change");
            switch (change) {
                case POSITION_ONLY, SWAP -> replace();
                case NEW_TABLE -> start.entity().setLootTable(BuiltInLootTables.SIMPLE_DUNGEON, SEED);
                case NEW_SEED -> start.entity().setLootTable(start.key(), SEED + 1);
                case OTHER_OPENER -> {
                    start.entity().unpackLootTable(null);
                    inventory = copy(start.entity());
                    check(!start.entity().isEmpty(), "missing control inventory");
                }
                default -> { }
            }
        }

        // The control accepts any sealed object at the recorded coordinates. The other jobs
        // require the full reading to match, then check the live identity once more after filling.
        boolean finish() {
            attempts++;
            if (level.getGameTime() < due) return false;
            var now = Reading.at(level, pos);
            if (now.key() == null || (change != Change.POSITION_ONLY && !start.equals(now))) return false;
            var box = now.entity();
            box.unpackLootTable(null);
            check(box.getLootTable() == null && !box.isEmpty(), "unpack failed");
            var original = copy(box);
            if (change == Change.AFTER_UNPACK && attempts == 1) {
                // Deliberately interleave a swap here. No mod callback is assumed.
                replace();
            }
            if (Reading.at(level, pos).entity() != box || box.isRemoved()) {
                same(box, original);
                return false;
            }
            int slot = 0;
            while (slot < original.size() && original.get(slot).isEmpty()) slot++;
            check(slot < original.size(), "empty inventory");
            var expected = original.get(slot).split(1);
            var item = box.removeItem(slot, 1);
            check(ItemStack.matches(item, expected) && received.addItem(item).isEmpty()
                    && ItemStack.matches(received.getItem(0), expected), "incorrect transfer");
            taken++;
            same(box, original);
            inventory = original;
            return true;
        }

        List<ItemStack> copy(RandomizableContainerBlockEntity box) {
            check(box.getLootTable() == null, "reading would open the inventory");
            var stacks = new ArrayList<ItemStack>();
            for (int i = 0; i < box.getContainerSize(); i++) stacks.add(box.getItem(i).copy());
            return stacks;
        }

        void same(RandomizableContainerBlockEntity box, List<ItemStack> stacks) {
            check(box.getLootTable() == null && box.getContainerSize() == stacks.size(), "unexpected inventory");
            for (int i = 0; i < stacks.size(); i++) {
                check(ItemStack.matches(stacks.get(i), box.getItem(i)), "unexpected contents at slot " + i);
            }
        }

        boolean retry() {
            return switch (change) {
                case SWAP, NEW_TABLE, NEW_SEED, AFTER_UNPACK -> true;
                default -> false;
            };
        }

        void first() {
            check(level.getGameTime() == due, "wrong completion tick");
            var before = Reading.at(level, pos);
            switch (change) {
                case POSITION_ONLY, SWAP -> check(start.entity() != before.entity()
                        && start.key().equals(before.key()) && start.seed() == before.seed(), "expected swap");
                case NEW_TABLE -> check(start.entity() == before.entity()
                        && BuiltInLootTables.SIMPLE_DUNGEON.equals(before.key()) && start.seed() == before.seed(),
                        "expected table change only");
                case NEW_SEED -> check(start.entity() == before.entity()
                        && start.key().equals(before.key()) && start.seed() + 1 == before.seed(), "expected seed change only");
                case OTHER_OPENER -> check(start.entity() == before.entity() && before.key() == null, "still sealed");
                default -> check(start.equals(before), "unexpected change");
            }

            boolean completed = finish();
            check(completed == (change == Change.POSITION_ONLY || change == Change.STABLE), "wrong initial decision");
            var after = Reading.at(level, pos);
            check(!finish() && after.equals(Reading.at(level, pos)), "stale completion changed the site");
            if (retry()) {
                check(received.isEmpty() && taken == 0 && after.key() != null, "replacement spent or item taken");
                if (change == Change.AFTER_UNPACK) {
                    check(after.entity() != start.entity() && start.key().equals(after.key())
                            && after.seed() == start.seed(), "late replacement lost");
                } else {
                    check(after.equals(before), "unexpected change during rejection");
                }
                begin();
            } else {
                same(after.entity(), inventory);
            }
        }

        void early() {
            if (retry()) check(level.getGameTime() == due - 1 && !finish()
                    && start.equals(Reading.at(level, pos)) && received.isEmpty(), "progress inherited");
        }

        void done() {
            if (retry()) check(level.getGameTime() == due && finish(), "fresh operation failed");
            check(!finish(), "second withdrawal");
            int expected = change == Change.OTHER_OPENER ? 0 : 1;
            check(taken == expected && received.getItem(0).getCount() == expected, "unbalanced receipt");
            same(Reading.at(level, pos).entity(), inventory);
            LogUtils.getLogger().info("AF_SEARCH CASE type={} change={} fresh={} transferred={}",
                    type, change, retry(), taken);
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch", timeoutTicks = 80)
    public static void interrupted(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && level.players().isEmpty()
                && !AfterfallConfig.ALPHA1_OUTBREAK.get(), "fresh isolated GameTest required");
        var samples = new ArrayList<Sample>();
        for (var type : List.of(Blocks.CHEST, Blocks.BARREL)) {
            for (var change : Change.values()) {
                int i = samples.size();
                samples.add(new Sample(h, type, change, new BlockPos(1 + 2 * (i % 4), 1, 1 + 2 * (i / 4))));
            }
        }
        h.runAfterDelay(DELAY - 1, () -> samples.forEach(Sample::interrupt));
        h.runAfterDelay(DELAY, () -> {
            samples.forEach(Sample::first);
            long rejected = samples.stream().filter(s -> s.taken == 0).count();
            long controls = samples.stream().filter(s -> s.change == Change.POSITION_ONLY && s.taken == 1).count();
            long stable = samples.stream().filter(s -> s.change == Change.STABLE && s.taken == 1).count();
            h.assertTrue(rejected == 10 && controls == 2 && stable == 2, "missing initial decisions");
            LogUtils.getLogger().info("AF_SEARCH FIRST controls={} stable={} rejected={}", controls, stable, rejected);
        });
        h.runAfterDelay(2 * DELAY - 1, () -> samples.forEach(Sample::early));
        h.runAfterDelay(2 * DELAY, () -> {
            samples.forEach(Sample::done);
            long fresh = samples.stream().filter(Sample::retry).count();
            long spent = samples.stream().filter(s -> s.taken == 0).count();
            int transfers = samples.stream().mapToInt(s -> s.taken).sum();
            h.assertTrue(samples.size() == 14 && fresh == 8 && spent == 2 && transfers == 12, "incomplete matrix");
            LogUtils.getLogger().info("AF_SEARCH PASS cases={} fresh={} spent={} transfers={}",
                    samples.size(), fresh, spent, transfers);
            h.succeed();
        });
    }
}
