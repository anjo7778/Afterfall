package dev.afterfall;

import static dev.afterfall.FoodStackHistory.lot;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Test-only custody between server ticks. No atomicity across independently written chunks. */
final class TransitFoodTransfer {
    private static final BlockPos SOURCE = new BlockPos(264, 72, 8);
    private static final BlockPos TRANSIT = SOURCE.east(3);
    private static final BlockPos TARGET = SOURCE.west(1024);
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);
    private static final String KEY = "TrialDestination";
    private final GameTestHelper h;
    private BlockEntity previewed;
    private int detached = -1;

    TransitFoodTransfer(GameTestHelper h) { this.h = h; }

    void run(String phase) {
        var level = h.getLevel();
        level.setChunkForced(SOURCE.getX() >> 4, SOURCE.getZ() >> 4, true);
        level.getChunkAt(SOURCE);
        h.assertTrue(!loaded(), "Destination already loaded");
        if (phase.equals("outage")) {
            for (var pos : new BlockPos[]{SOURCE, TRANSIT, TARGET}) {
                h.assertTrue(level.isEmptyBlock(pos), "Dirty site");
                level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
            }
            previewed = level.getBlockEntity(TARGET);
            UUID id = UUID.randomUUID();
            for (var entity : new BlockEntity[]{previewed, level.getBlockEntity(TRANSIT)}) {
                entity.getPersistentData().putUUID(KEY, id);
                entity.setChanged();
            }
            put(SOURCE, 0, lot(7, A));
            put(SOURCE, 1, lot(5, B));
            put(TARGET, 0, lot(61, A));
            put(TARGET, 1, lot(62, B));
            inventory(SOURCE, 7, 5);
            inventory(TRANSIT, 0, 0);
            inventory(TARGET, 61, 62);
            stage(0, 3);
            stage(1, 2);
            pending();
            inventory(TARGET, 61, 62);
            // Only ordinary temporary access held the remote chunk. Wait for actual detachment.
            for (int tick = 10; tick <= 270; tick += 10) {
                int sample = tick;
                h.runAtTickTime(tick, () -> {
                    if (loaded() || !previewed.isRemoved()) {
                        detached = -1;
                        h.assertTrue(sample < 270, "Remote barrel did not unload");
                        return;
                    }
                    if (detached < 0) detached = sample;
                    refused();
                    if (sample - detached >= 40) {
                        LogUtils.getLogger().info("AF_TRANSIT detached={} lastRetry={}", detached, sample);
                        finish(phase, 5);
                    } else h.assertTrue(sample < 270, "Unstable unload");
                });
            }
            return;
        }
        boolean pending = phase.equals("return");
        h.assertTrue(pending || phase.equals("verify"), "Unknown phase");
        h.runAtTickTime(20, () -> {
            if (pending) refused();
            else {
                inventory(SOURCE, 4, 3);
                inventory(TRANSIT, 0, 0);
                h.assertTrue(!loaded(), "Unexpected destination load");
            }
        });
        h.runAtTickTime(80, () -> {
            h.assertTrue(!loaded(), "Retry forced destination");
            level.setChunkForced(TARGET.getX() >> 4, TARGET.getZ() >> 4, true);
            level.getChunkAt(TARGET);
            if (pending) {
                pending();
                inventory(TARGET, 61, 62);
                h.assertTrue(deliver(0) == 3 && deliver(1) == 2, "Missing transfer");
            }
            settled();
        });
        h.runAtTickTime(160, () -> {
            settled();
            finish(phase, 0);
        });
    }

    private void stage(int slot, int amount) {
        var source = port(SOURCE);
        var offer = source.extractItem(slot, amount, true);
        h.assertTrue(offer.getCount() == amount && port(TARGET).insertItem(slot, offer, true).isEmpty(), "Preview");
        put(TRANSIT, slot, source.extractItem(slot, amount, false));
    }

    private int deliver(int slot) {
        if (!loaded()) return 0;
        var level = h.getLevel();
        var current = level.getBlockEntity(TARGET);
        var tag = level.getBlockEntity(TRANSIT).getPersistentData();
        if (current == null || current.isRemoved() || !tag.hasUUID(KEY) || !current.getPersistentData().hasUUID(KEY)
                || !tag.getUUID(KEY).equals(current.getPersistentData().getUUID(KEY))) return 0;
        var input = port(TRANSIT);
        var output = port(TARGET);
        var offer = input.extractItem(slot, 64, true);
        if (offer.isEmpty() || !output.insertItem(slot, offer.copy(), true).isEmpty()) return 0;
        var remaining = output.insertItem(slot, input.extractItem(slot, offer.getCount(), false), false);
        if (!remaining.isEmpty()) put(TRANSIT, slot, remaining.copy());
        return offer.getCount() - remaining.getCount();
    }

    private void pending() {
        inventory(SOURCE, 4, 3);
        inventory(TRANSIT, 3, 2);
    }

    private void refused() {
        pending();
        h.assertTrue(deliver(0) == 0 && deliver(1) == 0 && !loaded() && !h.getLevel().getForcedChunks()
                .contains(ChunkPos.asLong(TARGET.getX() >> 4, TARGET.getZ() >> 4)), "Unloaded delivery");
        pending();
    }

    private void settled() {
        h.assertTrue(deliver(0) == 0 && deliver(1) == 0, "Duplicate delivery");
        inventory(SOURCE, 4, 3);
        inventory(TRANSIT, 0, 0);
        inventory(TARGET, 64, 64);
    }

    private boolean loaded() {
        return h.getLevel().getChunkSource().getChunkNow(TARGET.getX() >> 4, TARGET.getZ() >> 4) != null;
    }

    private IItemHandler port(BlockPos pos) {
        h.assertTrue(!pos.equals(TARGET) || loaded(), "Unloaded lookup");
        return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    private void put(BlockPos pos, int slot, ItemStack stack) {
        h.assertTrue(!stack.isEmpty() && port(pos).insertItem(slot, stack, false).isEmpty(), "Insertion");
    }

    private void inventory(BlockPos pos, int a, int b) {
        var handler = port(pos);
        h.assertTrue(handler.getSlots() == 27 && h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(pos).inflate(4)).isEmpty(), "Spill or missing inventory");
        for (int i = 0; i < 27; i++) {
            var expected = i == 0 ? lot(a, A) : i == 1 ? lot(b, B) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(expected, handler.getStackInSlot(i)), "Changed lot at " + pos + "/" + i);
        }
    }

    private void finish(String phase, int pending) {
        var level = h.getLevel();
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_FOOD PASS {} transit A=68 B=67 pending={} drops=0", phase, pending);
        h.succeed();
    }
}
