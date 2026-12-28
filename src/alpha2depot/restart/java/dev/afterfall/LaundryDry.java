package dev.afterfall;

import static dev.afterfall.LaundryMining.CONTROL;
import static dev.afterfall.LaundryMining.WITNESS;
import static dev.afterfall.LaundryMining.mine;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.fluids.FluidStack;

/** Disposable Survival trial only. Refuse occupied or unreadable Create storage before the break. */
final class LaundryDry {
    static final boolean ENABLED = "true".equals(System.getenv("AF_DRY_BREAK"));
    static final BlockPos MAIN = CONTROL.east(4), REST = CONTROL.east(7);
    private static int refusals;

    static void guard(BlockEvent.BreakEvent event) {
        if (!event.getState().is(WaterRig.state("create:fluid_tank").getBlock())) return;
        if (event.getLevel() instanceof ServerLevel level && empty(level, event.getPos())) return;
        refusals++;
        event.setCanceled(true);
    }

    static boolean empty(ServerLevel level, BlockPos pos) {
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.UP);
        return port != null && port.getTanks() == 1 && port.getTankCapacity(0) > 0
                && port.getFluidInTank(0).isEmpty();
    }

    static void setup(ServerLevel level) {
        for (var p : new BlockPos[]{MAIN, REST}) level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
    }

    private static void refuse(GameTestHelper h, LaundryCut rig, FakePlayer player, int amount) {
        int wear = player.getMainHandItem().getDamageValue();
        int before = refusals;
        for (var p : new BlockPos[]{CONTROL, CONTROL.above()})
            h.assertTrue(!mine(h, player, p) && rig.stock(p, ShelterInlet.pure(amount))
                    && rig.tank(p).getTankCapacity(0) == 16000, "Occupied section broken");
        h.assertTrue(refusals == before + 2 && player.getMainHandItem().getDamageValue() == wear
                && h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(CONTROL).inflate(2)).isEmpty(),
                "Refusal side effects");
    }

    static void drain(GameTestHelper h, LaundryCut rig, BlockPos to, int n) {
        var target = rig.tank(to);
        var source = rig.tank(CONTROL.above());
        var water = ShelterInlet.pure(n);
        h.assertTrue(target.fill(water, SIMULATE) == n && source.drain(water, SIMULATE).getAmount() == n,
                "Insufficient transfer capacity");
        var moved = source.drain(water, EXECUTE);
        h.assertTrue(moved.getAmount() == n && FluidStack.isSameFluidSameComponents(moved, water)
                && target.fill(moved, EXECUTE) == n, "Incomplete transfer");
    }

    static void exercise(GameTestHelper h, LaundryCut rig, FakePlayer player, String phase) {
        if (phase.equals("block")) {
            refuse(h, rig, player, 8500);
            drain(h, rig, MAIN, 8000);
            drain(h, rig, REST, 499);
            refuse(h, rig, player, 1);
        } else if (phase.equals("release")) {
            check(h, rig, true);
            refuse(h, rig, player, 1);
            drain(h, rig, REST, 1);
            h.assertTrue(rig.tank(CONTROL).getFluidInTank(0).isEmpty()
                    && rig.tank(CONTROL.above()).getFluidInTank(0).isEmpty(), "Not completely drained");
            int wear = player.getMainHandItem().getDamageValue();
            LaundryMining.harvest(h, rig, player, 0);
            h.assertTrue(player.getMainHandItem().getDamageValue() == wear + 1, "Wrong tool cost");
        } else h.assertTrue(phase.equals("verify"), "Wrong boot");
    }

    static void check(GameTestHelper h, LaundryCut rig, boolean pending) {
        var level = h.getLevel();
        var stored = ((BarrelBlockEntity) level.getBlockEntity(WITNESS)).getItem(0);
        h.assertTrue(rig.stock(MAIN, ShelterInlet.pure(8000)) && rig.stock(REST, ShelterInlet.pure(pending ? 499 : 500)),
                "Transferred stock changed");
        if (pending) {
            h.assertTrue(stored.isEmpty() && rig.stock(CONTROL, ShelterInlet.pure(1))
                    && rig.stock(CONTROL.above(), ShelterInlet.pure(1)), "Lost last millibucket");
        } else {
            h.assertTrue(level.isEmptyBlock(CONTROL) && rig.tank(CONTROL.above()).getTankCapacity(0) == 8000
                    && rig.tank(CONTROL.above()).getFluidInTank(0).isEmpty()
                    && ItemStack.matches(stored, new ItemStack(WaterRig.state("create:fluid_tank").getBlock())),
                    "Unexpected salvage");
        }
        h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(CONTROL).inflate(2)).isEmpty(), "Extra drop");
    }
}
