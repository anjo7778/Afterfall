package dev.afterfall;

import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.AnatomyProbe.*;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Hosted flat world only. Observe the same autonomous bites, food searches and jaws as in play. */
final class HoundProbe {
    private static final int X=-32,Z=32;
    private static int origin=-1,bite=-1,bait=-1,route=-1,carry=-1,meal=-1,done=-1;
    private static CarrionHound dog,ash,coal;
    private static Survivor lone;
    private static float health;
    private static ItemEntity meat;
    private static Remains walker,fallen;
    private static UUID keeper;
    private static BlockPos den;
    private static int hunger;
    private static boolean pulled;
    private static boolean encounters;
    private static BlockPos clearing;
    private static boolean spawnable() {
        var random=net.minecraft.util.RandomSource.create(82176);
        for (int i=0;i<128;i++) if (net.minecraft.world.entity.SpawnPlacements.checkSpawnRules(
                Population.HOUND.get(),level,net.minecraft.world.entity.MobSpawnType.NATURAL,clearing,random)) return true;
        return false;
    }

    private static void put(int x,int h,int z,Block b) {
        var state=b.defaultBlockState();
        if (b instanceof LeavesBlock) state=state.setValue(LeavesBlock.PERSISTENT,true);
        level.setBlock(new BlockPos(X+x,y+h,Z+z),state,2);
    }
    private static void roadside() {
        level.setDayTime(10100);
        for (int x=-16;x<=16;x++) for (int z=-12;z<=13;z++) {
            int n=Math.floorMod(53*x+17*z+7*x*z,31);
            Block surface=(z>5 || z<-6)?(n<8?Blocks.ROOTED_DIRT:Blocks.PODZOL):
                    (z==3 || z==-4) && Math.floorMod(x,6)<4?Blocks.YELLOW_TERRACOTTA:
                    n<2?Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS:n<6?Blocks.ANDESITE:
                    n<12?Blocks.TUFF:Blocks.GRAY_CONCRETE_POWDER;
            put(x,-1,z,surface);
            if ((z>=7 || z<=-8) && n==1) put(x,0,z,Blocks.OAK_LEAVES);
            if (z>=9 && n%3==0) put(x,0,z,Blocks.SPRUCE_LEAVES);
        }
        for (int i=-5;i<=5;i++) for (int side:new int[]{1,-1}) {
            int x=i*3,z=side*(9+Math.floorMod(i*7,3));
            int height=6+Math.floorMod(i*5,4);
            for(int k=0;k<height;k++) put(x,k,z,i%3==0?Blocks.BIRCH_LOG:Blocks.SPRUCE_LOG);
            for(int k=height-4;k<height+2;k++) {
                int r=k>=height?1:2;
                for(int a=-r;a<=r;a++) for(int b=-r;b<=r;b++)
                    if ((a!=0 || b!=0 || k>=height) && Math.abs(a)+Math.abs(b)<=r+1)
                        put(x+a,k,z+b,i%3==0?Blocks.OAK_LEAVES:Blocks.SPRUCE_LEAVES);
            }
        }
        for (int x=-15;x<=15;x++) {
            if(x%7!=0) put(x,0,6,x%4==0?Blocks.CRACKED_STONE_BRICKS:Blocks.MOSSY_STONE_BRICKS);
            if(x%7!=0 && x%7!=1) put(x,1,6,Blocks.IRON_BARS);
            if(x%5==0) {
                put(x,0,5,Blocks.BLACK_CONCRETE);
                put(x,1,5,Blocks.YELLOW_TERRACOTTA);
                put(x,2,5,Blocks.LANTERN);
            }
        }
        for(int z=-7;z<8;z++) {
            put(10,0,z,z%4==0?Blocks.STRIPPED_DARK_OAK_WOOD:Blocks.MOSSY_COBBLESTONE);
            put(10,1,z,z%2==0?Blocks.BLACK_CONCRETE:Blocks.YELLOW_TERRACOTTA);
            if (z%4==0) put(10,2,z,Blocks.LANTERN);
            for (int h=0;h<=4;h++) put(14,h,z,h<2?Blocks.SPRUCE_LEAVES:Blocks.OAK_LEAVES);
        }
    }
    private static void view(ServerPlayer p,double x,double h,double z,double tx,double th,double tz) {
        PallbearerProbe.view(p,X+x,h,Z+z,X+tx,th,Z+tz);
    }
    private static CarrionHound dog(double x,double z,int coat,int hunger,boolean ai) {
        var h=spawn(Population.HOUND.get().create(level),X+x,Z+z,ai);
        h.coat(coat); h.hunger(hunger);
        return h;
    }
    static boolean active() { return origin>=0; }
    static void start(int t,ServerPlayer p) {
        origin=t;
        p.setGameMode(GameType.SPECTATOR);
        view(p,-2.25,1.13,-2.02,0,.83,-.07);
        roadside();
        dog=dog(0,0,0,45,false);
    }
    static void frame(int absolute,ServerPlayer p) {
        int t=absolute-origin;
        if (t==52) shot="44-hound";
        if (t==60) view(p,1.15,1.24,-2.76,0,1.05,-.86);
        if (t==79) shot="45-jaws";
        if (t==87) view(p,-3.11,.98,-.25,0,.79,-.04);
        if (t==106) shot="46-profile";
        if (t==110) {
            // The test road is one block above the natural grass outside the set.
            clearing=level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    new BlockPos(X-37,y,Z));
            require(level.isEmptyBlock(clearing) && level.getBlockState(clearing.below())
                    .isValidSpawn(level,clearing.below(),Population.HOUND.get()),"missing ground "+clearing);
            log("HOUND clearing "+clearing+" on "+level.getBlockState(clearing.below()));
            encounters=AfterfallConfig.HOUND_ENCOUNTERS.get();
            AfterfallConfig.HOUND_ENCOUNTERS.set(true);
            level.setDayTime(12*24000L+18000);
        }
        if (t==113) {
            require(!CarrionHound.habitat(level,clearing) && !spawnable(),"early encounter");
            level.setDayTime(13*24000L+18000);
        }
        if (t==116) {
            require(CarrionHound.habitat(level,clearing),"day 14 habitat "+clearing+" time="+level.getDayTime());
            require(spawnable(),"day 14 placement "+clearing+" dark="+level.getSkyDarken());
            ash=dog(-2.04,1.04,1,58,false);
            coal=dog(2.15,.69,2,68,false);
            view(p,-.58,1.08,-4.59,0,.83,.19);
        }
        if (t==119) {
            require(!CarrionHound.habitat(level,clearing) && !spawnable(),"pack cap exceeded");
            AfterfallConfig.HOUND_ENCOUNTERS.set(encounters);
            log("HOUND SPAWN PASS day 13 blocked, day 14 eligible, cap 3 blocked");
        }
        if (t==128) shot="47-night";
        if (t==133) level.setDayTime(10100);
        if (t==142) shot="47-pack";
        if (t==147) {
            ash.discard(); coal.discard();
            dog.hunger(79);
            dog.setNoAi(false);
            lone=npc(Survivor.MEDIC,X,Z-5.5,false);
            lone.setYRot(0); lone.setYBodyRot(0); lone.setYHeadRot(0);
            health=lone.getHealth();
            view(p,-.84,1.18,-2.86,0,1.01,-.78);
        }
        if (t==166) {
            require(dog.state()==CarrionHound.SNARL && dog.getTarget()==lone && lone.getHealth()==health,"missing warning");
            shot="48-growl";
        }
        if (t==171) view(p,-4.32,1.27,-2.61,0,.87,-3.91);
        if (t<172) return;
        if (bite<0 && lone.getHealth()<health) {
            bite=t; shot="49-hunt";
            log("HOUND HUNT PASS t="+t+" hp="+lone.getHealth()+" from "+health);
            meat=new ItemEntity(level,X,y+.05,Z-.74,new ItemStack(Items.BEEF,2));
            meat.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(meat);
        }
        if (bite<0) { require(t<277,"hunt timeout "+dog.state()+" "+dog.position()); return; }
        if (t==bite+6) view(p,-3.27,1.29,-.28,0,.66,-1.47);
        if (bait<0 && dog.state()==CarrionHound.FEED) bait=t;
        if (bait>=0 && t==bait+14) shot="50-bait";
        if (route<0 && dog.hunger()<30) {
            require(bait>0 && dog.getTarget()==null && meat.getItem().getCount()==1,"one serving");
            log("HOUND BAIT PASS hunger="+dog.hunger()+" left="+meat.getItem().getCount());
            meat.discard(); lone.discard(); dog.discard();
            route=t;
            dog=dog(4,0,1,49,true);
            walker=PallbearerProbe.corpse(X-4,Z,Strain.WALKER);
            view(p,.15,1.27,-3.6,-.93,.68,.63);
        }
        if (route<0) { require(t<bite+180,"bait timeout "+dog.state()); return; }
        if (t%40==0 && done<0) log("HOUND route "+t+" "+dog.state()+" "+dog.position()+" grip="+walker.grip());
        if (carry<0 && walker.inJaws(dog)) carry=t;
        if (carry>=0 && !pulled && dog.getX()>X+.34) {
            require(walker.inJaws(dog) && walker.getX()>X-3.28,"jaws lost walker");
            pulled=true; shot="51-pull";
        }
        if (carry>=0 && meal<0 && dog.state()==CarrionHound.FEED) {
            meal=t;
            view(p,1.14,1.88,-2.83,2.47,.61,.34);
        }
        if (meal>=0 && t==meal+22) shot="52-feed";
        if (done<0 && walker.isRemoved()) {
            require(pulled && meal>0 && dog.hunger()<30,"consumption");
            log("HOUND MEAL PASS at="+walker.position()+" hunger="+dog.hunger());
            done=t;
            dog.setNoAi(true); keeper=dog.getUUID(); den=dog.den(); hunger=dog.hunger();
            dog.moveTo(X-6,y,Z+4,180,0);
            dog=dog(0,0,0,45,false);
            view(p,-2.87,1.31,-.96,0,.72,-.17);
        }
        if (done<0) { require(t<route+430,"haul timeout"); return; }
        int n=t-done;
        if (n==14) hit(.85,.28,7,GUT);
        if (n==25) hit(.44,-.38,5,LEFT_ARM);
        if (n==43) shot="53-wounds";
        if (n==55) {
            hit(1.27,0,18,BRAIN);
            fallen=level.getEntitiesOfClass(Remains.class,dog.getBoundingBox().inflate(3),
                    r->r.look().getUUID("source").equals(dog.getUUID())).getFirst();
            require(fallen.look().getInt(CarrionHound.KEY)==dog.wounds(),"corpse snapshot");
            view(p,2.59,2.31,-1.03,0,.28,-.1);
        }
        if (n==120) {
            require(dog.isRemoved() && !fallen.isRemoved(),"independent hound remains");
            shot="54-rest";
        }
        if (n==141) {
            p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(12,y,13,0,0);
            stage="leave";
        }
    }

    private static void hit(double height,double z,float strength,InfectedAnatomy.Part target) {
        var arrow=EntityType.ARROW.create(level);
        boolean front=target==BRAIN;
        arrow.setPos(dog.position().add(front?0:-2,height,front?-2:z));
        arrow.setDeltaMovement(front?0:3,0,front?3:0);
        dog.invulnerableTime=0;
        dog.hurt(dog.damageSources().arrow(arrow,null),strength);
        require(target.destroyed(dog.wounds()),"hound "+target+" "+dog.wounds());
    }
    static void reload() {
        require(level.getEntity(keeper) instanceof CarrionHound h && den.equals(h.den()) && h.hunger()==hunger
                && h.coat()==1 && h.state()==CarrionHound.REST,"hound persistence");
        log("HOUND RELOAD PASS");
    }
    static void verify(String name) {
        if (name.equals("47-pack")) {
            var client=net.minecraft.client.Minecraft.getInstance().level;
            int coat=0;
            for (var server:new CarrionHound[]{dog,ash,coal}) {
                require(client.getEntity(server.getId()) instanceof CarrionHound h && h.coat()==coat,"coat sync "+coat);
                coat++;
            }
            log("HOUND COATS PASS");
            return;
        }
        try {
            for (var e:((Map<?,?>)read(null,"bodies")).entrySet()) {
                var b=e.getValue();
                if (name.equals("51-pull") && e.getKey() instanceof Infected && read(b,"remains") instanceof Remains r
                        && r.level().getEntity(r.grip()) instanceof CarrionHound) {
                    require((float)read(b,"lift")>.5F && read(b,"trail")!=null,"hound grip and trail");
                    log("HOUND DRAG PASS grip="+r.grip());
                    return;
                }
                if (name.equals("54-rest") && e.getKey() instanceof CarrionHound h && read(b,"hound") instanceof HoundRig rig) {
                    require(rig.leg(1,-1)==null && rig.leg(-1,-1)!=null && GUT.destroyed(h.wounds()),"lost hound injury");
                    log("HOUND RIG PASS");
                    return;
                }
            }
            require(false,"missing client rig "+name);
        } catch (ReflectiveOperationException e) {throw new IllegalStateException(e);}
    }
}
