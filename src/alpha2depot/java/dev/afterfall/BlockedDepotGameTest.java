package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

@GameTestHolder("afterfall_depot")
public final class BlockedDepotGameTest {
    private static ItemStack glass(int count) { return new ItemStack(Items.GLASS_BOTTLE,count); }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void rejectedGlass(GameTestHelper h) {
        var level=h.getLevel();
        var p=h.absolutePos(new BlockPos(1,2,1));
        level.setBlockAndUpdate(p,WaterRig.state("create:depot"));
        var items=level.getCapability(Capabilities.ItemHandler.BLOCK,p,Direction.UP);
        h.assertTrue(items!=null && items.getSlots()==9,"missing depot");
        var sender=glass(2);
        for(int i=0;i<2;i++){
            var offer=sender.copyWithCount(1);
            var preview=ItemHandlerHelper.insertItem(items,offer.copy(),true);
            h.assertTrue(preview.getCount()==i && items.getStackInSlot(0).getCount()==i,"preview changed custody");
            var returned=ItemHandlerHelper.insertItem(items,offer,false);
            h.assertTrue(returned.getCount()==i && (i==0 || returned.is(Items.GLASS_BOTTLE)),"wrong return");
            // Retain the rejected unit at the sender. No fluid is supplied in this case.
            sender.shrink(1-returned.getCount());
        }
        var taken=WaterRigGameTest.takeOne(items);
        h.assertTrue(taken.is(Items.GLASS_BOTTLE) && taken.getCount()==1 && sender.getCount()==1
                && WaterRigGameTest.takeOne(items).isEmpty()
                && level.getEntitiesOfClass(ItemEntity.class,new AABB(p).inflate(1)).isEmpty(),"glass lost or copied");
        LogUtils.getLogger().info("AF_DEPOT PASS rejected");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1100)
    public static void ninthHeld(GameTestHelper h) { new Rig(h,9).run(); }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1100)
    public static void ninthBlocked(GameTestHelper h) { new Rig(h,10).run(); }

    private record Count(int empty,int held,int buffered,int dropped,int exported,int remaining) {
        int filled(){return held+buffered+dropped+exported;}
    }

    // One isolated feed. Only the final glass can surrender its held slot to the result.
    static boolean sendDose(GameTestHelper h, IItemHandler items, IFluidHandler source, IFluidHandler fluid) {
        var held=items.getStackInSlot(0);
        if (!held.is(Items.GLASS_BOTTLE) || !fluid.getFluidInTank(0).isEmpty()) return false;
        boolean room=held.getCount()==1;
        for (int i=1;i<items.getSlots();i++) room |= items.getStackInSlot(i).isEmpty();
        if (!room) return false;
        var dose=ShelterInlet.pure(250);
        if (!FluidStack.matches(FluidUtil.tryFluidTransfer(fluid,source,250,false),dose)) return false;
        h.assertTrue(FluidStack.matches(FluidUtil.tryFluidTransfer(fluid,source,250,true),dose),"short dose");
        return true;
    }

    private static final class Rig {
        final GameTestHelper h;
        final int initial;
        final BlockPos depot;
        IItemHandler items;
        IFluidHandler fluid;
        // Keep the unrestricted provider reproducer available without the workflow opt-in.
        final boolean metered = "true".equals(System.getenv("AF_DEPOT_METERED"));
        final FluidTank source = new FluidTank(2250);
        int supplied;
        ItemStack exported=ItemStack.EMPTY;
        Count settled;
        int maxDropped;

        Rig(GameTestHelper h,int initial) {
            this.h=h;
            this.initial=initial;
            var level=h.getLevel();
            depot=h.absolutePos(new BlockPos(1,2,1));
            // Confine loose bottles to this test. No hopper, belt or other outlet.
            for (var side:Direction.Plane.HORIZONTAL)
                for (int y=0;y<=2;y++)
                    level.setBlockAndUpdate(depot.relative(side).above(y),Blocks.GLASS.defaultBlockState());
            level.setBlockAndUpdate(depot.below(),Blocks.GLASS.defaultBlockState());
            level.setBlockAndUpdate(depot,WaterRig.state("create:depot"));
            level.setBlockAndUpdate(depot.above(2),WaterRig.state("create:spout"));
            items=level.getCapability(Capabilities.ItemHandler.BLOCK,depot,Direction.UP);
            fluid=level.getCapability(Capabilities.FluidHandler.BLOCK,depot.above(2),Direction.UP);
            h.assertTrue(items!=null && items.getSlots()==9 && fluid!=null,"missing fixture");
        }

        void bottle(ItemStack s) {
            h.assertTrue(s.getCount()==1 && s.getMaxStackSize()==1 && WaterRigGameTest.pureBottle(s),
                    "expected unstackable Pure water");
        }

        Count census(int tick) {
            int empty=0,held=0,buffered=0,dropped=0;
            for (int i=0;i<items.getSlots();i++) {
                var s=items.getStackInSlot(i);
                if (s.isEmpty()) continue;
                if (s.is(Items.GLASS_BOTTLE)) empty+=s.getCount();
                else {
                    bottle(s);
                    if(i==0) held++; else buffered++;
                }
            }
            for (var e:h.getLevel().getEntitiesOfClass(ItemEntity.class,new AABB(depot).inflate(0.9,1.5,0.9))) {
                var s=e.getItem();
                h.assertTrue(!s.is(Items.GLASS_BOTTLE),"loose empty glass");
                bottle(s);
                dropped+=s.getCount();
            }
            if (!exported.isEmpty()) bottle(exported);
            var water=fluid.getFluidInTank(0);
            int left=water.getAmount();
            if (metered) {
                int reserve=2250-supplied;
                h.assertTrue(source.getFluidAmount()==reserve && (reserve==0
                        || FluidStack.matches(source.getFluid(),ShelterInlet.pure(reserve))), "source changed");
            }
            h.assertTrue(water.isEmpty() || FluidStack.matches(water,ShelterInlet.pure(left)),"grade changed");
            var c=new Count(empty,held,buffered,dropped,exported.getCount(),left);
            maxDropped=Math.max(maxDropped,dropped);
            LogUtils.getLogger().info("AF_DEPOT initial={} tick={} supplied={} {}",initial,tick,supplied,c);
            h.assertTrue(c.empty()+c.filled()==initial && 250*c.filled()+left==supplied,
                    "glass or volume imbalance "+c);
            return c;
        }

        void reloadAfterExport() {
            var level=h.getLevel();
            var registry=level.registryAccess();
            var savedExport=exported.save(registry);
            var spout=depot.above(2);
            var oldDepot=level.getBlockEntity(depot);
            var oldSpout=level.getBlockEntity(spout);
            var depotTag=oldDepot.saveWithFullMetadata(registry);
            var spoutTag=oldSpout.saveWithFullMetadata(registry);
            level.removeBlockEntity(depot);
            level.removeBlockEntity(spout);
            var restoredDepot=net.minecraft.world.level.block.entity.BlockEntity.loadStatic(
                    depot,level.getBlockState(depot),depotTag,registry);
            var restoredSpout=net.minecraft.world.level.block.entity.BlockEntity.loadStatic(
                    spout,level.getBlockState(spout),spoutTag,registry);
            h.assertTrue(restoredDepot!=null && restoredSpout!=null,"inventory reload failed");
            level.setBlockEntity(restoredDepot);
            level.setBlockEntity(restoredSpout);
            h.assertTrue(level.getBlockEntity(depot)==restoredDepot && level.getBlockEntity(spout)==restoredSpout,
                    "stale blocks");
            var prevItems=items;
            var prevFluid=fluid;
            items=level.getCapability(Capabilities.ItemHandler.BLOCK,depot,Direction.UP);
            fluid=level.getCapability(Capabilities.FluidHandler.BLOCK,spout,Direction.UP);
            h.assertTrue(items!=null && items!=prevItems && items.getSlots()==9 && fluid!=null && fluid!=prevFluid,
                    "stale ports");
            exported=ItemStack.parse(registry,savedExport).orElseThrow();
            bottle(exported);
        }

        boolean sendDose() {
            if (!BlockedDepotGameTest.sendDose(h, items, source, fluid)) return false;
            supplied+=250;
            return true;
        }

        void run() {
            if (metered) h.assertTrue(source.fill(ShelterInlet.pure(2250),EXECUTE)==2250,"initial stock");
            h.assertTrue(ItemHandlerHelper.insertItem(items,glass(initial),false).isEmpty(),"glass rejected");
            census(0);
            for(int i=0;i<9;i++) {
                int index=i, tick=20+80*i;
                h.runAtTickTime(tick,()->{
                    var before=census(tick);
                    h.assertTrue(before.filled()==index && before.remaining()==0,"early stall "+before);
                    if (metered) {
                        boolean sent=sendDose();
                        h.assertTrue(sent==(initial==9 || index<8), "wrong feed decision "+before);
                    } else {
                        h.assertTrue(fluid.fill(ShelterInlet.pure(250),EXECUTE)==250,"dose rejected");
                        supplied+=250;
                    }
                });
            }
            h.runAtTickTime(760,()->{
                var before=census(760);
                h.assertTrue(before.buffered()==8 && before.exported()==0,"incorrect buffer "+before);
                if(initial==9) h.assertTrue(before.held()==1 && before.filled()==9,"ninth held "+before);
                else h.assertTrue(before.held()==0 && (before.filled()==8 || before.filled()==9),"blocked "+before);
                if (metered && initial==10) {
                    h.assertTrue(before.empty()==2 && before.filled()==8 && before.remaining()==0
                            && source.getFluidAmount()==250 && !sendDose() && before.equals(census(760)),
                            "blocked retry changed custody");
                    LogUtils.getLogger().info("AF_DEPOT blocked reserve=250 buffered=8 empty=2");
                }
                for(int slot=1;slot<items.getSlots();slot++) {
                    if (items.getStackInSlot(slot).isEmpty()) continue;
                    var preview=items.extractItem(slot,1,true);
                    bottle(preview);
                    h.assertTrue(before.equals(census(760)),"preview mutated output");
                    exported=items.extractItem(slot,1,false);
                    bottle(exported);
                    break;
                }
                var after=census(760);
                h.assertTrue(after.exported()==1 && after.buffered()==7 && after.filled()==before.filled(),
                        "single release mismatch "+after);
                if (metered && initial==10) {
                    h.assertTrue(sendDose() && !sendDose() && source.getFluidAmount()==0,
                            "expected one dose after export");
                    h.assertTrue(census(760).remaining()==250,"dose failed to reach spout");
                }
            });
            h.runAtTickTime(880,()->{
                settled=census(880);
                h.assertTrue(settled.filled()==9 && settled.remaining()==0 && settled.empty()==initial-9,
                        "stalled after unblocking "+settled);
            });
            h.runAtTickTime(980,()->{
                h.assertTrue(settled.equals(census(980)),"unexpected retry");
                reloadAfterExport();
                h.assertTrue(settled.equals(census(980)),"changed counts on reload");
            });
            h.runAtTickTime(1060,()->{
                h.assertTrue(settled.equals(census(1060)),"lost stock or double export after reload");
                LogUtils.getLogger().info("AF_DEPOT conserved initial={} maxDropped={}",initial,maxDropped);
                h.assertTrue(maxDropped==0,"conserved but spilled Pure output "+maxDropped);
                if (metered) h.assertTrue(source.getFluidAmount()==0 && supplied==2250,"unspent source");
                LogUtils.getLogger().info("AF_DEPOT PASS initial={} metered={}",initial,metered);
                h.succeed();
            });
        }
    }
}
