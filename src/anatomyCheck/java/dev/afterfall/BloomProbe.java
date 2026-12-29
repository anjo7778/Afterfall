package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import static dev.afterfall.AnatomyProbe.*;

/** Disposable quarantine greenhouse. Both comparisons use the entity's actual pulse timer. */
final class BloomProbe {
    private static final int X=28,Z=-24;
    private static int origin=-1,first=-1,second=-1;
    private static Bloom plant;
    private static Survivor bare,masked,covered;
    private static UUID saved;
    private static float health;
    static volatile boolean hud;

    static boolean active() { return origin>=0; }
    private static void put(int x,int h,int z,Block block) {
        var state=block.defaultBlockState();
        if (block instanceof LeavesBlock) state=state.setValue(LeavesBlock.PERSISTENT,true);
        level.setBlock(new BlockPos(X+x,y+h,Z+z),state,2);
    }
    private static void greenhouse() {
        level.setDayTime(9800);
        for(int x=-12;x<=12;x++) for(int z=-11;z<=11;z++) {
            int n=Math.floorMod(x*13+z*7+x*z,31);
            boolean edge=Math.abs(x)==10 || Math.abs(z)==9;
            boolean post=x%4==0 && Math.abs(z)==9 || z%4==0 && Math.abs(x)==10;
            boolean wet=x*x+z*z<4;
            put(x,-1,z,wet?(n%2==0?Blocks.MOSS_BLOCK:Blocks.ROOTED_DIRT):
                    n<3?Blocks.MOSSY_STONE_BRICKS:n<7?Blocks.CRACKED_STONE_BRICKS:n<14?Blocks.TUFF_BRICKS:
                    n<18?Blocks.ANDESITE:Blocks.STONE_BRICKS);
            if (!edge) continue;
            for(int h=0;h<=8;h++) {
                put(x,h,z,h==0?Blocks.MOSSY_COBBLESTONE:post || h==5 || h==8?Blocks.OXIDIZED_COPPER:
                        h==1?Blocks.WEATHERED_CUT_COPPER:h==2?Blocks.STRIPPED_DARK_OAK_LOG:
                        (n+h)%11==0?Blocks.IRON_BARS:Blocks.LIGHT_GRAY_STAINED_GLASS);
                if ((n+h)%5!=0) put(x+Integer.signum(x),h,z+Integer.signum(z),n<16?Blocks.OAK_LEAVES:Blocks.SPRUCE_LEAVES);
            }
        }
        for(int x=-9;x<=9;x++) {
            for(int z=-8;z<=8;z++) {
                if(x%4==0 || z%4==0) put(x,8,z,Blocks.WEATHERED_COPPER);
                else if((x+z)%5!=1) put(x,8,z,Blocks.GLASS);
            }
            if(x%4==0) {
                for(int h=0;h<6;h++) put(x,h,7,Blocks.STRIPPED_DARK_OAK_LOG);
                put(x,3,6,Blocks.OXIDIZED_CUT_COPPER_SLAB);
                put(x,4,6,Blocks.LANTERN);
            } else {
                put(x,0,7,Blocks.MOSSY_STONE_BRICKS);
                put(x,1,7,Blocks.AZALEA_LEAVES);
                if (x%3==0) put(x,2,7,Blocks.FLOWERING_AZALEA_LEAVES);
                for(int h=7;h>5-x%3;h--) put(x,h,7,Blocks.OAK_LEAVES);
            }
        }
        for (int s:new int[]{-1,1}) for(int i=0;i<8;i++) {
            int x=s*(5+i%2),z=i-2;
            put(x,0,z,i%3==0?Blocks.BARREL:Blocks.MOSSY_COBBLESTONE);
            put(x,1,z,i%3==0?Blocks.LANTERN:Blocks.AZALEA_LEAVES);
            if(i%4==1) put(x,2,z,Blocks.OAK_LEAVES);
        }
    }
    static void view(ServerPlayer p,double x,double h,double z,double tx,double th,double tz) {
        PallbearerProbe.view(p,X+x,h,Z+z,X+tx,th,Z+tz);
    }
    private static Bloom bloom() { return spawn(Population.BLOOM.get().create(level),X,Z,true); }
    private static ItemStack mask() { return new ItemStack(Afterfall.GAS_MASK.get()); }
    static void start(int absolute,ServerPlayer p) {
        origin=absolute;
        p.setGameMode(GameType.SPECTATOR);
        view(p,-1.42,1.39,-4.21,0,1.24,0);
        greenhouse();
        plant=bloom();
    }
    static void frame(int absolute,ServerPlayer p) {
        if (BloomGoreProbe.active()) { BloomGoreProbe.frame(absolute,p); return; }
        int t=absolute-origin;
        if (t==57) shot="55-bloom";
        if (t==66) view(p,3.39,1.45,-2.04,0,1.26,-.07);
        if (t==88) shot="56-roots";
        if (t==97) {
            view(p,-.24,1.59,-5.46,0,1.22,-.13);
            bare=npc(Survivor.MEDIC,X+2.43,Z-.93,false);
            masked=npc(Survivor.MEDIC,X-2.43,Z-.93,false);
            masked.setItemSlot(EquipmentSlot.HEAD,mask());
        }
        if (t<97) return;
        if (first<0 && plant.elapsed()>=0) first=t;
        if (first<0) { require(t<120,"Bloom did not sense nearby people");return; }
        int a=t-first;
        if (a==27) shot="57-opening";
        if (a==33) {
            require(bare.getHealth()==bare.getMaxHealth() && masked.getItemBySlot(EquipmentSlot.HEAD).getDamageValue()==0,"early dose");
            log("BLOOM WARNING PASS");
            view(p,.52,1.82,-2.96,0,1.68,-.32);
        }
        if (a==47) shot="58-maw";
        if (a==53) view(p,1.16,4.72,-7.44,0,.93,.13);
        if (a==74) shot="59-spores";
        if (a==81) view(p,-.33,1.58,-6.04,0,1.22,-.41);
        if (a==102) shot="60-pair";
        if (a==109) view(p,-3.36,1.53,-2.83,-2.43,1.47,-.87);
        if (a==128) {
            require(bare.getHealth()==bare.getMaxHealth()-10 && bare.hasEffect(MobEffects.WEAKNESS)
                    && !masked.hasEffect(MobEffects.WEAKNESS) && masked.getHealth()==masked.getMaxHealth()
                    && masked.getItemBySlot(EquipmentSlot.HEAD).getDamageValue()==5,"mask comparison");
            log("BLOOM PAIR PASS bare="+bare.getHealth()+" masked="+masked.getHealth()+" charges used=5");
            shot="61-mask";
        }
        if (a==142) {
            bare.discard(); masked.discard();
            view(p,2.69,3.49,-3.34,0,1.31,-.27);
        }
        if (a==168) shot="62-recovery";
        if (a==183) {
            plant.discard();
            level.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(false,level.getServer());
            p.setGameMode(GameType.SURVIVAL);
            p.connection.teleport(X,y,Z-3.54,0,5);
            p.removeAllEffects(); p.setHealth(p.getMaxHealth()); p.setAbsorptionAmount(0);
            p.getFoodData().setFoodLevel(18); health=p.getHealth();
            p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
            p.setItemInHand(InteractionHand.MAIN_HAND,mask());
            var result=Afterfall.GAS_MASK.get().use(level,p,InteractionHand.MAIN_HAND);
            p.setItemInHand(InteractionHand.MAIN_HAND,result.getObject());
            require(p.getItemBySlot(EquipmentSlot.HEAD).is(Afterfall.GAS_MASK.get()) && p.getMainHandItem().isEmpty(),"mask equip");
            plant=bloom();
            for(int h=0;h<3;h++) for(int z=-1;z<=1;z++) put(2,h,z,Blocks.WAXED_CUT_COPPER);
            covered=npc(Survivor.MEDIC,X+3.79,Z+.5,false);
        }
        if (a<183) return;
        if (second<0 && plant.elapsed()>=0) second=t;
        if (second<0) { require(a<215,"player detection");return; }
        int b=t-second;
        if (b==30) hud=true;
        if (b==65) shot="63-protected";
        if (b==68) {
            var head=p.getItemBySlot(EquipmentSlot.HEAD);
            require(p.getHealth()==health && !p.hasEffect(MobEffects.WEAKNESS) && head.getDamageValue()==2,"player filtered");
            p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
            p.setItemInHand(InteractionHand.MAIN_HAND,head);
        }
        if (b==93) {
            require(p.getHealth()==health-2 && p.hasEffect(MobEffects.WEAKNESS) && p.getMainHandItem().getDamageValue()==2,"held mask counted");
            log("BLOOM PLAYER PASS equipped="+health+" held="+p.getHealth()+" weakness="+p.hasEffect(MobEffects.WEAKNESS));
            shot="64-exposed";
        }
        if (b==98) {
            var last=p.getMainHandItem().copyAndClear();
            last.setDamageValue(GasMask.CAPACITY-1);
            p.setItemSlot(EquipmentSlot.HEAD,last);
        }
        if (b==112) {
            require(p.getHealth()==health-2 && !p.hasEffect(MobEffects.WEAKNESS)
                    && p.getItemBySlot(EquipmentSlot.HEAD).getDamageValue()==GasMask.CAPACITY,"final charge");
            hud=false;
            p.setGameMode(GameType.SPECTATOR);
            view(p,3.28,4.68,-5.64,1.72,1.1,.05);
        }
        if (b==135) {
            require(covered.getHealth()==covered.getMaxHealth() && !covered.hasEffect(MobEffects.WEAKNESS),"covered medic");
            log("BLOOM COVER PASS hp="+covered.getHealth());
            shot="65-cover";
        }
        if (b==145) {
            covered.discard();
            p.setGameMode(GameType.SURVIVAL);
            p.connection.teleport(X,y,Z-3.54,0,5);
            plant.discard(); plant=bloom();
        }
        if (b==205) {
            require(p.getHealth()==health-4 && p.hasEffect(MobEffects.WEAKNESS),"spent mask "+p.getHealth());
            log("BLOOM EXHAUST PASS last="+(health-2)+" spent="+p.getHealth());
            saved=plant.getUUID();
            p.setGameMode(GameType.CREATIVE);
            p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
            p.connection.teleport(12,y,13,0,0);
        }
        if (b==223) BloomGoreProbe.start(absolute,p,plant);
    }
    static void reload() {
        require(level.getEntity(saved) instanceof Bloom b && b.elapsed()<0,"stale cloud after rejoin");
        BloomGoreProbe.reload(saved);
        log("BLOOM RELOAD PASS");
    }
}
