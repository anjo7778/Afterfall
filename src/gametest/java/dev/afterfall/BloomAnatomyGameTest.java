package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.BloomAnatomy.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BloomAnatomyGameTest {
    private static Bloom plant(GameTestHelper h) {
        var b=h.spawnWithNoFreeWill(Population.BLOOM.get(),3,1,3);
        b.setYRot(180); b.setYHeadRot(180); b.setYBodyRot(180);
        return b;
    }
    private static void shot(Bloom b,double x,double y,float power) {
        var arrow=EntityType.ARROW.create(b.level());
        arrow.setPos(b.position().add(x,y,-2));
        arrow.setDeltaMovement(0,0,3);
        b.invulnerableTime=0;
        b.hurt(b.damageSources().arrow(arrow,null),power);
    }
    @GameTest(template="empty")
    public static void sacDamageAndCut(GameTestHelper h) {
        Bloom b=plant(h);
        shot(b,-.69,1.36,3);
        h.assertTrue(lost(b.wounds(),SAC) && b.radius()==4,"first pod");
        shot(b,.50,.875,3);
        h.assertTrue(lost(b.wounds(),VINE+1) && b.radius()==3,"severed side shoot");
        b.wounds(b.wounds()|1<<(SAC+1));
        h.assertTrue(b.radius()==3,"charged twice for one branch");
        b.wounds(b.wounds()|1<<(SAC+2));
        var target=h.spawnWithNoFreeWill(Population.HUMAN.get(),4,1,3);
        b.pulse();
        h.assertTrue(b.radius()==0 && target.getHealth()==target.getMaxHealth(),"all pods lost");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void individualPetalsAndRoots(GameTestHelper h) {
        Bloom b=plant(h);
        shot(b,-.4,2.14,3);
        shot(b,.4,2.14,3);
        shot(b,0,.18,3);
        h.assertTrue(b.wounds()==((1<<1)|(1<<7)|(1<<ROOT)),"wrong radial wounds "+b.wounds());
        b.setYBodyRot(90);
        int side=trace(b,b.position().add(-2,1.32,.69),new Vec3(3,0,0));
        h.assertTrue(side==SAC,"rotated sac "+side);
        h.succeed();
    }
    @GameTest(template="empty")
    public static void crownAndHeart(GameTestHelper h) {
        Bloom b=plant(h);
        shot(b,0,1.72,100);
        h.assertTrue(b.getHealth()==1 && !lost(b.wounds(),HEART),"closed crown or lethal recovery");
        h.runAfterDelay(13,()->{
            h.assertTrue(b.exposed(),"heart did not open");
            int back=trace(b,b.position().add(0,1.65,2),new Vec3(0,0,-3));
            h.assertTrue(back!=HEART,"back ignored crown");
            shot(b,0,1.66,4);
            h.assertTrue(lost(b.wounds(),HEART) && b.isDeadOrDying(),"direct heart shot");
            h.succeed();
        });
    }
    @GameTest(template="empty")
    public static void lastingInjuries(GameTestHelper h) {
        Bloom b=plant(h);
        int mask=(1<<HEART)|(1<<STALK)|(1<<VINE)|(1<<ROOT)|5;
        b.wounds(mask); b.setHealth(7);
        CompoundTag saved=new CompoundTag();
        b.addAdditionalSaveData(saved);
        var copy=Population.BLOOM.get().create(h.getLevel());
        copy.readAdditionalSaveData(saved);
        h.assertTrue(!copy.regenerates() && copy.wounds()==mask && copy.getHealth()==7 && copy.sacs()==2,"saved wounds");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void regenerationOff(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"isolated world");
        var setting=AfterfallConfig.BLOOM_REGENERATION;
        boolean previous=setting.get();
        try {
            setting.set(false);
            Bloom b=plant(h);
            shot(b,-.69,1.36,60);
            h.assertTrue(b.isDeadOrDying() && lost(b.wounds(),SAC),"setting disabled injuries or kept recovery");
        } finally { setting.set(previous); }
        h.succeed();
    }
    @GameTest(template="empty")
    public static void forcedDeath(GameTestHelper h) {
        Bloom b=plant(h);
        b.hurt(b.damageSources().genericKill(),100);
        h.assertTrue(b.isDeadOrDying(),"bypass kill blocked");
        h.succeed();
    }
}
