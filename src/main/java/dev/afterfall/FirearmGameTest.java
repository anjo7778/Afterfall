package dev.afterfall;

import dev.afterfall.Ballistics.Round;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class FirearmGameTest {
    @GameTest(template="empty")
    @PrefixGameTestTemplate(false)
    public static void ballisticWear(GameTestHelper h) {
        for (var rating:PlateItem.Rating.values()) {
            for (var round:Round.values()) {
                int hp=rating.durability,odds=Ballistics.chance(round,rating,hp);
                var stop=Ballistics.resolve(round,rating,hp,10,odds);
                var pass=Ballistics.resolve(round,rating,hp,10,odds-1);
                h.assertTrue(!stop.penetrated() && pass.penetrated() && stop.hit().damage()>0
                        && stop.hit().damage()<pass.hit().damage(),"penetration boundary");
                h.assertTrue(stop.hit().remaining()<hp && Ballistics.chance(round,rating,1)>odds,"wear");
                if (round.ap) {
                    var normal=Round.values()[round.ordinal()-1];
                    h.assertTrue(odds>=Ballistics.chance(normal,rating,hp),"AP odds");
                }
            }
        }
        h.succeed();
    }

    @GameTest(template="empty")
    @PrefixGameTestTemplate(false)
    public static void reloadAndImpact(GameTestHelper h) {
        var level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"isolated fixture only");
        var flag=AfterfallConfig.ALPHA1_OUTBREAK;
        boolean old=flag.get();
        var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,5);
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        try {
            flag.set(true);
            npc.yBodyRot=180;
            p.moveTo(npc.getX(),npc.getY(),npc.getZ()-3,0,13);
            var rating=PlateItem.Rating.CERAMIC;
            ArmorRig.set(npc,ArmorZone.FRONT,rating.stack());
            ArmorRig.set(npc,ArmorZone.BACK,rating.stack());
            var gun=Firearm.Type.SIDEARM.item.get();
            var stack=new ItemStack(gun);
            p.setItemInHand(InteractionHand.MAIN_HAND,stack);
            p.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Round.RIFLE.item.get(),6));
            gun.finishUsingItem(stack,level,p);
            h.assertTrue(gun.read(stack).count()==0,"wrong caliber");
            p.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Round.SERVICE.item.get(),10));
            gun.finishUsingItem(stack,level,p);
            h.assertTrue(gun.read(stack).count()==8 && p.getOffhandItem().getCount()==2,"reload cost");
            p.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Round.SERVICE_AP.item.get(),3));
            gun.finishUsingItem(stack,level,p);
            h.assertTrue(gun.read(stack).round()==Round.SERVICE_AP && gun.read(stack).count()==3
                    && p.getInventory().countItem(Round.SERVICE.item.get())==8,"swap refund");
            var wall=npc.blockPosition().north().above();
            var previous=level.getBlockState(wall);
            try {
                level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
                gun.fire(level,p,Round.SERVICE);
                h.assertTrue(!ArmorRig.get(npc,ArmorZone.FRONT).isDamaged(),"shot crossed cover");
            } finally { level.setBlockAndUpdate(wall,previous); }
            p.getCooldowns().removeCooldown(gun);
            gun.use(level,p,InteractionHand.MAIN_HAND);
            gun.use(level,p,InteractionHand.MAIN_HAND);
            h.assertTrue(gun.read(stack).count()==2,"fire cost or cooldown");
            h.assertTrue(ArmorRig.get(npc,ArmorZone.FRONT).isDamaged()
                    && !ArmorRig.get(npc,ArmorZone.BACK).isDamaged() && npc.getHealth()<npc.getMaxHealth(),"front impact");
        } finally {
            npc.discard();
            flag.set(old);
        }
        h.succeed();
    }
}
