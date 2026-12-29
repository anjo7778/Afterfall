package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.InfectedAnatomy.Part.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AnatomyGameTest {
    private static void preview(GameTestHelper h, Runnable test) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "disposable fixture only");
        var master = AfterfallConfig.ALPHA1_OUTBREAK;
        var flag = AfterfallConfig.INFECTED_ANATOMY;
        var infection = AfterfallConfig.INFECTION;
        boolean original = flag.get(), outbreak = master.get(), infected = infection.get();
        try {
            master.set(true);
            flag.set(true);
            infection.set(true);
            test.run();
        } finally {
            flag.set(original);
            master.set(outbreak);
            infection.set(infected);
        }
        h.succeed();
    }

    private static Infected target(GameTestHelper h, Strain type) {
        var mob = h.spawnWithNoFreeWill(Population.ZOMBIE.get(), 3,1,3);
        mob.configure(type);
        mob.yBodyRot = 0;
        return mob;
    }

    private static void shoot(Infected mob, double x, double y, float damage) {
        var arrow = EntityType.ARROW.create(mob.level());
        arrow.setPos(mob.position().add(x,y,1.2));
        arrow.setDeltaMovement(0,0,-2.5);
        mob.invulnerableTime = 0;
        mob.hurt(mob.damageSources().arrow(arrow,null),damage);
    }

    @GameTest(template="empty")
    public static void anatomyZones(GameTestHelper h) {
        preview(h, () -> {
            var mob = target(h,Strain.WALKER);
            for (int yaw : new int[]{0,90,180,270}) {
                mob.yBodyRot = yaw;
                var front = Vec3.directionFromRotation(0,yaw);
                var left = Vec3.directionFromRotation(0,yaw-90);
                var p = mob.position().add(0,1.22,0);
                h.assertTrue(InfectedAnatomy.locate(mob,p.add(left.scale(.22)),front) == LEFT_ARM,"left arm");
                h.assertTrue(InfectedAnatomy.locate(mob,p.subtract(left.scale(.22)),front) == RIGHT_ARM,"right arm");
                h.assertTrue(InfectedAnatomy.locate(mob,p,front) == HEART,"heart");
                h.assertTrue(InfectedAnatomy.locate(mob,p,front.scale(-1)) == SPINE,"spine");
                h.assertTrue(InfectedAnatomy.locate(mob,p.add(left.scale(.12)),front) == LEFT_LUNG,"lung");
                h.assertTrue(InfectedAnatomy.locate(mob,p.add(0,-.3,0),front) == GUT,"gut");
            }
            h.assertTrue(InfectedAnatomy.clean(-1)==0,"invalid data must not sever limbs");
            h.assertTrue(!LEFT_ARM.destroyed(InfectedAnatomy.advance(0,LEFT_ARM,14,false)),"blunt hit severed");
            mob.discard();
        });
    }

    @GameTest(template="empty")
    public static void persistentCrawl(GameTestHelper h) {
        preview(h, () -> {
            var mob = target(h,Strain.BRUTE);
            shoot(mob,.18,.38,12);
            h.assertTrue(LEFT_LEG.destroyed(mob.injuries()) && mob.isAlive(),"leg did not detach");
            h.assertTrue(mob.crawling() && mob.getBbHeight()<1 && !mob.canBreakDoors(),"crawl dimensions or doors");
            h.assertTrue(mob.getAttributeBaseValue(Attributes.MOVEMENT_SPEED)<.14,"crawl speed");
            var tag = new CompoundTag();
            mob.addAdditionalSaveData(tag);
            var other = Population.ZOMBIE.get().create(h.getLevel());
            other.readAdditionalSaveData(tag);
            h.assertTrue(other.strain()==Strain.BRUTE && other.injuries()==mob.injuries()
                    && other.getBbHeight()<1,"lost strain, dimensions or leg on load");
            AfterfallConfig.INFECTED_ANATOMY.set(false);
            other.readAdditionalSaveData(tag);
            h.assertTrue(other.injuries()==0 && !other.crawling(),"disabled state active");
            var dormant = new CompoundTag();
            other.addAdditionalSaveData(dormant);
            AfterfallConfig.INFECTED_ANATOMY.set(true);
            other.readAdditionalSaveData(dormant);
            h.assertTrue(other.injuries()==mob.injuries(),"disable erased history");
            mob.discard();
        });
    }

    @GameTest(template="empty")
    public static void armorAndFeatureGate(GameTestHelper h) {
        preview(h, () -> {
            var mob = target(h,Strain.WALKER);
            AfterfallConfig.INFECTED_ANATOMY.set(false);
            shoot(mob,.18,.38,10);
            h.assertTrue(mob.injuries()==0 && !mob.crawling() && mob.getHealth()<12,"off switch changed damage");
            mob.discard();
            AfterfallConfig.INFECTED_ANATOMY.set(true);
            var plated = target(h,Strain.THICKSKULL);
            shoot(plated,0,1.77,6);
            h.assertTrue(plated.shell()<Strain.THICKSKULL.shell && !BRAIN.destroyed(plated.injuries())
                    && plated.isAlive(),"shell bypassed");
            plated.discard();
            var bare = target(h,Strain.WALKER);
            shoot(bare,0,1.77,6);
            h.assertTrue(BRAIN.destroyed(bare.injuries()) && !bare.isAlive(),"unprotected brain");
            bare.discard();
        });
    }

    @GameTest(template="empty")
    public static void blastAndStoppedRound(GameTestHelper h) {
        preview(h, () -> {
            var mob = target(h,Strain.WALKER);
            var player = h.makeMockPlayer(GameType.SURVIVAL);
            var impact = new Ballistics.Impact(player, Ballistics.Round.RIFLE,
                    mob.position().add(.2,.4,1),new Vec3(0,0,-2));
            impact.stoppedByPlate = true;
            mob.hurt(mob.damageSources().arrow(impact,player),8);
            h.assertTrue(mob.getHealth()<20 && mob.injuries()==0,"plate blunt damage opened wound");
            mob.discard();
            var other = target(h,Strain.WALKER);
            other.hurt(other.damageSources().explosion(null,null),14);
            h.assertTrue(other.isAlive() && other.crawling() && InfectedAnatomy.arms(other.injuries())==1,
                    "blast should remove one arm and leg");
            other.discard();
        });
    }

    @GameTest(template="empty")
    public static void spineAndStrains(GameTestHelper h) {
        preview(h, () -> {
            for (var type : Strain.values()) {
                var mob = target(h,type);
                mob.injuries(SPINE.set(0,2));
                h.assertTrue(mob.crawling() && mob.getBbHeight()<1 && mob.strain()==type,"spine "+type);
                mob.injuries(LEFT_ARM.set(RIGHT_ARM.set(mob.injuries(),2),2));
                h.assertTrue(mob.getAttributeBaseValue(Attributes.MOVEMENT_SPEED)==0,"dragging without arms");
                mob.discard();
            }
        });
    }

    @GameTest(template="empty")
    public static void gripAndOrgans(GameTestHelper h) {
        preview(h, () -> {
            var mob = target(h,Strain.SCREAMER);
            var player = h.makeMockPlayer(GameType.SURVIVAL);
            player.moveTo(mob.position().add(0,0,1));
            long now = h.getLevel().getGameTime();
            shoot(mob,.215,1.3,9);
            h.assertTrue(LEFT_ARM.destroyed(mob.injuries()) && Infection.canGrab(mob),"one arm");
            Infection.grab(player,mob,now-31);
            h.assertTrue(!Infection.consumeGrab(player,mob),"one arm grip too long");
            Infection.grab(player,mob,now);
            shoot(mob,-.215,1.3,9);
            h.assertTrue(!Infection.canGrab(mob) && !Infection.consumeGrab(player,mob),"lost arms held grab");
            mob.discard();
            var voice = target(h,Strain.SCREAMER);
            shoot(voice,.11,1.26,8);
            h.assertTrue(LEFT_LUNG.destroyed(voice.injuries()) && !InfectedAnatomy.canScream(voice.injuries()),"lung");
            shoot(voice,0,1.50,4);
            h.assertTrue(JAW.destroyed(voice.injuries()) && !Infection.canGrab(voice),"jaw still bites");
            voice.discard();
        });
    }
}
