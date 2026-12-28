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

/** An exclusive output barrel, with the final ingredient held upstream until capacity returns. */
final class ReservedAssembly {
    private static final BlockPos OUTPUT = MaterialStarvation.CENTER.below(2);
    private static final BlockPos SPARE = OUTPUT.east(4);
    private static final int SLOT = 17;
    private final GameTestHelper h;
    private final MaterialStarvation rig;

    ReservedAssembly(GameTestHelper helper) {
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
                h.assertTrue(rig.port(SPARE).insertItem(1, glass(), false).isEmpty(), "Reserve setup");
                h.runAtTickTime(100, () -> {
                    for (int i = 0; i < 9; i++) if (i != 4) rig.insert(i, false);
                });
            }
            case "release" -> {
                h.runAtTickTime(180, () -> {
                    audit(false);
                    var moved = rig.port(OUTPUT).extractItem(SLOT, 64, false);
                    h.assertTrue(ItemStack.matches(moved, stone())
                            && rig.port(SPARE).insertItem(0, moved, false).isEmpty(), "Blocked reserve");
                    h.assertTrue(admit() && !admit(), "Expected one admission");
                });
                h.runAtTickTime(880, () -> audit(true));
            }
            case "verify" -> h.runAtTickTime(100, () -> audit(true));
            default -> throw new IllegalArgumentException(phase);
        }
        for (int t = 1; t < 940; t++) {
            int tick = t;
            h.runAtTickTime(tick, () -> {
                noSpill();
                if ((phase.equals("block") && tick > 100 || phase.equals("release") && tick < 180)
                        && tick % 10 == 0) {
                    h.assertTrue(!admit(), "Admitted while blocked");
                    audit(false);
                }
            });
        }
        h.runAtTickTime(940, () -> {
            boolean done = !phase.equals("block");
            audit(done);
            flag.set(previous);
            LogUtils.getLogger().info("AF_RESERVED PASS {} stock={} glass={} delivered={} stone=1728 drops=0",
                    phase, done ? 0 : 8, done ? 0 : 1, done ? 1 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private boolean admit() {
        var source = rig.port(SPARE);
        var target = rig.port(MaterialStarvation.CENTER);
        var preview = source.extractItem(1, 1, true);
        if (!ItemStack.matches(preview, glass())
                || !rig.port(OUTPUT).insertItem(SLOT, new ItemStack(ShelterInlet.BLOCK.get()), true).isEmpty()
                || !target.insertItem(0, preview, true).isEmpty()) return false;
        var actual = source.extractItem(1, 1, false);
        h.assertTrue(ItemStack.matches(actual, glass()) && target.insertItem(0, actual, false).isEmpty(), "Feed");
        return true;
    }

    private static ItemStack stone() { return new ItemStack(Items.STONE, 64); }
    private static ItemStack glass() { return new ItemStack(Items.GLASS); }

    private void noSpill() {
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(OUTPUT).inflate(7)).isEmpty(), "Spill");
    }

    private void audit(boolean done) {
        var level = h.getLevel();
        for (int i = 0; i < 9; i++) {
            var pos = MaterialStarvation.cell(i);
            var machine = (KineticBlockEntity) level.getBlockEntity(pos);
            h.assertTrue(Math.abs(machine.getSpeed()) > 0, "Unpowered " + i);
            var expected = done || i == 4 ? ItemStack.EMPTY : new ItemStack(switch (i) {
                case 1, 7 -> Items.COPPER_INGOT;
                case 3, 5 -> Items.REDSTONE;
                default -> Items.IRON_INGOT;
            });
            h.assertTrue(ItemStack.matches(rig.port(pos).getStackInSlot(0), expected), "Changed input " + i);
            var grid = machine.saveWithFullMetadata(level.registryAccess()).getCompound("GroupedItems").getList("Grid", 10);
            for (int n = 0; n < grid.size(); n++)
                h.assertTrue(ItemStack.parseOptional(level.registryAccess(), grid.getCompound(n).getCompound("item"))
                        .isEmpty(), "Unexpected buffer " + i);
        }
        var barrel = rig.port(OUTPUT);
        var spare = rig.port(SPARE);
        for (int i = 0; i < 27; i++) {
            var output = done && i == SLOT ? new ItemStack(ShelterInlet.BLOCK.get()) : stone();
            var reserve = done && i == 0 ? stone() : !done && i == 1 ? glass() : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(barrel.getStackInSlot(i), output)
                    && ItemStack.matches(spare.getStackInSlot(i), reserve), "Changed output " + i);
        }
        noSpill();
    }
}