package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

@GameTestHolder("afterfall_restart")
public final class DepotRestartGameTest {
    // Outside the disposable structure, within one isolated chunk.
    private static final BlockPos DEPOT = new BlockPos(264, 72, 8);
    static final BlockPos SPOUT = DEPOT.above(2);
    private static final BlockPos TANK = PumpRecovery.ENABLED ? DEPOT.above(4) : DEPOT.west(3);
    private static final BlockPos BARREL = AutoCollection.ENABLED ? DEPOT.below(2) : DEPOT.east(3);

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1000)
    public static void blockedSave(GameTestHelper h) {
        var level = h.getLevel();
        String phase = System.getProperty("afterfall.depotBoot");
        h.assertTrue(level.getServer() instanceof GameTestServer && "true".equals(System.getenv("AF_DEPOT_METERED")),
                "Requires isolated metered check");
        level.setChunkForced(DEPOT.getX() >> 4, DEPOT.getZ() >> 4, true);
        level.getChunkAt(DEPOT);
        if ("true".equals(System.getenv("AF_WASH_PORT"))) {
            LaundryPort.run(h, phase);
            return;
        }
        if ("true".equals(System.getenv("AF_WASH_RACE"))) {
            LaundryRace.run(h, phase);
            return;
        }
        if ("true".equals(System.getenv("AF_WASH_CUT"))) {
            LaundryCut.run(h, phase);
            return;
        }
        if ("true".equals(System.getenv("AF_RESIDUAL_SPLIT"))) {
            ResidualSplit.run(h, phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SHARED_RECOVERY"))) {
            new SharedRecovery(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_OUTLET_SHARED"))) {
            new SharedOutlet(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SHARED_WATER"))) {
            new SharedWater(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SHOWER"))) {
            new ShowerMeter(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_LAUNDRY"))) {
            new LaundryReturn(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SEALED_TRANSFER"))) {
            new SealedTransfer(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_RECLAIM_BUCKETS"))) {
            new ReclamationBuckets(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_RECLAIM_BOTTLES"))) {
            new ReclamationSpouts(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_RECLAMATION"))) {
            new ReclamationTanks(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_OUTLET_UNLOAD"))) {
            new OutletUnload(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_DUCT_DIRECTION"))) {
            new DuctDirection(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_DUCT_FAULT"))) {
            new DuctFault(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_ARM_QUEUE"))) {
            new QueuedArm(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_ARM_TRANSFER"))) {
            new ArmTransfer(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SATURATED_SALVAGE"))) {
            new SaturatedSalvage(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SIDE_SALVAGE"))) {
            new SideSalvage(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_RECYCLING_LINE"))) {
            new RecyclingLine(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_SATURATED_ASSEMBLY"))) {
            new SaturatedAssembly(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_HOPPER_ASSEMBLY"))) {
            new HopperAssembly(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_CONTENDED_ASSEMBLY"))) {
            new ContendedAssembly(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_RESERVED_ASSEMBLY"))) {
            new ReservedAssembly(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_FULL_ASSEMBLY"))) {
            new FullAssembly(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_MATERIAL"))) {
            new MaterialStarvation(h).run(phase);
            return;
        }
        if ("true".equals(System.getenv("AF_PRESS_RESTART"))) {
            PressRestart.schedule(h, phase);
            return;
        }
        if ("true".equals(System.getenv("AF_BRANCH_ISOLATION"))) {
            new BranchIsolation(h).run(phase);
            return;
        }
        if ("block".equals(phase) || "interrupt".equals(phase)) {
            for (var side : Direction.Plane.HORIZONTAL) {
                for (int y = 0; y <= 2; y++)
                    level.setBlockAndUpdate(DEPOT.relative(side).above(y), Blocks.GLASS.defaultBlockState());
            }
            level.setBlockAndUpdate(DEPOT.below(), Blocks.GLASS.defaultBlockState());
            level.setBlockAndUpdate(DEPOT, WaterRig.state("create:depot"));
            level.setBlockAndUpdate(SPOUT, WaterRig.state("create:spout"));
            level.setBlockAndUpdate(TANK, WaterRig.state("create:fluid_tank"));
            level.setBlockAndUpdate(BARREL, Blocks.BARREL.defaultBlockState());
            if (PumpRecovery.ENABLED) PumpRecovery.install(level, DEPOT);
            if (AutoCollection.ENABLED) AutoCollection.install(level);
        }
        if (SharedFeed.ENABLED) {
            new SharedFeed(h).schedule(phase);
            return;
        }
        if (FullBarrel.ENABLED) {
            new FullBarrel(h).schedule(phase);
            return;
        }
        if ("interrupt".equals(phase) || "resume".equals(phase) || "confirm".equals(phase)) {
            SpoutInterruption.schedule(h, phase);
            return;
        }
        h.runAtTickTime(20, () -> {
            var ports = ports(h);
            switch (phase) {
                case "block" -> {
                    h.assertTrue(ports.source.fill(ShelterInlet.pure(2250), EXECUTE) == 2250, "Tank rejected stock");
                    h.assertTrue(ItemHandlerHelper.insertItem(ports.items, new ItemStack(Items.GLASS_BOTTLE, 10),
                            false).isEmpty(), "Depot rejected stock");
                    for (int i = 0; i < 8; i++) {
                        int count = i;
                        h.runAtTickTime(40 + 80 * i, () -> {
                            ports.check(10 - count, count, 0, 2250 - 250 * count, 0);
                            h.assertTrue(ports.send(), "Dose rejected before full");
                        });
                    }
                    h.runAtTickTime(700, ports::blocked);
                    h.runAtTickTime(800, () -> {
                        ports.blocked();
                        finish(h, phase);
                    });
                }
                case "release" -> {
                    ports.blocked();
                    h.runAtTickTime(120, () -> {
                        ports.blocked();
                        int slot = 1;
                        var preview = ports.items.extractItem(slot, 1, true);
                        h.assertTrue(WaterRigGameTest.pureBottle(preview)
                                && ItemHandlerHelper.insertItem(ports.barrel, preview.copy(), true).isEmpty(),
                                "Cannot export one Pure bottle");
                        ports.blocked();
                        var exported = ports.items.extractItem(slot, 1, false);
                        h.assertTrue(ItemHandlerHelper.insertItem(ports.barrel, exported, false).isEmpty(),
                                "Barrel rejected export");
                        ports.check(2, 7, 1, 250, 0);
                        h.assertTrue(ports.send() && !ports.send(), "Expected exactly one refill");
                        ports.check(2, 7, 1, 0, 250);
                    });
                    h.runAtTickTime(240, () -> {
                        ports.settled();
                        finish(h, phase);
                    });
                }
                case "verify" -> {
                    ports.settled();
                    h.runAtTickTime(140, () -> {
                        ports.settled();
                        finish(h, phase);
                    });
                }
                default -> throw new IllegalStateException("Unknown boot");
            }
        });
    }

    static Ports ports(GameTestHelper h) {
        var level = h.getLevel();
        var ports = new Ports(h, level.getCapability(Capabilities.ItemHandler.BLOCK, DEPOT, Direction.UP),
                level.getCapability(Capabilities.ItemHandler.BLOCK, BARREL, Direction.UP),
                level.getCapability(Capabilities.FluidHandler.BLOCK, TANK, Direction.DOWN),
                level.getCapability(Capabilities.FluidHandler.BLOCK, SPOUT, Direction.UP));
        h.assertTrue(ports.items != null && ports.items.getSlots() == 9 && ports.barrel != null
                && ports.source != null && ports.spout != null, "Missing persisted equipment");
        return ports;
    }

    static void finish(GameTestHelper h, String phase) {
        var level = h.getLevel();
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_DEPOT_RESTART PASS {}", phase);
        h.succeed();
    }

    record Ports(GameTestHelper h, IItemHandler items, IItemHandler barrel,
                         IFluidHandler source, IFluidHandler spout) {
        boolean send() {
            return BlockedDepotGameTest.sendDose(h, items, source, spout);
        }

        void blocked() {
            check(2, 8, 0, 250, 0);
            h.assertTrue(!send(), "Spill while blocked");
            check(2, 8, 0, 250, 0);
        }

        void settled() {
            check(1, 8, 1, 0, 0);
            h.assertTrue(!send(), "Unexpected retry");
            check(1, 8, 1, 0, 0);
        }

        int count(IItemHandler handler, int start) {
            int total = 0;
            for (int i = start; i < handler.getSlots(); i++) {
                var item = handler.getStackInSlot(i);
                if (item.isEmpty()) continue;
                h.assertTrue(item.getCount() == 1 && WaterRigGameTest.pureBottle(item), "Wrong bottle or grade");
                total++;
            }
            return total;
        }

        void check(int glass, int buffered, int exported, int reserve, int dose) {
            audit(glass, buffered, exported, reserve, dose, 10, 2250);
        }

        void audit(int glass, int buffered, int exported, int reserve, int dose, int containers, int water) {
            var held = items.getStackInSlot(0);
            var drops = h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(DEPOT).inflate(6));
            h.assertTrue(held.is(Items.GLASS_BOTTLE) && held.getCount() == glass
                    && count(items, 1) == buffered && count(barrel, 0) == exported
                    && drops.isEmpty(), "Changed inventory or dropped bottle");
            h.assertTrue(FluidStack.matches(source.getFluidInTank(0), ShelterInlet.pure(reserve))
                    && FluidStack.matches(spout.getFluidInTank(0), ShelterInlet.pure(dose))
                    && glass + buffered + exported == containers && 250 * (buffered + exported) + reserve + dose == water,
                    "Water grade or volume changed");
            LogUtils.getLogger().info("AF_DEPOT_STOCK glass={} buffered={} exported={} tank={} spout={} drops=0",
                    glass, buffered, exported, reserve, dose);
        }
    }
}
