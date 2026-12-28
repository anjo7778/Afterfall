package dev.afterfall;

import mod.pbj.item.GunItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class JellyGameTest {
    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void survivorUsesJellyAmmo(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,2,1,4);
        var target=h.spawn(EntityType.ZOMBIE,6,1,4);
        var level=h.getLevel();
        var stack=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("pointblank","glock17")));
        var gun=(GunItem)stack.getItem();
        gun.inventoryTick(stack,level,v,0,true);
        v.setItemInHand(InteractionHand.OFF_HAND,stack);
        var mode=GunItem.getFireModeInstance(stack);
        h.assertTrue(ArmedSurvivors.weapon(v)==stack && mode!=null,"equipped Jelly gun has no mode");
        GunItem.setAmmo(stack,mode,0);
        h.assertTrue(!ArmedSurvivors.shoot(level,v,target,stack,gun,mode),"fired empty");
        var ammo=BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("pointblank","ammo9mm"));
        v.getInventory().setItem(0,new ItemStack(ammo,3));
        h.assertTrue(ArmedSurvivors.transfer(v,stack,gun,mode,17) && GunItem.getAmmo(stack,mode)==3
                && v.getInventory().getItem(0).isEmpty(),"reload did not conserve rounds");
        var friendly=h.spawn(EntityType.VILLAGER,4,1,4);
        h.assertTrue(!ArmedSurvivors.shoot(level,v,target,stack,gun,mode) && GunItem.getAmmo(stack,mode)==3,
                "survivor fired through a friendly");
        friendly.discard();
        float health=target.getHealth();
        h.assertTrue(ArmedSurvivors.shoot(level,v,target,stack,gun,mode)
                && GunItem.getAmmo(stack,mode)==2 && target.getHealth()<health,"shot must expend ammo and damage infected");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void magazineSeatsBeforeFire(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,2,1,4);
        var target=h.spawn(EntityType.ZOMBIE,6,1,4);
        var gunId=ResourceLocation.fromNamespaceAndPath("pointblank","m4a1");
        var item=new ItemStack(BuiltInRegistries.ITEM.get(gunId));
        var gun=(GunItem)item.getItem();
        gun.inventoryTick(item,h.getLevel(),v,0,true);
        var mode=GunItem.getFireModeInstance(item);
        GunItem.setAmmo(item,mode,0);
        v.setItemInHand(InteractionHand.OFF_HAND,item);
        var ammo=gun.getCompatibleAmmo().stream().filter(a->!a.getName().equals("ammocreative")).findFirst().orElseThrow();
        v.getInventory().setItem(0,new ItemStack(ammo,1));
        v.getInventory().setItem(1,new ItemStack(ammo,2));
        var state=new ArmedSurvivors.Action();
        ArmedSurvivors.service(v,state,item,gun,mode,400);
        ArmedSurvivors.service(v,state,item,gun,mode,425);
        h.assertTrue(ArmedSurvivors.pose(v).loading() && GunItem.getAmmo(item,mode)==0
                && v.getInventory().getItem(0).getCount()==1,"ammo changed before seating");
        ArmedSurvivors.service(v,state,item,gun,mode,426);
        h.assertTrue(GunItem.getAmmo(item,mode)==3 && v.getInventory().isEmpty(),"magazine lost rounds");
        h.assertTrue(!ArmedSurvivors.shoot(h.getLevel(),v,target,item,gun,mode),"shot during reload");
        ArmedSurvivors.service(v,state,item,gun,mode,436);
        h.assertTrue(!ArmedSurvivors.pose(v).loading() && GunItem.getAmmo(item,mode)==3,"failed to release magazine grip");
        h.assertTrue(ArmedSurvivors.shoot(h.getLevel(),v,target,item,gun,mode),"could not fire after seating");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void pumpInterruptionConservesShells(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,2,1,4);
        var item=new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("pointblank","m870")));
        var gun=(GunItem)item.getItem();
        gun.inventoryTick(item,h.getLevel(),v,0,true);
        var mode=GunItem.getFireModeInstance(item);
        GunItem.setAmmo(item,mode,0);
        v.setItemInHand(InteractionHand.OFF_HAND,item);
        var shells=BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("pointblank","ammo12gauge"));
        v.getInventory().setItem(0,new ItemStack(shells,3));
        var state=new ArmedSurvivors.Action();
        for(int t=0;t<34;t++){
            ArmedSurvivors.service(v,state,item,gun,mode,700+t);
            int due=t<19?0:t<31?1:2;
            h.assertTrue(GunItem.getAmmo(item,mode)==due && v.getInventory().getItem(0).getCount()==3-due,
                    "incorrect shell timing "+t);
        }
        var replacement=item.copy();
        v.setItemInHand(InteractionHand.OFF_HAND,replacement);
        ArmedSurvivors.service(v,state,replacement,gun,GunItem.getFireModeInstance(replacement),745);
        h.assertTrue(!ArmedSurvivors.pose(v).loading() && v.getInventory().getItem(0).getCount()==1,
                "replaced weapon inherited the pending shell");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void guardPrioritizesExposedReloader(GameTestHelper h){
        var source=h.spawn(EntityType.VILLAGER,1,1,1);
        var friend=h.spawn(EntityType.VILLAGER,6,1,3);
        var attacker=h.spawn(EntityType.ZOMBIE,6,1,5);
        var near=h.spawn(EntityType.ZOMBIE,1,1,5);
        attacker.setTarget(friend);
        h.assertTrue(SquadTactics.priority(source,near,null)<SquadTactics.priority(source,attacker,null),
                "nearest threat should normally take priority");
        h.assertTrue(SquadTactics.priority(source,attacker,friend)<SquadTactics.priority(source,near,friend),
                "guard failed to prioritize the zombie attacking a reloader");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void guardChecksFootingAndRealCover(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,2,1,4);
        var level=h.getLevel();
        for(int x=1;x<=7;x++)for(int z=2;z<=6;z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var beyond=v.position().add(3,0,0);
        h.assertTrue(SquadTactics.walkable(level,v,beyond),"flat route rejected");
        h.setBlock(4,1,4,net.minecraft.world.level.block.Blocks.STONE);
        h.assertTrue(!SquadTactics.walkable(level,v,beyond),"attempted to move through barricade");
        h.assertTrue(SquadTactics.screen(level,v,v.position(),beyond),"barricade was not detected");
        h.setBlock(4,1,4,net.minecraft.world.level.block.Blocks.AIR);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.AIR);
        h.assertTrue(!SquadTactics.walkable(level,v,beyond),"planned route across missing floor");
        h.assertTrue(!SquadTactics.screen(level,v,v.position(),beyond),"open ground counted as cover");
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="dispatch")
    public static void stationaryGuardKeepsAimBetweenScans(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,1,1,4);
        var z=h.spawn(EntityType.ZOMBIE,6,1,4);
        v.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
        var squad=new SquadTactics();
        h.assertTrue(squad.update(h.getLevel(),v,12,false)==z,"failed to acquire target");
        h.assertTrue(squad.update(h.getLevel(),v,12,false)==z && squad.goal==null,"stationary guard lost lock");
        z.discard();
        h.assertTrue(squad.update(h.getLevel(),v,12,false)==null,"guard retained a discarded target");
        h.succeed();
    }
}
