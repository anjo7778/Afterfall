package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Competing writer after final admission, first directly and then downstream of a dedicated barrel. */
final class ContendedAssembly {
    private static final BlockPos BUFFER = MaterialStarvation.CENTER.below(2);
    private static final BlockPos SHARED = BUFFER.east(4);
    private static final BlockPos STORE = BUFFER.west(4);
    private static final int SLOT = 17;
    private final GameTestHelper h;
    private final MaterialStarvation rig;
    private final ItemStack inlet = new ItemStack(ShelterInlet.BLOCK.get());
    private final ItemStack stone = new ItemStack(Items.STONE, 64);

    ContendedAssembly(GameTestHelper helper) {
        h = helper;
        rig = new MaterialStarvation(h);
    }

    void run(String phase) {
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        switch (phase) {
            case "block" -> {
                rig.install();
                for (var pos : new BlockPos[]{SHARED, STORE})
                    h.getLevel().setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
                for (var pos : new BlockPos[]{BUFFER, SHARED})
                    for (int i = 0; i < 27; i++) if (i != SLOT)
                        h.assertTrue(rig.port(pos).insertItem(i, stone.copy(), false).isEmpty(), "Fill");
                h.assertTrue(rig.port(STORE).insertItem(0, stone.copy(), false).isEmpty(), "Competitor");
                h.runAtTickTime(100, () -> start(BUFFER));
                h.runAtTickTime(800, () -> {
                    audit(stone, ItemStack.EMPTY, false, true);
                    h.assertTrue(move(BUFFER, SLOT, STORE, 0, stone), "Restore direct space");
                });
            }
            case "release" -> {
                h.runAtTickTime(100, () -> {
                    audit(inlet, ItemStack.EMPTY, false, false);
                    h.assertTrue(move(BUFFER, SLOT, STORE, 1, inlet), "Retain first craft");
                    start(SHARED);
                });
                h.runAtTickTime(800, this::blocked);
            }
            case "verify" -> {
                h.runAtTickTime(100, this::blocked);
                h.runAtTickTime(180, () -> {
                    blocked();
                    h.assertTrue(move(SHARED, SLOT, STORE, 0, stone), "Restore shared space");
                    h.assertTrue(move(BUFFER, SLOT, SHARED, SLOT, inlet), "Expected delivery");
                    h.assertTrue(!move(BUFFER, SLOT, SHARED, SLOT, inlet), "Second delivery");
                    audit(ItemStack.EMPTY, inlet, true, false);
                });
            }
            default -> throw new IllegalArgumentException(phase);
        }
        for (int i = 1; i < 940; i++) h.runAtTickTime(i, this::noDrops);
        h.runAtTickTime(940, () -> {
            switch (phase) {
                case "block" -> audit(inlet, ItemStack.EMPTY, false, false);
                case "release" -> blocked();
                case "verify" -> audit(ItemStack.EMPTY, inlet, true, false);
            }
            flag.set(previous);
            LogUtils.getLogger().info("AF_CONTENTION PASS {} inlets={} stone=3392 drops=0", phase,
                    phase.equals("block") ? 1 : 2);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private void start(BlockPos contested) {
        for (int i = 0; i < 9; i++) if (i != 4) rig.insert(i, false);
        for (var pos : new BlockPos[]{BUFFER, contested})
            h.assertTrue(rig.port(pos).insertItem(SLOT, inlet.copy(), true).isEmpty(), "No preview capacity");
        rig.insert(4, false);
        h.assertTrue(move(STORE, 0, contested, SLOT, stone), "Second writer could not occupy preview");
        h.assertTrue(ItemStack.matches(rig.port(contested).insertItem(SLOT, inlet.copy(), true), inlet),
                "Competing insert did not block");
    }

    private void blocked() {
        audit(inlet, stone, true, false);
        h.assertTrue(!move(BUFFER, SLOT, SHARED, SLOT, inlet), "Delivered into occupied slot");
        audit(inlet, stone, true, false);
    }

    private boolean move(BlockPos from, int src, BlockPos to, int dst, ItemStack expected) {
        var source = rig.port(from);
        var target = rig.port(to);
        var preview = source.extractItem(src, expected.getCount(), true);
        if (!ItemStack.matches(preview, expected) || !target.insertItem(dst, preview, true).isEmpty()) return false;
        var actual = source.extractItem(src, expected.getCount(), false);
        h.assertTrue(ItemStack.matches(actual, expected) && target.insertItem(dst, actual, false).isEmpty(),
                "Unexpected transfer refusal");
        return true;
    }

    private void noDrops() {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(BUFFER).inflate(7)).isEmpty(), "Spill");
    }

    private void audit(ItemStack buffer, ItemStack shared, boolean archived, boolean pending) {
        var level = h.getLevel();
        int held = 0;
        for (int i = 0; i < 9; i++) {
            var pos = MaterialStarvation.cell(i);
            h.assertTrue(rig.port(pos).getStackInSlot(0).isEmpty(), "Unconsumed input");
            var tag = level.getBlockEntity(pos).saveWithFullMetadata(level.registryAccess());
            var grid = tag.getCompound("GroupedItems").getList("Grid", 10);
            for (int n = 0; n < grid.size(); n++) {
                var item = ItemStack.parseOptional(level.registryAccess(), grid.getCompound(n).getCompound("item"));
                if (item.isEmpty()) continue;
                h.assertTrue(i == 7 && tag.getString("Phase").equals("INSERTING") && ItemStack.matches(item, inlet),
                        "Unexpected crafter contents");
                held++;
            }
        }
        h.assertTrue(held == (pending ? 1 : 0), "Pending count " + held);
        for (int i = 0; i < 27; i++) {
            var store = i == 0 && !buffer.is(Items.STONE) && !shared.is(Items.STONE) ? stone
                    : i == 1 && archived ? inlet : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(rig.port(STORE).getStackInSlot(i), store)
                    && ItemStack.matches(rig.port(BUFFER).getStackInSlot(i), i == SLOT ? buffer : stone)
                    && ItemStack.matches(rig.port(SHARED).getStackInSlot(i), i == SLOT ? shared : stone),
                    "Inventory changed at " + i);
        }
        noDrops();
    }
}