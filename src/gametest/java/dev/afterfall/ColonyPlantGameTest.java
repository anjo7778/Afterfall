package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.PlantAnatomy.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ColonyPlantGameTest {
    private static ColonyPlant plant(GameTestHelper h,boolean sun) {
        var p=h.spawnWithNoFreeWill(sun?Population.SUNVEIL.get():Population.RATTLEPOD.get(),3,1,3);
        p.setYRot(180); p.setYHeadRot(180); p.setYBodyRot(180);
        return p;
    }
    private static void hit(ColonyPlant p,double x,double y) {
        var arrow=EntityType.ARROW.create(p.level());
        arrow.setPos(p.position().add(x,y,-3));
        arrow.setDeltaMovement(0,0,5);
        p.invulnerableTime=0;
        p.hurt(p.damageSources().arrow(arrow,null),2);
    }
    @GameTest(template="empty")
    public static void seedCases(GameTestHelper h) {
        var p=plant(h,false);
        hit(p,0,1.55); hit(p,-.58,1.17); hit(p,.58,1.29);
        h.assertTrue(p.wounds()==7 && !p.functional() && p.getHealth()==6,"three distinct pods");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void petalLight(GameTestHelper h) {
        var p=plant(h,true);
        int charge=p.charge();
        p.collect(false);
        h.assertTrue(p.charge()==charge,"charged at night");
        hit(p,0,2.66); hit(p,.64,2.02);
        p.collect(true);
        h.assertTrue(p.petals()==10 && p.charge()==charge+10,"petal loss and charge");
        hit(p,0,2.02);
        p.collect(true);
        h.assertTrue(p.lost(DISK) && !p.functional() && p.charge()==charge+10,"ruptured disk");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void rootHeart(GameTestHelper h) {
        var p=plant(h,false);
        hit(p,-.325,.14);
        h.assertTrue(p.lost(ROOT) && p.isAlive(),"lateral root");
        hit(p,0,.32);
        h.assertTrue(p.lost(BULB) && p.isDeadOrDying(),"root heart should be fatal");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void saveStalk(GameTestHelper h) {
        var p=plant(h,false);
        hit(p,0,.8);
        CompoundTag tag=new CompoundTag();
        p.addAdditionalSaveData(tag);
        var copy=Population.RATTLEPOD.get().create(h.getLevel());
        copy.readAdditionalSaveData(tag);
        h.assertTrue(copy.lost(STEM) && !copy.functional() && tag.getInt("afterfall:StalkDelay")==200,"severed stem");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void directionalPetals(GameTestHelper h) {
        var p=plant(h,true);
        p.setYBodyRot(90);
        for (int i=0;i<12;i++) {
            var v=world(p,center(p,i));
            h.assertTrue(trace(p,v.add(-3,0,0),new Vec3(5,0,0))==i,"petal "+i);
        }
        hit(p,0,1);
        h.assertTrue(p.lost(STEM) && !p.functional(),"cut flower");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void plantAllies(GameTestHelper h) {
        var p=plant(h,true);
        var bloom=h.spawnWithNoFreeWill(Population.BLOOM.get(),5,1,3);
        var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),1,1,3);
        h.assertTrue(!ColonyPlant.prey(p) && !ColonyPlant.prey(bloom) && ColonyPlant.prey(npc),"target filter");
        h.succeed();
    }
}
