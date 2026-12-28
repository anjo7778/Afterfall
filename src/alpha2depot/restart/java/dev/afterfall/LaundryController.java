package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Controlled retirement only. Drain the whole tower before removing its controller. */
final class LaundryController {
    static final boolean ENABLED = "true".equals(System.getenv("AF_CONTROLLER"));
    static final BlockPos BASE = LaundryPort.FEED, TOP = BASE.above();
    static final BlockPos BUFFER = BASE.north(4), EXTRA = BASE.south(4);
    static final String ID = "ReservedLowerTank";

    static boolean reserve(BlockPos p) { return ENABLED && (BUFFER.equals(p) || EXTRA.equals(p)); }

    static BlockEntity lower(LaundryPort port) {
        if (!ENABLED || port.entity == null || !LaundryTower.base(port.entity.getBlockPos()).equals(BASE)) return null;
        var chunk = port.world.getChunkSource().getChunkNow(BASE.getX() >> 4, BASE.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockEntity(BASE);
    }

    static boolean matches(LaundryPort port) {
        var controller = lower(port);
        var record = port.world.getBlockEntity(BASE.below());
        return controller != null && record != null && controller.getPersistentData().hasUUID(ID)
                && record.getPersistentData().hasUUID(ID)
                && controller.getPersistentData().getUUID(ID).equals(record.getPersistentData().getUUID(ID));
    }

    static IFluidHandler raw(LaundryCut rig, BlockPos pos) {
        return ((LaundryPort) rig.tank(pos)).original;
    }

    static boolean transfer(LaundryCut rig, BlockPos from, BlockPos to, int amount) {
        var src = raw(rig, from);
        var dst = raw(rig, to);
        if (src.drain(ShelterInlet.pure(amount), SIMULATE).getAmount() != amount
                || dst.fill(ShelterInlet.pure(amount), SIMULATE) != amount) return false;
        var moved = src.drain(ShelterInlet.pure(amount), EXECUTE);
        if (moved.getAmount() != amount || !FluidStack.isSameFluidSameComponents(moved, ShelterInlet.pure(amount))
                || dst.fill(moved, EXECUTE) != amount) throw new IllegalStateException("Incomplete move");
        return true;
    }

    private static boolean evacuate(LaundryCut rig, boolean secondTank) {
        var source = raw(rig, BASE);
        if (!rig.stock(BASE, ShelterInlet.pure(8500))
                || source.drain(ShelterInlet.pure(8500), SIMULATE).getAmount() != 8500
                || raw(rig, BUFFER).fill(ShelterInlet.pure(8000), SIMULATE) != 8000
                || !secondTank || raw(rig, EXTRA).fill(ShelterInlet.pure(500), SIMULATE) != 500) return false;
        return transfer(rig, BASE, EXTRA, 500) && transfer(rig, BASE, BUFFER, 8000);
    }

    static List<LaundryPort> ports(GameTestHelper h, BlockPos pos) {
        var result = new ArrayList<LaundryPort>();
        for (var side : new Direction[]{null, Direction.UP, Direction.DOWN, Direction.NORTH,
                Direction.SOUTH, Direction.WEST, Direction.EAST}) {
            var port = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, side);
            h.assertTrue(port instanceof LaundryPort, "Missing guard");
            result.add((LaundryPort) port);
        }
        return result;
    }

