package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Verify the completed assembly is retained inside the crafter while the target is full. */
final class FullAssembly {
    private static final BlockPos OUTPUT = MaterialStarvation.CENTER.below(2);
    private static final BlockPos SPARE = OUTPUT.east(4);
    private static final int SLOT = 17;
    private final GameTestHelper h;
    private final MaterialStarvation rig;

    FullAssembly(GameTestHelper helper) {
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
                h.getLevel().setBlockAndUpdate(SPARE, Blocks.BARREL.defaultBlockState());
                for (int i = 0; i < 27; i++)
                    h.assertTrue(rig.port(OUTPUT).insertItem(i, stone(), false).isEmpty(), "Barrel setup");
                h.runAtTickTime(100, () -> {
                    for (int i = 0; i < 9; i++) rig.insert(i, false);
                });
                h.runAtTickTime(800, () -> audit(false));
            }
            case "release" -> {
                trace(0);
                for (int tick : new int[]{1, 5, 10, 20, 40, 80, 100, 179, 181, 220, 400}) {
                    int sample = tick;
                    h.runAtTickTime(tick, () -> trace(sample));
                }
                h.runAtTickTime(100, () -> audit(false));
                h.runAtTickTime(180, () -> {
                    var preview = rig.port(OUTPUT).extractItem(SLOT, 64, true);
                    h.assertTrue(ItemStack.matches(preview, stone()), "Missing blocker");
                    audit(false);
                    var moved = rig.port(OUTPUT).extractItem(SLOT, 64, false);
                    h.assertTrue(rig.port(SPARE).insertItem(0, moved, false).isEmpty(), "Blocked reserve");
                });
                h.runAtTickTime(500, () -> audit(true));
            }
            case "verify" -> h.runAtTickTime(100, () -> audit(true));
            default -> throw new IllegalArgumentException(phase);
        }
        h.runAtTickTime(940, () -> {
            boolean delivered = !phase.equals("block");
            audit(delivered);
            flag.set(previous);
            LogUtils.getLogger().info("AF_ASSEMBLY_BUFFER PASS {} buffered={} delivered={} stone=1728 drops=0",
                    phase, delivered ? 0 : 1, delivered ? 1 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private static ItemStack stone() { return new ItemStack(Items.STONE, 64); }

    private void trace(int tick) {
        var level = h.getLevel();
        var cell = MaterialStarvation.cell(7);
        var tag = level.getBlockEntity(cell).saveWithFullMetadata(level.registryAccess());
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(OUTPUT).inflate(7));
        var items = drops.stream().map(entity -> entity.getItem().toString()).toList();
        LogUtils.getLogger().info("AF_BUFFER tick={} phase={} grid={} slot={} spare={} drops={}", tick,
                tag.getString("Phase"), tag.getCompound("GroupedItems"), rig.port(OUTPUT).getStackInSlot(SLOT),
                rig.port(SPARE).getStackInSlot(0), items);
    }

    private void audit(boolean delivered) {
        trace(-1);
        var level = h.getLevel();
        int buffered = 0;
        var inlet = new ItemStack(ShelterInlet.BLOCK.get());
        for (int i = 0; i < 9; i++) {
            var cell = MaterialStarvation.cell(i);
            var machine = (KineticBlockEntity) level.getBlockEntity(cell);
            h.assertTrue(Math.abs(machine.getSpeed()) > 0 && rig.port(cell).getStackInSlot(0).isEmpty(),
                    "Unpowered or unconsumed " + i);
            var tag = machine.saveWithFullMetadata(level.registryAccess());
            var grid = tag.getCompound("GroupedItems").getList("Grid", 10);
            for (int n = 0; n < grid.size(); n++) {
                var item = ItemStack.parseOptional(level.registryAccess(), grid.getCompound(n).getCompound("item"));
                if (item.isEmpty()) continue;
                h.assertTrue(i == 7 && tag.getString("Phase").equals("INSERTING") && ItemStack.matches(item, inlet),
                        "Unexpected buffered item " + item + " at " + i);
                buffered++;
            }
        }
        h.assertTrue(buffered == (delivered ? 0 : 1), "Incorrect pending assembly count " + buffered);
        var barrel = rig.port(OUTPUT);
        var spare = rig.port(SPARE);
        for (int i = 0; i < 27; i++) {
            h.assertTrue(ItemStack.matches(barrel.getStackInSlot(i), delivered && i == SLOT ? inlet : stone())
                    && ItemStack.matches(spare.getStackInSlot(i), delivered && i == 0 ? stone() : ItemStack.EMPTY),
                    "Changed output at " + i);
        }
        h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(OUTPUT).inflate(7)).isEmpty(), "Spill");
    }
}
