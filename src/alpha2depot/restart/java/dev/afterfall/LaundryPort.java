package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import java.util.ArrayList;
import java.util.List;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Disposable fixture only. Fixed positions only. No arbitrary sizing or direct BE access guarantee. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class LaundryPort implements IFluidHandler {
    static final BlockPos FEED = new BlockPos(264, 82, 8), RETURN = FEED.east(32);
    private static final ThreadLocal<Boolean> LOOKUP = new ThreadLocal<>();
    final ServerLevel world;
    final BlockEntity entity;
    final IFluidHandler original;
    private final BlockEntity upperAtLookup, lowerAtLookup;

    private LaundryPort(ServerLevel world, BlockEntity entity, IFluidHandler original) {
        this.world = world;
        this.entity = entity;
        this.original = original;
        upperAtLookup = LaundryReform.upper(this);
        lowerAtLookup = LaundryController.lower(this);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void register(RegisterCapabilitiesEvent event) {
        if (!"true".equals(System.getenv("AF_WASH_PORT"))) return;
        event.registerBlock(Capabilities.FluidHandler.BLOCK, (level, pos, state, be, side) -> {
            if (LOOKUP.get() != null || !(level instanceof ServerLevel server)
                    || (!FEED.equals(pos) && !RETURN.equals(pos) && !LaundryCross.protectedTank(pos)
                    && !LaundryTower.upper(pos) && !LaundryController.reserve(pos))) return null;
            LOOKUP.set(true);
            try {
                var port = server.getCapability(Capabilities.FluidHandler.BLOCK, pos, side);
                return port == null ? null : new LaundryPort(server, be, port);
            } finally {
                LOOKUP.remove();
            }
        }, WaterRig.state("create:fluid_tank").getBlock());
    }

    boolean present() {
        if (entity == null || entity.isRemoved() || entity.getLevel() != world) return false;
        var pos = entity.getBlockPos();
        var chunk = world.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == entity && upperAtLookup == LaundryReform.upper(this)
                && lowerAtLookup == LaundryController.lower(this);
    }

    boolean token(ItemStack expected) {
        return present() && world.getBlockEntity(LaundryTower.base(entity.getBlockPos()).below()) instanceof BarrelBlockEntity b
                && ItemStack.matches(b.getItem(0), expected);
    }

    private boolean open() {
        if (entity == null || LaundryCross.protectedTank(entity.getBlockPos()) || LaundryController.reserve(entity.getBlockPos())) return false;
        return (!LaundrySwap.ENABLED || LaundrySwap.bound(this)) && token(new ItemStack(Items.LIME_DYE));
    }

    @Override public int getTanks() { return original.getTanks(); }
    @Override public int getTankCapacity(int i) { return present() ? original.getTankCapacity(i) : 0; }
    @Override public FluidStack getFluidInTank(int i) {
        return present() ? original.getFluidInTank(i).copy() : FluidStack.EMPTY;
    }
    @Override public boolean isFluidValid(int i, FluidStack f) { return open() && original.isFluidValid(i, f); }
    @Override public int fill(FluidStack f, FluidAction a) { return open() ? original.fill(f, a) : 0; }
    @Override public FluidStack drain(int n, FluidAction a) {
        return open() ? original.drain(n, a) : FluidStack.EMPTY;
    }
    @Override public FluidStack drain(FluidStack f, FluidAction a) {
        return open() ? original.drain(f, a) : FluidStack.EMPTY;
    }

    static void mark(ServerLevel level, BlockPos p, ItemStack token) {
        var b = (BarrelBlockEntity) level.getBlockEntity(p.below());
        b.setItem(0, token);
        b.setChanged();
    }

    static List<LaundryPort> ports(GameTestHelper h) {
        var result = new ArrayList<LaundryPort>();
        var positions = LaundryTower.ENABLED ? new BlockPos[]{FEED, FEED.above(), RETURN, RETURN.above()}
                : new BlockPos[]{FEED, RETURN};
        for (var pos : positions) {
            for (var side : new Direction[]{null, Direction.UP, Direction.DOWN, Direction.NORTH,
                    Direction.SOUTH, Direction.WEST, Direction.EAST}) {
                var port = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, side);
                if (port == null) continue;
                h.assertTrue(port instanceof LaundryPort, "Unmanaged side " + side);
                result.add((LaundryPort) port);
            }
        }
        h.assertTrue(result.size() == positions.length * 7, "Expected seven ports per tank, got " + result.size());
        return result;
    }

    static void probe(GameTestHelper h, List<LaundryPort> ports, boolean denied) {
        for (var p : ports) {
            var sample = p.getFluidInTank(0);
            h.assertTrue(sample.getAmount() >= 200, "No witness");
            sample.setAmount(1);
            h.assertTrue(p.getFluidInTank(0).getAmount() >= 200, "Mutable view");
            for (var action : FluidAction.values()) {
                if (!denied && action == EXECUTE) continue;
                int n = denied ? 0 : 1;
                h.assertTrue(p.fill(sample, action) == n && p.drain(sample, action).getAmount() == n
                        && p.drain(1, action).getAmount() == n, "Port leak " + action);
            }
        }
    }

    static boolean owner(LaundryCut rig) {
        var source = (LaundryPort) rig.tank(FEED);
        var dest = (LaundryPort) rig.tank(RETURN);
        if (LaundryEvacuation.ENABLED || (LaundryController.ENABLED && !LaundryController.matches(source))) return false;
        if (LaundryReform.ENABLED && !LaundryReform.matches(source)) return false;
        if (LaundrySwap.ENABLED && (!LaundrySwap.bound(source) || !LaundrySwap.bound(dest))) return false;
        if (!source.token(rig.order(false)) || !dest.token(rig.order(false))
                || !ItemStack.matches(rig.barrel().getItem(1), rig.order(false))) return false;
        rig.audit(0, false);
        if (source.original.drain(ShelterInlet.pure(250), SIMULATE).getAmount() != 250
                || dest.original.fill(rig.marked("GREY", 200), SIMULATE) != 200) return false;
        if (source.original.drain(ShelterInlet.pure(250), EXECUTE).getAmount() != 250
                || dest.original.fill(rig.marked("GREY", 200), EXECUTE) != 200)
            throw new IllegalStateException("Short owner transfer");
        rig.barrel().getItem(0).remove(net.minecraft.core.component.DataComponents.DYED_COLOR);
        rig.barrel().setItem(1, rig.order(true));
        rig.barrel().setChanged();
        return true;
    }

    static void run(GameTestHelper h, String phase) {
        if (LaundryFence.ENABLED) {
            LaundryFence.run(h, phase);
            return;
        }
        if (LaundryReplay.ENABLED) {
            LaundryReplay.run(h, phase);
            return;
        }
        if (LaundryPair.ENABLED) {
            LaundryPair.run(h, phase);
            return;
        }
        if (LaundryBearing.ENABLED) {
            LaundryBearing.run(h, phase);
            return;
        }
        if (LaundryBinding.ENABLED) {
            LaundryBinding.run(h, phase);
            return;
        }
        if (LaundryLate.ENABLED) {
            LaundryLate.run(h, phase);
            return;
        }
        if (LaundrySelective.ENABLED) {
            LaundrySelective.run(h, phase);
            return;
        }
        if (LaundryDrill.ENABLED) {
            LaundryDrill.run(h, phase);
            return;
        }
        if (LaundryMining.ENABLED) {
            LaundryMining.run(h, phase);
            return;
        }
        if (LaundryController.ENABLED) {
            LaundryController.run(h, phase);
            return;
        }
        if (LaundryReform.ENABLED) {
            LaundryReform.run(h, phase);
            return;
        }
        if (LaundryTower.ENABLED) {
            LaundryTower.run(h, phase);
            return;
        }
        if (LaundrySwap.ENABLED) {
            LaundrySwap.run(h, phase);
            return;
        }
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        var control = rig.bin.north(4);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{FEED, RETURN})
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(control, WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            var cached = ports(h);
            if (seed) {
                for (var p : new BlockPos[]{FEED, RETURN}) mark(level, p, new ItemStack(Items.LIME_DYE));
                rig.reserve();
                probe(h, cached, false);
                for (var p : new BlockPos[]{FEED, RETURN}) mark(level, p, rig.order(false));
            }
            probe(h, cached, true);
            probe(h, ports(h), true);
            rig.audit(phase.equals("verify") ? 7 : 0, phase.equals("verify"));
            if (phase.equals("release")) h.assertTrue(owner(rig), "Owner blocked");
            if (!seed) h.assertTrue(!owner(rig), "Duplicate wash");
            probe(h, cached, true);
            rig.fill(control, ShelterInlet.pure(100));
            h.assertTrue(rig.tank(control).drain(100, EXECUTE).getAmount() == 100, "Unrelated port blocked");
        });
        h.runAtTickTime(940, () -> {
            probe(h, ports(h), true);
            rig.audit(seed ? 0 : 7, !seed);
            h.assertTrue(rig.tank(control).getFluidInTank(0).isEmpty(), "Control balance");
            LogUtils.getLogger().info("AF_WASH_PORT PASS {} guarded=14 washes={}", phase, seed ? 0 : 1);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
