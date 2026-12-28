package dev.afterfall;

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
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Controlled upper-member removal below surviving capacity. No automatic reservation reassignment. */
final class LaundryReform {
    static final boolean ENABLED = "true".equals(System.getenv("AF_REFORM"));
    private static final String MEMBER = "ReservedUpperTank";
    private static final BlockPos TOP = LaundryPort.FEED.above();

    static BlockEntity upper(LaundryPort port) {
        if (!ENABLED || port.entity == null || !LaundryTower.base(port.entity.getBlockPos()).equals(LaundryPort.FEED))
            return null;
        var chunk = port.world.getChunkSource().getChunkNow(TOP.getX() >> 4, TOP.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockEntity(TOP);
    }

    static boolean matches(LaundryPort feed) {
        var member = upper(feed);
        if (member == null || !feed.present() || member.isRemoved()) return false;
        var record = feed.world.getBlockEntity(LaundryPort.FEED.below());
        return record != null && record.getPersistentData().hasUUID(MEMBER)
                && member.getPersistentData().hasUUID(MEMBER)
                && record.getPersistentData().getUUID(MEMBER).equals(member.getPersistentData().getUUID(MEMBER));
    }

    private static void stale(GameTestHelper h, List<LaundryPort> cached, int expected) {
        int count = 0;
        for (var p : cached) {
            if (!LaundryTower.base(p.entity.getBlockPos()).equals(LaundryPort.FEED)) continue;
            count++;
            h.assertTrue(!p.present() && p.getTankCapacity(0) == 0 && p.getFluidInTank(0).isEmpty(),
                    "Stale topology visible");
            for (var mode : FluidAction.values())
                h.assertTrue(p.drain(1, mode).isEmpty() && p.drain(ShelterInlet.pure(1), mode).isEmpty()
                        && p.fill(ShelterInlet.pure(1), mode) == 0, "Stale transfer");
        }
        h.assertTrue(count == expected, "Wrong stale handle count");
    }

    private static List<LaundryPort> split(GameTestHelper h, LaundryCut rig) {
        var ports = new ArrayList<LaundryPort>();
        for (var side : new Direction[]{null, Direction.UP, Direction.DOWN, Direction.NORTH,
                Direction.SOUTH, Direction.WEST, Direction.EAST}) {
            h.assertTrue(h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, TOP, side) == null,
                    "Removed upper port");
            ports.add((LaundryPort) h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, rig.feed, side));
        }
        LaundryPort.probe(h, ports, true);
        h.assertTrue(rig.tank(rig.feed).getTankCapacity(0) == 8000, "Survivor capacity");
        return ports;
    }

    private static void held(GameTestHelper h, LaundryCut rig) {
        var feed = (LaundryPort) rig.tank(rig.feed);
        h.assertTrue(feed.token(rig.order(false)) && !matches(feed) && !LaundryPort.owner(rig),
                "Stale order inherited");
        h.assertTrue(rig.stock(rig.outlet.above(), rig.marked("GREY", 300)), "Return split");
        rig.audit(0, false);
    }

    private static void rebuilt(GameTestHelper h, LaundryCut rig) {
        var member = h.getLevel().getBlockEntity(TOP);
        h.assertTrue(member.getPersistentData().hasUUID(MEMBER)
                && h.getLevel().getBlockEntity(rig.feed.below()).getPersistentData().hasUUID(MEMBER),
                "Missing member or reservation identity");
        h.assertTrue(rig.stock(TOP, ShelterInlet.pure(500)) && rig.tank(TOP).getTankCapacity(0) == 16000
                && rig.tank(rig.feed).getTankCapacity(0) == 16000, "Shared storage not restored");
        LaundryPort.probe(h, LaundryPort.ports(h), true);
        held(h, rig);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        var cached = new ArrayList<LaundryPort>();
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) for (var p : new BlockPos[]{rig.feed, rig.outlet}) {
            level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    var id = UUID.randomUUID();
                    for (var pos : new BlockPos[]{TOP, rig.feed.below()}) {
                        var entity = level.getBlockEntity(pos);
                        entity.getPersistentData().putUUID(MEMBER, id);
                        entity.setChanged();
                    }
                    for (var p : new BlockPos[]{rig.feed, rig.outlet})
                        LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                    rig.reserve();
                    cached.addAll(LaundryPort.ports(h));
                    LaundryPort.probe(h, cached, false);
                    for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                    h.assertTrue(matches((LaundryPort) rig.tank(rig.feed))
                            && rig.tank(TOP).getTankCapacity(0) == 16000
                            && rig.stock(TOP, ShelterInlet.pure(500)), "Initial assembly");
                    level.setBlockAndUpdate(TOP, Blocks.AIR.defaultBlockState());
                    stale(h, cached, 14);
                    held(h, rig);
                }
                case "release" -> {
                    cached.addAll(split(h, rig));
                    held(h, rig);
                    level.setBlockAndUpdate(TOP, WaterRig.state("create:fluid_tank"));
                    stale(h, cached, 7);
                    h.assertTrue(!LaundryPort.owner(rig), "Unidentified member admitted");
                    var fresh = level.getBlockEntity(TOP);
                    fresh.getPersistentData().putUUID(MEMBER, UUID.randomUUID());
                    fresh.setChanged();
                }
                case "verify" -> rebuilt(h, rig);
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            if (seed) {
                stale(h, cached, 14);
                split(h, rig);
                held(h, rig);
            } else {
                if (phase.equals("release")) stale(h, cached, 7);
                rebuilt(h, rig);
            }
            LogUtils.getLogger().info("AF_REFORM PASS {} capacity={} clean=500 grey=300 held=1 washes=0",
                    phase, seed ? 8000 : 16000);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
