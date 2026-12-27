package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** Use real tank and spout ports to interrupt a conversion. No timer or inventory edits on reload. */
final class SpoutInterruption {
    static void schedule(net.minecraft.gametest.framework.GameTestHelper h, String phase) {
        // Install every observation before the runner starts iterating its callback map.
        var handles = new DepotRestartGameTest.Ports[1];
        h.runAtTickTime(20, () -> {
            var ports = DepotRestartGameTest.ports(h);
            handles[0] = ports;
            if (AutoCollection.ENABLED) AutoCollection.check(ports, !phase.equals("confirm"));
            if (phase.equals("interrupt")) {
                h.assertTrue(ports.source().fill(ShelterInlet.pure(250), EXECUTE) == 250, "Initial stock");
                h.assertTrue(ItemHandlerHelper.insertItem(ports.items(), new ItemStack(Items.GLASS_BOTTLE, 2),
                        false).isEmpty(), "Initial glass");
                ports.audit(2, 0, 0, 250, 0, 2, 250);
                h.assertTrue(ports.send(), "First dose");
            } else if (phase.equals("resume")) {
                stalled(ports);
            } else {
                delivered(ports);
            }
        });
        switch (phase) {
            case "interrupt" -> {
                boolean[] interrupted = {false};
                for (int tick = 21; tick < 90; tick++) {
                    h.runAtTickTime(tick, () -> {
                        var ports = handles[0];
                        if (interrupted[0]) return;
                        int remaining = processingTicks(ports);
                        if (remaining <= 5 || remaining >= 20) return;
                        ports.audit(2, 0, 0, 0, 250, 2, 250);
                        h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(ports.source(), ports.spout(),
                                125, true), ShelterInlet.pure(125)), "Unable to interrupt active fill");
                        interrupted[0] = true;
                        stalled(ports);
                        LogUtils.getLogger().info("AF_SHORTAGE interrupted remainingTicks={}", remaining);
                    });
                }
                h.runAtTickTime(120, () -> {
                    var ports = handles[0];
                    h.assertTrue(interrupted[0], "Did not observe active processing");
                    stalled(ports);
                    DepotRestartGameTest.finish(h, phase);
                });
            }
            case "resume" -> {
                if (PumpRecovery.ENABLED) {
                    new PumpRecovery().schedule(h, handles);
                    return;
                }
                h.runAtTickTime(120, () -> {
                    var ports = handles[0];
                    stalled(ports);
                    var preview = FluidUtil.tryFluidTransfer(ports.spout(), ports.source(), 125, false);
                    h.assertTrue(FluidStack.matches(preview, ShelterInlet.pure(125)), "Top-up preview");
                    stalled(ports);
                    var moved = FluidUtil.tryFluidTransfer(ports.spout(), ports.source(), 125, true);
                    h.assertTrue(FluidStack.matches(moved, preview) && !ports.send(), "Repeated dose");
                    ports.audit(2, 0, 0, 0, 250, 2, 250);
                });
                h.runAtTickTime(220, () -> {
                    var ports = handles[0];
                    ports.audit(1, 1, 0, 0, 0, 2, 250);
                    var result = ports.items().extractItem(1, 1, false);
                    h.assertTrue(WaterRigGameTest.pureBottle(result) && result.getCount() == 1
                            && ItemHandlerHelper.insertItem(ports.barrel(), result, false).isEmpty(),
                            "Missing single export");
                    delivered(ports);
                });
                h.runAtTickTime(320, () -> {
                    var ports = handles[0];
                    delivered(ports);
                    DepotRestartGameTest.finish(h, phase);
                });
            }
            case "confirm" -> {
                h.runAtTickTime(140, () -> {
                    var ports = handles[0];
                    delivered(ports);
                    DepotRestartGameTest.finish(h, phase);
                });
            }
            default -> throw new IllegalStateException("Unknown shortage phase");
        }
    }

    static int processingTicks(DepotRestartGameTest.Ports p) {
        var level = p.h().getLevel();
        var tag = level.getBlockEntity(DepotRestartGameTest.SPOUT).saveWithFullMetadata(level.registryAccess());
        p.h().assertTrue(tag.contains("ProcessingTicks", 3), "Missing spout timer");
        return tag.getInt("ProcessingTicks");
    }

    private static void stalled(DepotRestartGameTest.Ports p) {
        p.audit(2, 0, 0, 125, 125, 2, 250);
        if (PumpRecovery.ENABLED) return;
        p.h().assertTrue(!p.send(), "Meter repeated a partial dose");
        p.audit(2, 0, 0, 125, 125, 2, 250);
    }

    private static void delivered(DepotRestartGameTest.Ports p) {
        if (AutoCollection.ENABLED) AutoCollection.check(p, false);
        if (!PumpRecovery.ENABLED) p.h().assertTrue(!p.send(), "Empty source delivered again");
        p.audit(1, 0, 1, 0, 0, 2, 250);
    }
}
