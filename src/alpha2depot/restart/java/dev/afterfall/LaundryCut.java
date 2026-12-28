package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One exclusive, pre-reserved wash per lane. The durable order lives with the garment.
 * The injected save mask is only used by the oracle, never for reconciliation. */
final class LaundryCut {
    private final GameTestHelper h;
    private final int lane;
    private final BlockPos feed, bin, outlet;

    LaundryCut(GameTestHelper h, int lane) {
        this.h = h;
        this.lane = lane;
        bin = new BlockPos(280 + 48 * (lane % 3), 82, 8 + 16 * (lane / 3));
        feed = bin.west(16);
        outlet = bin.east(16);
    }

    private IFluidHandler tank(BlockPos p) {
        var port = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, p, Direction.UP);
        h.assertTrue(port != null && port.getTanks() == 1, "Missing tank");
        return port;
    }

    private BarrelBlockEntity barrel() {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(bin);
    }

    private FluidStack marked(String stage, int amount) {
        var stack = ShelterInlet.pure(amount);
        var tag = new CompoundTag();
        tag.putString("afterfall_trial_stage", stage);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private ItemStack order(boolean done) {
        var paper = new ItemStack(Items.PAPER);
        paper.set(DataComponents.CUSTOM_NAME, Component.literal("Wash-" + lane + (done ? "-done" : "-reserved")));
        return paper;
    }

    private ItemStack tunic(boolean dyed) {
        var item = new ItemStack(Items.LEATHER_CHESTPLATE);
        item.set(DataComponents.CUSTOM_NAME, Component.literal("Witness-" + lane));
        item.setDamageValue(7);
        if (dyed) item.set(DataComponents.DYED_COLOR, new DyedItemColor(0x503080, true));
        return item;
    }

    private boolean stock(BlockPos p, FluidStack expected) {
        var actual = tank(p).getFluidInTank(0);
        return actual.getAmount() == expected.getAmount() && FluidStack.isSameFluidSameComponents(actual, expected);
    }

    private void fill(BlockPos p, FluidStack water) {
        int amount = water.getAmount();
        h.assertTrue(tank(p).fill(water, EXECUTE) == amount, "Short transfer");
    }

    private void open(boolean seed) {
        var level = h.getLevel();
        for (var p : new BlockPos[]{feed, bin, outlet}) {
            level.setChunkForced(p.getX() >> 4, p.getZ() >> 4, true);
            level.getChunkAt(p);
            if (seed) {
                h.assertTrue(level.isEmptyBlock(p), "Occupied");
                level.setBlockAndUpdate(p, p.equals(bin) ? Blocks.BARREL.defaultBlockState()
                        : WaterRig.state("create:fluid_tank"));
            }
        }
    }

    private void reserve() {
        fill(feed, ShelterInlet.pure(500));
        fill(outlet, marked("GREY", 300));
        barrel().setItem(0, tunic(true));
        barrel().setItem(1, order(false));
        barrel().setItem(2, new ItemStack(Items.STRING, 13));
        barrel().setChanged();
    }

    private boolean reconcile() {
        var b = barrel();
        if (!ItemStack.matches(b.getItem(1), order(false))) return false;
        boolean draw = stock(feed, ShelterInlet.pure(500));
        boolean collect = stock(outlet, marked("GREY", 300));
        boolean wash = ItemStack.matches(b.getItem(0), tunic(true));
        if ((!draw && !stock(feed, ShelterInlet.pure(250)))
                || (!collect && !stock(outlet, marked("GREY", 500)))
                || (!wash && !ItemStack.matches(b.getItem(0), tunic(false)))
                || (draw && tank(feed).drain(ShelterInlet.pure(250), SIMULATE).getAmount() != 250)
                || (collect && tank(outlet).fill(marked("GREY", 200), SIMULATE) != 200)) return false;
        if (draw) {
            var taken = tank(feed).drain(ShelterInlet.pure(250), EXECUTE);
            h.assertTrue(taken.getAmount() == 250 && FluidStack.isSameFluidSameComponents(taken,
                    ShelterInlet.pure(250)), "Wrong debit");
        }
        if (collect) fill(outlet, marked("GREY", 200));
        if (wash) {
            b.getItem(0).remove(DataComponents.DYED_COLOR);
            b.setChanged();
        }
        return draw || collect || wash;
    }

    private void audit(int mask, boolean done) {
        h.assertTrue(stock(feed, ShelterInlet.pure((mask & 1) == 0 ? 500 : 250)), "Feed " + lane);
        h.assertTrue(stock(outlet, marked(lane == 8 ? "MEDICAL" : "GREY", (mask & 2) == 0 ? 300 : 500)),
                "Return " + lane);
        var b = barrel();
        for (int i = 0; i < b.getContainerSize(); i++) {
            var expected = switch (i) {
                case 0 -> tunic((mask & 4) == 0);
                case 1 -> order(done);
                case 2 -> new ItemStack(Items.STRING, 13);
                default -> ItemStack.EMPTY;
            };
            h.assertTrue(ItemStack.matches(b.getItem(i), expected), "Slot " + i + " lane " + lane);
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(bin).inflate(5)).isEmpty(), "Item spill");
    }

    private void interrupt() {
        if (lane == 8) {
            h.assertTrue(tank(outlet).drain(300, EXECUTE).getAmount() == 300, "Conflict setup");
            fill(outlet, marked("MEDICAL", 300));
            h.assertTrue(!reconcile(), "Contamination");
            audit(0, false);
            return;
        }
        h.assertTrue(reconcile(), "Initial wash");
        audit(7, false);
        var level = h.getLevel();
        if ((lane & 1) == 0) level.getChunkAt(feed).setUnsaved(false);
        if ((lane & 2) == 0) level.getChunkAt(outlet).setUnsaved(false);
        if ((lane & 4) == 0) level.getChunkAt(bin).setUnsaved(false);
    }

    private static void flush(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer().saveEverything(true, true, true), "Save failed");
    }

    static void run(GameTestHelper h, String phase) {
        h.assertTrue("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")), "Hosted only");
        var lanes = new LaundryCut[9];
        for (int i = 0; i < lanes.length; i++) {
            lanes[i] = new LaundryCut(h, i);
            lanes[i].open(phase.equals("block"));
        }
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    for (var l : lanes) l.reserve();
                    flush(h);
                    for (var l : lanes) l.interrupt();
                    flush(h);
                    System.err.println("AF_WASH_CUT saved masks=0..7 conflict=medical exit=86");
                    System.err.flush();
                    Runtime.getRuntime().halt(86);
                }
                case "release" -> {
                    for (var l : lanes) {
                        l.audit(l.lane & 7, false);
                        h.assertTrue(l.reconcile() == (l.lane < 7), "Repair " + l.lane);
                        h.assertTrue(!l.reconcile(), "Replay before acknowledgement");
                        l.audit(l.lane == 8 ? 0 : 7, false);
                    }
                    flush(h);
                    for (var l : lanes) if (l.lane != 8) {
                        l.barrel().setItem(1, l.order(true));
                        l.barrel().setChanged();
                    }
                }
                case "verify" -> { }
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            for (var l : lanes) {
                l.audit(l.lane == 8 ? 0 : 7, l.lane != 8);
                h.assertTrue(!l.reconcile(), "Late replay");
                l.audit(l.lane == 8 ? 0 : 7, l.lane != 8);
            }
            int draw = 0, grey = 0;
            for (var l : lanes) {
                draw += 500 - l.tank(l.feed).getFluidInTank(0).getAmount();
                if (l.lane != 8) grey += l.tank(l.outlet).getFluidInTank(0).getAmount() - 300;
            }
            h.assertTrue(draw == 2000 && grey == 1600 && draw - grey == 400, "Water budget");
            LogUtils.getLogger().info("AF_WASH_CUT PASS {} washes=8 draw={} grey={} loss={} held=1",
                    phase, draw, grey, draw - grey);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
