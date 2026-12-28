package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Two same-tick users on the same Create feed and return. A quote reserves no water. */
final class SharedWater {
    private static final BlockPos BIN = new BlockPos(264, 72, 8), FEED = BIN.west(4), RETURN = BIN.east(4);
    private final GameTestHelper h;
    private final LaundryReturn laundry;
    private final ShowerMeter shower;

    SharedWater(GameTestHelper h) {
        this.h = h;
        laundry = new LaundryReturn(h);
        shower = new ShowerMeter(h);
    }

    private void audit(int clean, int grey, boolean washed) {
        shower.stock(FEED, ShelterInlet.pure(clean));
        shower.stock(RETURN, LaundryReturn.grey(grey));
        var bin = laundry.barrel();
        for (int i = 0; i < bin.getContainerSize(); i++) {
            var expected = i == 0 ? LaundryReturn.tunic(!washed) : i == 1 ? new ItemStack(Items.STRING, 13) : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(bin.getItem(i), expected), "Unexpected inventory " + i);
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(BIN).inflate(6)).isEmpty(), "Spill");
    }

    private void contend(boolean washFirst) {
        int available = washFirst ? 275 : 300;
        for (int request : new int[]{100, 250}) {
            var quoted = laundry.tank(FEED).drain(ShelterInlet.pure(request), SIMULATE);
            h.assertTrue(quoted.getAmount() == request, "Both quotes must fit independently");
        }
        audit(available, washFirst ? 130 : 50, false);
        if (washFirst) {
            h.assertTrue(laundry.wash(FEED), "Laundry refused");
            h.assertTrue(!shower.interval(FEED), "Shower spent stale quote");
            audit(25, 330, true);
        } else {
            h.assertTrue(shower.interval(FEED), "Shower refused");
            h.assertTrue(!laundry.wash(FEED), "Laundry spent stale quote");
            audit(200, 130, false);
        }
    }

    void run(String phase) {
        var level = h.getLevel();
        boolean seed = phase.equals("block");
        if (seed) {
            level.setBlockAndUpdate(BIN, Blocks.BARREL.defaultBlockState());
            for (var p : new BlockPos[]{FEED, RETURN})
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
            laundry.barrel().setItem(0, LaundryReturn.tunic(true));
            laundry.barrel().setItem(1, new ItemStack(Items.STRING, 13));
            laundry.barrel().setChanged();
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    laundry.put(FEED, ShelterInlet.pure(300));
                    laundry.put(RETURN, LaundryReturn.grey(50));
                    contend(false);
                }
                case "release" -> {
                    audit(200, 130, false);
                    h.assertTrue(!laundry.wash(FEED), "Short intake accepted after restart");
                    laundry.put(FEED, ShelterInlet.pure(75));
                    contend(true);
                }
                case "verify" -> audit(25, 330, true);
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            if (seed) audit(200, 130, false);
            else {
                h.assertTrue(!shower.interval(FEED) && !laundry.wash(FEED), "Unexpected extra charge");
                audit(25, 330, true);
            }
            LogUtils.getLogger().info("AF_SHARED_WATER PASS {} clean={} grey={} washed={}", phase,
                    laundry.tank(FEED).getFluidInTank(0).getAmount(),
                    laundry.tank(RETURN).getFluidInTank(0).getAmount(), !seed);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