    private static void audit(GameTestHelper h, LaundryCut rig, boolean split) {
        h.assertTrue(rig.stock(TOP, ShelterInlet.pure(split ? 8000 : 8500))
                && rig.tank(TOP).getTankCapacity(0) == (split ? 8000 : 16000), "Upper balance");
        h.assertTrue(rig.tank(BUFFER).getFluidInTank(0).isEmpty()
                && (split ? rig.stock(EXTRA, ShelterInlet.pure(500)) : rig.tank(EXTRA).getFluidInTank(0).isEmpty()),
                "Overflow balance");
        h.assertTrue(rig.stock(rig.outlet, rig.marked("GREY", 300))
                && rig.stock(rig.outlet.above(), rig.marked("GREY", 300)), "Return balance");
        h.assertTrue(((LaundryPort) rig.tank(TOP)).token(rig.order(false))
                && h.getLevel().getBlockEntity(BASE.below()).getPersistentData().hasUUID(ID), "Lost hold");
        rig.inventory(0, false);
        LaundryPort.probe(h, ports(h, TOP), true);
        for (var pos : new BlockPos[]{EXTRA, BUFFER}) for (var p : ports(h, pos))
            for (var mode : IFluidHandler.FluidAction.values())
                h.assertTrue(p.drain(1, mode).isEmpty() && p.fill(ShelterInlet.pure(1), mode) == 0, "Buffer leak");
        if (split) {
            h.assertTrue(h.getLevel().isEmptyBlock(BASE) && !transfer(rig, EXTRA, TOP, 500), "Overflow admitted");
        } else {
            h.assertTrue(rig.stock(BASE, ShelterInlet.pure(8500)) && !LaundryPort.owner(rig), "Inherited order");
            LaundryPort.probe(h, LaundryPort.ports(h), true);
        }
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        var cached = new ArrayList<LaundryPort>();
        boolean seed = phase.equals("block");
        boolean split = seed || phase.equals("settle");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{BASE, rig.outlet}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
            }
            for (var p : new BlockPos[]{BUFFER, EXTRA}) level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    var id = UUID.randomUUID();
                    for (var p : new BlockPos[]{BASE, BASE.below()}) {
                        var be = level.getBlockEntity(p);
                        be.getPersistentData().putUUID(ID, id);
                        be.setChanged();
                    }
                    for (var p : new BlockPos[]{BASE, rig.outlet}) LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                    rig.reserve();
                    rig.fill(TOP, ShelterInlet.pure(8000));
                    cached.addAll(LaundryPort.ports(h));
                    for (var p : new BlockPos[]{BASE, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                    h.assertTrue(matches((LaundryPort) rig.tank(BASE)) && !evacuate(rig, false)
                            && rig.stock(TOP, ShelterInlet.pure(8500)) && rig.tank(BUFFER).getFluidInTank(0).isEmpty()
                            && rig.tank(EXTRA).getFluidInTank(0).isEmpty(), "Unsafe short evacuation");
                    if (LaundryEvacuation.ENABLED) LaundryEvacuation.interrupt(h, rig);
                    h.assertTrue(evacuate(rig, true) && rig.tank(TOP).getFluidInTank(0).isEmpty(), "Evacuation");
                    level.setBlockAndUpdate(BASE, Blocks.AIR.defaultBlockState());
                    LaundryReform.stale(h, cached, 14);
                }
                case "settle" -> {
                    h.assertTrue(LaundryEvacuation.ENABLED, "Expected evacuation");
                    cached.addAll(LaundryPort.ports(h));
                    LaundryEvacuation.resume(h, rig);
                    level.setBlockAndUpdate(BASE, Blocks.AIR.defaultBlockState());
                    LaundryReform.stale(h, cached, 14);
                }
                case "release" -> {
                    audit(h, rig, true);
                    cached.addAll(ports(h, TOP));
                    level.setBlockAndUpdate(BASE, WaterRig.state("create:fluid_tank"));
                    LaundryReform.stale(h, cached, 7);
                    h.assertTrue(!LaundryPort.owner(rig), "Unidentified controller");
                    var fresh = level.getBlockEntity(BASE);
                    fresh.getPersistentData().putUUID(ID, UUID.randomUUID());
                    fresh.setChanged();
                }
                case "verify" -> audit(h, rig, false);
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(240, () -> {
            if (split) h.assertTrue(transfer(rig, BUFFER, TOP, 8000), "Survivor refill");
            if (phase.equals("release") && LaundryEvacuation.ENABLED)
                h.assertTrue(LaundryEvacuation.recover(h, rig), "Missing overflow");
            else if (phase.equals("release")) h.assertTrue(transfer(rig, EXTRA, BASE, 500)
                    && !transfer(rig, EXTRA, BASE, 500), "Overflow recovery");
        });
        h.runAtTickTime(940, () -> {
            if (!cached.isEmpty()) LaundryReform.stale(h, cached, split ? 14 : 7);
            if (LaundryEvacuation.ENABLED) LaundryEvacuation.verify(h, rig, split);
            audit(h, rig, split);
            LogUtils.getLogger().info("AF_CONTROLLER PASS {} shared={} overflow={} grey=300 held=1 washes=0",
                    phase, split ? 8000 : 8500, split ? 500 : 0);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
