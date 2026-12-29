package dev.afterfall;

import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class ArmorGameTest {
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void independentPlates(GameTestHelper h) {
        var level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"isolated fixture only");
        var flag=AfterfallConfig.ALPHA1_OUTBREAK;
        boolean old=flag.get();
        var npc=h.spawnWithNoFreeWill(Population.HUMAN.get(),2,1,2);
        var zombie=h.spawnWithNoFreeWill(Population.ZOMBIE.get(),4,1,2);
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        p.moveTo(npc.position());
        try {
            flag.set(true);
            float previous=10;
            var bases=List.of(Items.STRING,Items.LEATHER,Items.IRON_INGOT,Items.IRON_BLOCK,Items.IRON_BLOCK,Items.DIAMOND_BLOCK);
            for (var r:PlateItem.Rating.values()) {
                var m=new ItemStack(r.repair);
                var e=ItemStack.EMPTY;
                var input=CraftingInput.of(3,3,List.of(e,m,e,m,new ItemStack(bases.get(r.ordinal())),m,e,m,e));
                var recipe=level.getRecipeManager().getRecipeFor(RecipeType.CRAFTING,input,level).orElseThrow().value();
                h.assertTrue(recipe.assemble(input,level.registryAccess()).is(r.item.get()),"wrong recipe "+r);
                float damage=Protection.rated(10,r.durability,r.durability,r,false,false).damage();
                h.assertTrue(damage<previous && Protection.rated(10,r.durability,r.durability,r,true,false).damage()>damage
                        && Protection.rated(10,r.durability,r.durability,r,false,true).damage()>damage,"rating "+r);
                previous=damage;
            }
            for (LivingEntity target:List.<LivingEntity>of(p,npc,zombie)) {
                for (var zone:ArmorZone.values()) ArmorRig.set(target,zone,PlateItem.Rating.CERAMIC.stack());
                h.assertTrue(ArmorRig.load(target)==40,"load");
                var original=PlateSync.snapshot(target,false).slots();
                for (var zone:ArmorZone.values()) {
                    h.assertTrue(!ArmorRig.get(target,zone).isDamaged(),"shared wear "+zone);
                    ArmorRig.absorb(target,zone,200,false,false);
                    h.assertTrue(ArmorRig.get(target,zone).isEmpty(),"broken plate "+zone);
                    int index=zone.ordinal();
                    h.assertTrue(ArmorRig.load(target)==40-4*(index+1) && ArmorRig.appearance(target)[index]==0
                            && original[index]==((4<<8)|54),"stale load or mutated prior packet "+zone);
                }
            }
            var insert=PlateItem.Rating.TACTICAL.stack();
            h.assertTrue(!ArmorRig.fit(p,npc,ArmorZone.LEFT,insert),"unowned squad");
            npc.squad.command(p,false,null);
            h.assertTrue(ArmorRig.fit(p,npc,ArmorZone.LEFT,insert) && insert.isEmpty(),"fit");
            h.assertTrue(ArmorRig.exposure(npc,ArmorZone.LEFT,100)==48 && ArmorRig.exposure(npc,ArmorZone.RIGHT,100)==100,"risk");
            ArmorRig.absorb(npc,ArmorZone.LEFT,6,false,false);
            int left=ArmorZone.LEFT.ordinal();
            h.assertTrue((ArmorRig.appearance(npc)[left]&255)<40 && ArmorRig.load(npc)==3,"wear summary");
            var material=new ItemStack(Items.COPPER_INGOT);
            p.setItemInHand(InteractionHand.MAIN_HAND,material);
            h.assertTrue(ArmorRig.repair(p,npc,ArmorZone.LEFT) && material.isEmpty()
                    && !ArmorRig.get(npc,ArmorZone.LEFT).isDamaged(),"repair");
            h.assertTrue(ArmorRig.appearance(npc)[left]==((3<<8)|40),"stale repair");
            h.assertTrue(ArmorRig.remove(p,npc,ArmorZone.LEFT) && ArmorRig.load(npc)==0,"remove");
            npc.yBodyRot=0;
            ArmorRig.set(npc,ArmorZone.FRONT,PlateItem.Rating.COMPOSITE.stack());
            ArmorRig.set(npc,ArmorZone.BACK,PlateItem.Rating.SOFT.stack());
            var arrow=EntityType.ARROW.create(level);
            arrow.setPos(npc.getX(),npc.getY()+npc.getBbHeight()*.5,npc.getZ()+1);
            arrow.setDeltaMovement(0,0,-2);
            npc.hurt(level.damageSources().arrow(arrow,p),6);
            h.assertTrue(ArmorRig.get(npc,ArmorZone.FRONT).isDamaged()
                    && !ArmorRig.get(npc,ArmorZone.BACK).isDamaged(),"directional projectile damage");
            var appearance=ArmorRig.appearance(npc);
            ArmorRig.set(zombie,ArmorZone.LEFT,PlateItem.Rating.SOFT.stack());
            h.assertTrue(ArmorRig.load(zombie)==2,"prior gear");
            ArmorRig.transfer(npc,zombie);
            h.assertTrue(ArmorRig.load(npc)==0 && ArmorRig.load(zombie)==8
                    && java.util.Arrays.equals(appearance,ArmorRig.appearance(zombie)),"stale conversion");
            var root=zombie.getPersistentData();
            root.put("afterfall:plates_v1",root.getCompound("afterfall:plates_v1").copy());
            h.assertTrue(ArmorRig.load(zombie)==8 && java.util.Arrays.equals(appearance,ArmorRig.appearance(zombie)),
                    "reloaded summary");
        } finally {
            flag.set(old);
            npc.discard();
            zombie.discard();
        }
        h.succeed();
    }
}
