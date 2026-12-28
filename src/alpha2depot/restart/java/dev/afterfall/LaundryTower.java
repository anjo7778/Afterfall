package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.fluids.FluidStack;

/** Two fixed vertical Create tank pairs in an isolated world. Count each shared volume once. */
final class LaundryTower {
    static final boolean ENABLED = "true".equals(System.getenv("AF_WASH_TOWER"));

    static boolean upper(BlockPos p) {
        return ENABLED && (p.equals(LaundryPort.FEED.above()) || p.equals(LaundryPort.RETURN.above()));
    }

    static BlockPos base(BlockPos p) { return upper(p) ? p.below() : p; }

    private static void shared(GameTestHelper h, LaundryCut rig, BlockPos base, FluidStack expected) {
        for (var pos : new BlockPos[]{base, base.above()})
            h.assertTrue(rig.tank(pos).getTankCapacity(0) == 16000 && rig.stock(pos, expected),
                    "Missing shared tank " + pos + " capacity=" + rig.tank(pos).getTankCapacity(0)
                    + " amount=" + rig.tank(pos).getFluidInTank(0).getAmount());
    }

    private static void transfer(GameTestHelper h, LaundryCut rig, BlockPos base, boolean clean) {
        var extra = clean ? ShelterInlet.pure(8000) : rig.marked("GREY", 8000);
        rig.fill(base.above(), extra);
        shared(h, rig, base, clean ? ShelterInlet.pure(8500) : rig.marked("GREY", 8300));
        var out = rig.tank(base).drain(8000, EXECUTE);
        h.assertTrue(out.getAmount() == 8000 && FluidStack.isSameFluidSameComponents(out, extra),
                "Cross-section drain");
        rig.fill(base.north(4), out);
    }

    private static void audit(GameTestHelper h, LaundryCut rig, boolean done) {
        shared(h, rig, rig.feed, ShelterInlet.pure(done ? 250 : 500));
        shared(h, rig, rig.outlet, rig.marked("GREY", done ? 500 : 300));
        h.assertTrue(rig.stock(rig.feed.north(4), ShelterInlet.pure(8000))
                && rig.stock(rig.outlet.north(4), rig.marked("GREY", 8000)), "Witness mismatch");
        rig.audit(done ? 7 : 0, done);
        LaundryPort.probe(h, LaundryPort.ports(h), true);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) for (var p : new BlockPos[]{rig.feed, rig.outlet}) {
            level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
            level.setBlockAndUpdate(p.north(4), WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            var cached = LaundryPort.ports(h);
            if (seed) {
                for (var p : new BlockPos[]{rig.feed, rig.outlet})
                    LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                rig.reserve();
                transfer(h, rig, rig.feed, true);
                transfer(h, rig, rig.outlet, false);
                LaundryPort.probe(h, cached, false);
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
            }
            LaundryPort.probe(h, cached, true);
            audit(h, rig, phase.equals("verify"));
            if (phase.equals("release")) h.assertTrue(LaundryPort.owner(rig), "Owner denied");
            if (!seed) h.assertTrue(!LaundryPort.owner(rig), "Duplicate work");
            LaundryPort.probe(h, cached, true);
        });
        h.runAtTickTime(940, () -> {
            audit(h, rig, !seed);
            LogUtils.getLogger().info("AF_WASH_TOWER PASS {} ports=28 clean={} grey={} washes={}",
                    phase, seed ? 8500 : 8250, seed ? 8300 : 8500, seed ? 0 : 1);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
