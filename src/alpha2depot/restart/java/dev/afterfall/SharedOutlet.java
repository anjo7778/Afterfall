package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** The return is the only bottleneck. Each consumer rechecks space on its own turn. */
final class SharedOutlet {
    private static final BlockPos BIN = new BlockPos(264, 72, 8), FEED = BIN.west(4),
            RETURN = BIN.east(4), STORE = BIN.north(4);
    private final GameTestHelper h;
    private final LaundryReturn laundry;
    private final ShowerMeter shower;
    private final SharedWater shared;

    SharedOutlet(GameTestHelper h) {
        this.h = h;
        laundry = new LaundryReturn(h);
        shower = new ShowerMeter(h);
        shared = new SharedWater(h);
    }

    private void audit(int clean, int free, int stored, boolean washed) {
        shared.audit(clean, 8000 - free, washed);
        shower.stock(STORE, LaundryReturn.grey(stored));
    }

    private void quote() {
        var out = laundry.tank(RETURN);
        h.assertTrue(out.getTankCapacity(0) == 8000 && out.fill(LaundryReturn.grey(80), SIMULATE) == 80
                && out.fill(LaundryReturn.grey(200), SIMULATE) == 200, "Expected both quotes to fit separately");
    }

    void run(String phase) {
        var level = h.getLevel();
        if (phase.equals("block")) {
            level.setBlockAndUpdate(BIN, Blocks.BARREL.defaultBlockState());
            for (var p : new BlockPos[]{FEED, RETURN, STORE})
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
            laundry.barrel().setItem(0, LaundryReturn.tunic(true));
            laundry.barrel().setItem(1, new ItemStack(Items.STRING, 13));
            laundry.barrel().setChanged();
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    laundry.put(FEED, ShelterInlet.pure(1000));
                    laundry.put(RETURN, LaundryReturn.grey(7721));
                    laundry.put(STORE, LaundryReturn.grey(50));
                    quote();
                    audit(1000, 279, 50, false);
                    h.assertTrue(shower.interval(FEED), "Shower refused");
                    audit(900, 199, 50, false);
                    h.assertTrue(!laundry.wash(FEED), "Wash accepted with 199 free");
                }
                case "settle" -> {
                    audit(900, 199, 50, false);
                    h.assertTrue(!laundry.wash(FEED), "Restart bypassed shortage");
                    laundry.collect(1);
                    quote();
                    audit(900, 200, 51, false);
                    h.assertTrue(laundry.wash(FEED), "Wash refused exact capacity");
                    audit(650, 0, 51, true);
                    h.assertTrue(!shower.interval(FEED), "Shower used stale quote");
                }
                case "release" -> {
                    audit(650, 0, 51, true);
                    h.assertTrue(!shower.interval(FEED), "Full return accepted after restart");
                    laundry.collect(79);
                    h.assertTrue(!shower.interval(FEED), "Shower accepted with 79 free");
                    audit(650, 79, 130, true);
                    laundry.collect(1);
                    audit(650, 80, 131, true);
                    h.assertTrue(shower.interval(FEED), "Shower refused exact capacity");
                }
                case "verify" -> audit(550, 0, 131, true);
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            h.assertTrue(!laundry.wash(FEED), "Repeated or short wash");
            if (phase.equals("block")) audit(900, 199, 50, false);
            else {
                h.assertTrue(!shower.interval(FEED), "Full return accepted");
                if (phase.equals("settle")) audit(650, 0, 51, true);
                else audit(550, 0, 131, true);
            }
            LogUtils.getLogger().info("AF_OUTLET_SHARED PASS {} clean={} grey={} collected={}", phase,
                    laundry.tank(FEED).getFluidInTank(0).getAmount(), laundry.tank(RETURN).getFluidInTank(0).getAmount(),
                    laundry.tank(STORE).getFluidInTank(0).getAmount());
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
