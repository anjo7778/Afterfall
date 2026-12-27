package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** Save a real bottle in a backed-up smart chute. Only move a stack of stone on reload. */
final class FullBarrel {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DEPOT_FULL"));
    private static final BlockPos DEPOT = DepotRestartGameTest.SPOUT.below(2);
    private static final BlockPos SPARE = DEPOT.below(2).east(3);
    private static final int SLOT = 17;
    private final GameTestHelper h;
    private DepotRestartGameTest.Ports p;
    private IItemHandler chute;
    private IItemHandler spare;
    private boolean arrived;

    FullBarrel(GameTestHelper h) {
        this.h = h;
    }

    void schedule(String phase) {
        h.assertTrue(AutoCollection.ENABLED && !PumpRecovery.ENABLED, "Wrong barrel profile");
        if (phase.equals("block")) h.getLevel().setBlockAndUpdate(SPARE, Blocks.BARREL.defaultBlockState());
        h.runAtTickTime(20, () -> {
            p = DepotRestartGameTest.ports(h);
            chute = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, DEPOT.below(), Direction.DOWN);
            spare = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, SPARE, Direction.UP);
            h.assertTrue(chute != null && chute.getSlots() == 1 && spare != null && spare.getSlots() == 27
                    && p.barrel().getSlots() == 27, "Missing equipment");
            if (phase.equals("block")) {
                AutoCollection.check(p, true);
                h.assertTrue(p.source().fill(ShelterInlet.pure(250), EXECUTE) == 250
                        && p.items().insertItem(0, new ItemStack(Items.GLASS_BOTTLE, 2), false).isEmpty(), "Stock");
                p.audit(2, 0, 0, 250, 0, 2, 250);
                for (int i = 0; i < 27; i++)
                    h.assertTrue(p.barrel().insertItem(i, new ItemStack(Items.STONE, 64), false).isEmpty(), "Load");
                h.assertTrue(p.send(), "Rejected metered dose");
            } else {
                arrived = phase.equals("verify");
                audit(false, arrived);
            }
        });
        switch (phase) {
            case "block" -> {
                h.runAtTickTime(100, () -> {
                    audit(true, false);
                    AutoCollection.release(p);
                });
                h.runAtTickTime(140, () -> audit(false, false));
            }
            case "release" -> {
                h.runAtTickTime(120, () -> {
                    audit(false, false);
                    var stack = p.barrel().extractItem(SLOT, 64, false);
                    h.assertTrue(stone(stack) && spare.insertItem(0, stack, false).isEmpty(), "Blocker transfer");
                    audit(false, true);
                });
                for (int i = 121; i < 240; i++) {
                    int tick = i;
                    h.runAtTickTime(i, () -> {
                        boolean wasStored = arrived;
                        audit(false, true);
                        if (!wasStored && arrived) LogUtils.getLogger().info("AF_FULL arrived tick={}", tick);
                    });
                }
            }
            case "verify" -> h.runAtTickTime(120, () -> audit(false, true));
            default -> throw new IllegalArgumentException(phase);
        }
        h.runAtTickTime(240, () -> {
            boolean released = !phase.equals("block");
            audit(false, released);
            h.assertTrue(arrived == released, "Wrong delivery state");
            LogUtils.getLogger().info("AF_FULL PASS {} stone=1728 glass=1 chute={} stored={} drops=0", phase,
                    p.count(chute, 0), arrived ? 1 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private static boolean stone(ItemStack stack) {
        return stack.is(Items.STONE) && stack.getCount() == 64;
    }

    private void audit(boolean buffered, boolean released) {
        for (int i = 0; i < 27; i++) {
            if (!released || i != SLOT) h.assertTrue(stone(p.barrel().getStackInSlot(i)), "Lost barrel stock");
            var stack = spare.getStackInSlot(i);
            h.assertTrue(released && i == 0 ? stone(stack) : stack.isEmpty(), "Wrong spare stock");
        }
        var output = p.barrel().getStackInSlot(SLOT);
        boolean stored = released && !output.isEmpty();
        h.assertTrue(!stored || (output.getCount() == 1 && WaterRigGameTest.pureBottle(output)), "Grade");
        h.assertTrue(!arrived || stored, "Delivery reversed");
        arrived = stored;
        var held = p.items().getStackInSlot(0);
        h.assertTrue(held.is(Items.GLASS_BOTTLE) && held.getCount() == 1
                && p.count(p.items(), 1) == (buffered ? 1 : 0)
                && p.count(chute, 0) == (buffered || stored ? 0 : 1)
                && p.source().getFluidInTank(0).isEmpty() && p.spout().getFluidInTank(0).isEmpty()
                && h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(DEPOT).inflate(6)).isEmpty(),
                "Lost, dropped or duplicate stock");
    }
}
