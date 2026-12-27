package dev.afterfall;

import static dev.afterfall.FoodStackHistory.lot;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Controlled slot-to-slot transfers between two vanilla barrels in non-neighboring chunks. */
final class PartialFoodTransfer {
    private static final BlockPos FROM = new BlockPos(264, 72, 8);
    private static final BlockPos TO = FROM.east(512);
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);

    static void run(GameTestHelper h, String phase) {
        load(h, FROM);
        if (phase.equals("outage")) {
            load(h, TO);
            for (var pos : new BlockPos[]{FROM, TO}) {
                h.assertTrue(h.getLevel().isEmptyBlock(pos), "Dirty storage site");
                h.getLevel().setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
            }
            put(h, FROM, 0, lot(5, A));
            put(h, FROM, 1, lot(4, B));
            put(h, TO, 0, lot(62, A));
            put(h, TO, 1, lot(63, B));
            audit(h, 5, 4, 62, 63, 0);
            h.assertTrue(move(h, 0, 1, false) == 0 && move(h, 1, 0, false) == 0, "Cross-history merge");
            h.assertTrue(move(h, 0, 0, true) == 2 && move(h, 1, 1, true) == 1, "Preview amount");
            audit(h, 5, 4, 62, 63, 0);
            h.assertTrue(move(h, 0, 0, false) == 2 && move(h, 1, 1, false) == 1, "Partial acceptance");
            audit(h, 3, 3, 64, 64, 0);
        } else {
            boolean pending = phase.equals("return");
            h.assertTrue(pending || phase.equals("verify"), "Unexpected phase");
            for (int tick : new int[]{10, 40, 80}) {
                h.runAtTickTime(tick, () -> {
                    h.assertTrue(!loaded(h, TO), "Destination unexpectedly loaded");
                    source(h, pending ? 3 : 0, pending ? 3 : 0);
                    h.assertTrue(move(h, 0, 2, true) == 0 && move(h, 1, 3, true) == 0
                            && move(h, 0, 2, false) == 0 && move(h, 1, 3, false) == 0, "Unloaded transfer");
                    h.assertTrue(!loaded(h, TO) && !h.getLevel().getForcedChunks()
                            .contains(ChunkPos.asLong(TO.getX() >> 4, TO.getZ() >> 4)), "Retry loaded destination");
                    source(h, pending ? 3 : 0, pending ? 3 : 0);
                });
            }
            h.runAtTickTime(100, () -> {
                h.assertTrue(!loaded(h, TO), "Delayed load on retry");
                load(h, TO);
                if (pending) {
                    audit(h, 3, 3, 64, 64, 0);
                    h.assertTrue(move(h, 0, 0, false) == 0 && move(h, 1, 1, false) == 0, "Full retry");
                    audit(h, 3, 3, 64, 64, 0);
                    h.assertTrue(move(h, 0, 2, false) == 3 && move(h, 1, 3, false) == 3, "Lost remainder");
                }
                h.assertTrue(move(h, 0, 2, false) == 0 && move(h, 1, 3, false) == 0, "Replay");
                audit(h, 0, 0, 64, 64, 3);
            });
        }
        h.runAtTickTime(160, () -> {
            boolean first = phase.equals("outage");
            audit(h, first ? 3 : 0, first ? 3 : 0, 64, 64, first ? 0 : 3);
            var level = h.getLevel();
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_FOOD PASS {} partial A=67 B=67 pending={} drops=0", phase, first ? 6 : 0);
            h.succeed();
        });
    }

    private static int move(GameTestHelper h, int from, int to, boolean simulate) {
        if (!loaded(h, TO) || !loaded(h, FROM)) return 0;
        var source = port(h, FROM);
        var target = port(h, TO);
        var offer = source.extractItem(from, 64, true);
        if (offer.isEmpty()) return 0;
        var preview = target.insertItem(to, offer.copy(), true);
        int accepted = offer.getCount() - preview.getCount();
        if (simulate || accepted == 0) return accepted;
        var sent = source.extractItem(from, offer.getCount(), false);
        h.assertTrue(ItemStack.matches(sent, offer), "Source changed");
        var remainder = target.insertItem(to, sent, false);
        if (!remainder.isEmpty()) put(h, FROM, from, remainder.copy());
        h.assertTrue(ItemStack.matches(remainder, preview), "Unexpected remainder");
        return accepted;
    }

    private static void load(GameTestHelper h, BlockPos pos) {
        h.getLevel().setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
        h.getLevel().getChunkAt(pos);
    }

    private static boolean loaded(GameTestHelper h, BlockPos pos) {
        return h.getLevel().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    private static IItemHandler port(GameTestHelper h, BlockPos pos) {
        h.assertTrue(loaded(h, pos), "Must not resolve an unloaded port");
        return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    private static void put(GameTestHelper h, BlockPos pos, int slot, ItemStack stack) {
        h.assertTrue(port(h, pos).insertItem(slot, stack, false).isEmpty(), "Rejected custody");
    }

    private static void source(GameTestHelper h, int a, int b) {
        inventory(h, FROM, lot(a, A), lot(b, B));
    }

    private static void audit(GameTestHelper h, int a, int b, int da, int db, int extra) {
        h.assertTrue(a + da + extra == 67 && b + db + extra == 67, "Wrong lot totals");
        source(h, a, b);
        inventory(h, TO, lot(da, A), lot(db, B), lot(extra, A), lot(extra, B));
    }

    private static void inventory(GameTestHelper h, BlockPos pos, ItemStack... expected) {
        var port = port(h, pos);
        h.assertTrue(port.getSlots() == 27 && h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(pos).inflate(6)).isEmpty(), "Spill or changed inventory");
        for (int i = 0; i < 27; i++)
            h.assertTrue(ItemStack.matches(i < expected.length ? expected[i] : ItemStack.EMPTY,
                    port.getStackInSlot(i)), "Changed exposure or count at " + pos + " slot " + i);
    }
}
