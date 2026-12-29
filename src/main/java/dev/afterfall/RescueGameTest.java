package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RescueGameTest {
    private static final InteractionHand MAIN=InteractionHand.MAIN_HAND;
    private static void preview(GameTestHelper h, Runnable test) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"disposable fixture only");
        var outbreak=AfterfallConfig.ALPHA1_OUTBREAK;
        var rescue=AfterfallConfig.FIELD_RESCUE;
        var infection=AfterfallConfig.INFECTION;
        boolean wasOutbreak=outbreak.get(), wasRescue=rescue.get(), wasInfection=infection.get();
        try {
            outbreak.set(true);
            rescue.set(true);
            infection.set(true);
            test.run();
        } finally {
            infection.set(wasInfection);
            rescue.set(wasRescue);
            outbreak.set(wasOutbreak);
        }
        h.succeed();
    }

    private static Survivor victim(GameTestHelper h) {
        var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
        npc.hurt(npc.damageSources().generic(),40);
        h.assertTrue(FieldRescue.down(npc) && npc.isAlive() && npc.getBbHeight()<.7F,"not downed");
        return npc;
    }

    private static Player helper(GameTestHelper h, Survivor npc) {
        Player p=h.makeMockPlayer(GameType.SURVIVAL);
        p.moveTo(npc.position().add(0,0,2.2));
        p.setItemInHand(MAIN,new ItemStack(Afterfall.BANDAGE.get(),2));
        return p;
    }

    @GameTest(template="empty")
    public static void bandageAndLockout(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var p=helper(h,npc);
            npc.heal(10);
            h.assertTrue(npc.getHealth()==1,"passive healing bypassed rescue");
            Infection.expose(npc,Exposure.BITE,net.minecraft.world.entity.EquipmentSlot.HEAD,0);
            p.interactOn(npc,MAIN);
            h.assertTrue(FieldRescue.treating(p) && p.isUsingItem(),"bandage did not target patient");
            p.getMainHandItem().finishUsingItem(h.getLevel(),p);
            p.stopUsingItem();
            h.assertTrue(!FieldRescue.down(npc) && npc.getHealth()==6 && npc.getPose()==Pose.STANDING
                    && npc.getBbHeight()>1.5F && p.getMainHandItem().getCount()==1,"revive result");
            h.assertTrue(Infection.remaining(npc)>0,"revival cured infection");
            npc.invulnerableTime=0;
            npc.hurt(npc.damageSources().generic(),40);
            h.assertTrue(!npc.isAlive() && !FieldRescue.down(npc),"rapid second knockdown");
            npc.discard();
        });
    }

    @GameTest(template="empty")
    public static void interruptAndClaim(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var one=helper(h,npc);
            var two=helper(h,npc);
            one.interactOn(npc,MAIN);
            two.interactOn(npc,MAIN);
            h.assertTrue(FieldRescue.treating(one) && !FieldRescue.treating(two),"two rescuers");
            one.releaseUsingItem();
            h.assertTrue(!FieldRescue.busy(npc),"early release held patient");
            two.interactOn(npc,MAIN);
            two.hurt(two.damageSources().generic(),3);
            h.assertTrue(!FieldRescue.busy(npc) && !two.isUsingItem(),"damage did not interrupt");
            one.interactOn(npc,MAIN);
            one.moveTo(npc.position().add(0,0,6));
            FieldRescue.tick(new EntityTickEvent.Post(one));
            h.assertTrue(FieldRescue.down(npc) && !FieldRescue.busy(npc)
                    && one.getMainHandItem().getCount()==2 && two.getMainHandItem().getCount()==2,"interrupted cost");
            npc.discard();
        });
    }

    @GameTest(template="empty")
    public static void dragAndOcclusion(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            var p=helper(h,npc);
            p.setItemInHand(MAIN,ItemStack.EMPTY);
            p.setShiftKeyDown(true);
            p.interactOn(npc,MAIN);
            double before=npc.distanceToSqr(p);
            FieldRescue.tick(new EntityTickEvent.Post(p));
            h.assertTrue(FieldRescue.assisting(p,npc) && npc.distanceToSqr(p)<before
                    && !npc.isPassenger() && FieldRescue.down(npc),"drag did not pull");
            var wall=npc.blockPosition().south();
            var level=h.getLevel();
            var old=level.getBlockState(wall);
            var above=level.getBlockState(wall.above());
            try {
                level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(wall.above(),Blocks.STONE.defaultBlockState());
                var pos=npc.position();
                FieldRescue.tick(new EntityTickEvent.Post(p));
                h.assertTrue(!FieldRescue.busy(npc) && pos.equals(npc.position()),"pulled through wall");
            } finally {
                level.setBlockAndUpdate(wall,old);
                level.setBlockAndUpdate(wall.above(),above);
            }
            npc.discard();
        });
    }

    @GameTest(template="empty")
    public static void expiryAndBypass(GameTestHelper h) {
        preview(h,()->{
            var npc=victim(h);
            npc.getPersistentData().putLong(FieldRescue.DEADLINE,npc.level().getGameTime());
            FieldRescue.tick(new EntityTickEvent.Post(npc));
            h.assertTrue(!npc.isAlive() && !FieldRescue.down(npc),"bleed out loop");
            npc.discard();
            var bypass=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            bypass.hurt(bypass.damageSources().genericKill(),40);
            h.assertTrue(!bypass.isAlive() && !FieldRescue.down(bypass),"kill bypass");
            bypass.discard();
            AfterfallConfig.FIELD_RESCUE.set(false);
            var normal=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            normal.hurt(normal.damageSources().generic(),40);
            h.assertTrue(!normal.isAlive() && !FieldRescue.down(normal),"off switch");
            normal.discard();
        });
    }

    @GameTest(template="empty")
    public static void playerRescue(GameTestHelper h) {
        preview(h,()->{
            var anchor=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            var p=helper(h,anchor);
            Player target=h.makeMockPlayer(GameType.SURVIVAL);
            target.moveTo(anchor.position());
            anchor.discard();
            target.getPersistentData().putInt("afterfall:bleeding_seconds_v"+SaveVersion.CURRENT,30);
            target.hurt(target.damageSources().generic(),40);
            h.assertTrue(FieldRescue.down(target) && target.getForcedPose()==Pose.SWIMMING,"player not prone");
            p.setItemInHand(MAIN,ItemStack.EMPTY);
            p.setShiftKeyDown(true);
            p.interactOn(target,MAIN);
            FieldRescue.tick(new EntityTickEvent.Post(p));
            h.assertTrue(target.getDeltaMovement().z>0 && FieldRescue.busy(target),"player drag impulse");
            p.setShiftKeyDown(false);
            FieldRescue.tick(new EntityTickEvent.Post(p));
            p.setItemInHand(MAIN,new ItemStack(Afterfall.BANDAGE.get(),2));
            p.interactOn(target,MAIN);
            p.getMainHandItem().finishUsingItem(h.getLevel(),p);
            p.stopUsingItem();
            h.assertTrue(!FieldRescue.down(target) && target.getForcedPose()==null && target.getHealth()==6
                    && Wounds.remaining(target)==0 && p.getMainHandItem().getCount()==1,"player treatment");
        });
    }

    @GameTest(template="empty")
    public static void stockedMedic(GameTestHelper h) {
        preview(h,()->{
            var patient=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
            var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),4,1,3);
            var p=helper(h,patient);
            npc.setRole(Survivor.MEDIC);
            patient.squad.command(p,false,null);
            npc.squad.command(p,false,null);
            npc.tactics.supply(p,MAIN);
            patient.hurt(patient.damageSources().generic(),40);
            h.assertTrue(npc.tactics.canUse(),"medic failed to acquire downed ally");
            npc.tactics.start();
            for(int i=0;i<40;i++)npc.tactics.tick();
            npc.tactics.stop();
            h.assertTrue(!FieldRescue.down(patient) && patient.getHealth()==6 && npc.tactics.stock()==1,"medic supplies");
            npc.discard();
            patient.discard();
        });
    }
}
