package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import static dev.afterfall.AnatomyProbe.*;
import static dev.afterfall.BloomProbe.view;
import static dev.afterfall.BloomAnatomy.*;

/** Same greenhouse, with directed projectile strikes followed by the real carbine path. */
final class BloomGoreProbe {
    private static final int X=28,Z=-24;
    private static int origin=-1;
    private static Bloom plant;
    private static float injured;
    private static int severed;
    private static volatile int finalWounds;
    static boolean active() { return origin>=0; }

    static void start(int absolute,ServerPlayer p,Bloom keeper) {
        origin=absolute;
        for (int h=0;h<3;h++) for(int z=-1;z<=1;z++)
            level.setBlock(new BlockPos(X+2,y+h,Z+z),Blocks.AIR.defaultBlockState(),2);
        keeper.setNoAi(true);
        keeper.moveTo(X-6,y,Z-6,180,0);
        keeper.wounds((1<<HEART)|(1<<VINE)|(1<<ROOT)|3);
        keeper.setHealth(8);
        p.setGameMode(GameType.SPECTATOR);
        plant=spawn(Population.BLOOM.get().create(level),X,Z,true);
        view(p,-1.56,1.68,-2.44,-.53,1.39,-.04);
    }
    private static void hit(double x,double height,float damage,int part) {
        var arrow=EntityType.ARROW.create(level);
        boolean side=part==SAC+2;
        arrow.setPos(plant.position().add(side?3:x,height,side?.28:-3));
        arrow.setDeltaMovement(side?-5:0,0,side?0:5);
        plant.invulnerableTime=0;
        plant.hurt(plant.damageSources().arrow(arrow,null),damage);
        require(lost(plant.wounds(),part),"expected "+part+" wounds="+plant.wounds()+" facing="+plant.yBodyRot);
    }
    private static void shooter(ServerPlayer p) {
        p.setGameMode(GameType.CREATIVE);
        p.connection.teleport(X,y,Z-4.13,0,0);
    }
    static void frame(int absolute,ServerPlayer p) {
        if (ColonyProbe.active()) { ColonyProbe.frame(absolute,p); return; }
        int t=absolute-origin;
        if (t==24) hit(-.69,1.36,3,SAC);
        if (t==36) {
            require(plant.radius()==4,"first sac");
            log("BLOOM RUPTURE PASS radius="+plant.radius());
            shot="66-pod";
        }
        if (t==42) view(p,-.44,1.56,-3.67,0,1.36,-.04);
        if (t==47) hit(-.40,2.14,3,1);
        if (t==63) hit(.40,2.14,3,7);
        if (t==76) shot="67-petals";
        if (t==80) view(p,-.12,1.81,-2.44,0,1.69,-.27);
        if (t==91) {
            require(plant.exposed(),"torn petals did not expose core");
            shot="68-heart";
        }
        if (t==95) {
            hit(.5,.875,3,VINE+1);
            require(plant.radius()==3,"second sac");
            view(p,1.78,1.12,-2.88,.12,.82,-.1);
        }
        if (t==108) hit(0,.18,3,ROOT);
        if (t==120) shot="69-sever";
        if (t==126) hit(0,.59,3,STALK);
        if (t==128) view(p,-1.1,1.13,-2.74,0,.87,-.07);
        if (t==140) shot="70-stalk";
        if (t==145) view(p,2.09,1.94,-3.61,0,1.27,0);
        if (t==151) {
            hit(0,1.52,9,SAC+2);
            require(plant.radius()==0 && plant.getHealth()==1 && plant.regenerates(),"last sac and combat survival");
            severed=plant.wounds();
            log("BLOOM CUT PASS hp="+plant.getHealth()+" radius="+plant.radius()+" wounds="+severed);
        }
        if (t==163) shot="71-rupture";
        if (t==171) view(p,-1.24,1.51,-3.84,0,1.29,-.21);
        if (t==198) shot="72-regen";
        if (t==282) view(p,.67,1.67,-2.94,0,1.63,-.13);
        if (t==306) {
            require(plant.getHealth()>12 && plant.wounds()==severed && plant.radius()==0 && plant.exposed(),"regrew lost parts");
            log("BLOOM RECOVER PASS hp="+plant.getHealth()+" radius="+plant.radius()+" wounds="+plant.wounds());
            shot="73-target";
        }
        if (t==314) shooter(p);
        if (t==337) {
            float before=plant.getHealth();
            shoot(p,plant,1.71,0);
            log("BLOOM carbine from="+before+" to="+plant.getHealth()+" mask="+plant.wounds());
            injured=plant.getHealth();
            require(plant.isAlive() && lost(plant.wounds(),HEART) && !plant.regenerates(),"carbine heart hit "+injured);
            p.setGameMode(GameType.SPECTATOR);
            view(p,-.52,1.56,-2.87,0,1.41,-.23);
        }
        if (t==351) shot="74-core";
        if (t==367) view(p,-1.27,1.28,-3.54,0,1.27,0);
        if (t==393) shot="74-still";
        if (t==403) {
            require(plant.getHealth()==injured,"healed through heart damage");
            log("BLOOM HEART PASS hp="+injured+" after 66 ticks="+plant.getHealth());
            shooter(p);
        }
        if (t==416) {
            int previous=plant.wounds();
            require(previous==(severed | (1<<HEART)),"prior damage changed "+previous);
            shoot(p,plant,.85,0);
            finalWounds=plant.wounds();
            log("BLOOM final hit before="+previous+" after="+finalWounds+" added="+(finalWounds & ~previous));
            require(plant.isDeadOrDying() && (finalWounds&previous)==previous,"fatal carbine shot");
            p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
            p.setGameMode(GameType.SPECTATOR);
            view(p,2.86,1.58,-3.04,0,1.07,-.35);
        }
        if (t==430) shot="75-fall";
        if (t==439) view(p,-2.43,3.32,-3.41,-.14,.49,-.48);
        if (t==472) {
            require(!plant.isRemoved(),"premature Bloom cleanup at "+plant.deathTime);
            require(plant.deathTime>=48,"missing collapse "+plant.deathTime);
            require(plant.wounds()==finalWounds,"fallen wounds "+plant.wounds()+" expected "+finalWounds);
            log("BLOOM COLLAPSE PASS age="+plant.deathTime+" mask="+plant.wounds());
            shot="76-husk";
        }
        if (t==491) {
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(12,y,13,0,0);
        }
        if (t==712) ColonyProbe.start(absolute,p,plant);
    }
    static void verifyHusk() {
        var entity=net.minecraft.client.Minecraft.getInstance().level.getEntity(plant.getId());
        require(entity instanceof Bloom fallen && fallen.deathTime>26 && fallen.wounds()==finalWounds,
                "client did not keep final wounds");
        log("BLOOM HUSK PASS mask="+finalWounds);
    }
    static void reload(UUID keeper) {
        require(level.getEntity(keeper) instanceof Bloom b && b.getHealth()==8 && !b.regenerates()
                && b.wounds()==((1<<HEART)|(1<<VINE)|(1<<ROOT)|3),"wounds after reload");
        log("BLOOM PERSIST PASS");
    }
}
