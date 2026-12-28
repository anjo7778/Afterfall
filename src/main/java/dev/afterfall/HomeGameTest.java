package dev.afterfall;

import mod.pbj.item.GunItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.gametest.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class HomeGameTest {
    private static Item jelly(String id){
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("pointblank",id));
    }

    private static ItemStack arm(LivingEntity v,String id){
        var stack=new ItemStack(jelly(id));
        var gun=(GunItem)stack.getItem();
        gun.inventoryTick(stack,v.level(),v,0,true);
        GunItem.setAmmo(stack,GunItem.getFireModeInstance(stack),2);
        v.setItemInHand(v instanceof Villager?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND,stack);
        return stack;
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void shareOnlySurplus(GameTestHelper h){
        var from=h.spawn(EntityType.VILLAGER,2,1,4);
        var to=h.spawn(EntityType.VILLAGER,3,1,4);
        arm(from,"mp5");
        arm(to,"glock17");
        var supplies=new SquadLogistics();
        var team=new BuildingSweep.Group(200,to.blockPosition(),null,null);
        var nine=jelly("ammo9mm");
        from.getInventory().setItem(0,new ItemStack(jelly("ammo556"),64));
        h.assertTrue(!supplies.give(team,from,to),"wrong caliber");
        from.getInventory().setItem(1,new ItemStack(nine,32));
        h.assertTrue(supplies.give(team,from,to) && to.getInventory().countItem(nine)==2
                && from.getInventory().countItem(nine)==30,"must keep one MP5 refill");
        h.assertTrue(!supplies.give(team,from,to),"donated last magazine");
        var med=Afterfall.BANDAGE.get();
        from.getInventory().setItem(2,new ItemStack(med,2));
        supplies.collected(from,new ItemStack(med));
        h.assertTrue(supplies.give(team,from,to) && from.getInventory().countItem(med)==1
                && to.getInventory().countItem(med)==1 && !supplies.give(team,to,from),"bandage stock");
        h.assertTrue(supplies.spent(from,new ItemStack(med))==0 && supplies.spent(to,new ItemStack(med))==1,
                "cargo must follow the carrier");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void partialDeliveryPreservesKit(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,3,1,4);
        var cargo=new SquadLogistics();
        h.setBlock(4,1,4,Blocks.BARREL);
        var pos=h.absolutePos(new BlockPos(4,1,4));
        var box=(BarrelBlockEntity)h.getLevel().getBlockEntity(pos);
        for(int i=1;i<box.getContainerSize();i++)box.setItem(i,new ItemStack(Items.DIRT,64));
        box.setItem(0,new ItemStack(Items.TORCH,63));
        v.getInventory().setItem(0,new ItemStack(Items.TORCH,8));
        cargo.collected(v,new ItemStack(Items.TORCH,3));
        h.assertTrue(cargo.unload(v,box)==1 && cargo.unload(v,box)==0 && box.countItem(Items.TORCH)==64,
                "full base lost or duplicated items");
        box.setItem(1,ItemStack.EMPTY);
        h.assertTrue(cargo.unload(v,box)==2 && cargo.unload(v,box)==0 && v.getInventory().countItem(Items.TORCH)==5,
                "personal equipment was deposited");
        v.getInventory().setItem(2,new ItemStack(Items.BREAD,5));
        cargo.collected(v,new ItemStack(Items.BREAD,2));
        v.getInventory().removeItem(2,1);
        box.setItem(2,ItemStack.EMPTY);
        h.assertTrue(cargo.unload(v,box)==1 && v.getInventory().countItem(Items.BREAD)==3,"spent food charged to personal kit");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void noRemoteOrSwappedDelivery(GameTestHelper h){
        for(int x=1;x<8;x++)h.setBlock(x,0,4,Blocks.STONE);
        var v=h.spawn(EntityType.VILLAGER,1,1,4);
        arm(v,"mp5");
        var g=new BuildingSweep.Group(200,v.blockPosition(),null,null);
        g.home=true;
        var cargo=new SquadLogistics();
        var level=h.getLevel();
        var p=h.absolutePos(new BlockPos(7,1,4));
        h.setBlock(7,1,4,Blocks.BARREL);
        h.assertTrue(cargo.bind(level,v.blockPosition(),p),"no route");
        v.getInventory().setItem(0,new ItemStack(Items.BREAD,2));
        cargo.collected(v,new ItemStack(Items.BREAD,2));
        for(int i=0;i<20;i++)h.assertTrue(cargo.returning(level,g,v,false)!=null,"unloaded remotely");
        v.setPos(Vec3.atBottomCenterOf(p.west()));
        for(int i=0;i<16;i++)cargo.returning(level,g,v,false);
        cargo.returning(level,g,v,true);
        for(int i=0;i<8;i++)cargo.returning(level,g,v,false);
        h.setBlock(7,1,4,Blocks.AIR);
        h.setBlock(7,1,4,Blocks.BARREL);
        cargo.returning(level,g,v,false);
        h.assertTrue(g.done && v.getInventory().countItem(Items.BREAD)==2,"unloaded through contact or into replacement");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void headshotRules(GameTestHelper h){
        var z=h.spawn(EntityType.ZOMBIE,4,1,4);
        z.setBaby(false);
        var variant=h.spawn(EntityType.HUSK,6,1,4);
        var rifle=(GunItem)jelly("m4a1");
        var pistol=(GunItem)jelly("glock17");
        z.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
        h.assertTrue(BulletImpact.lethal(z,z.getEyePosition(),pistol)
                && !BulletImpact.lethal(z,z.getBoundingBox().getCenter(),rifle)
                && !BulletImpact.lethal(variant,variant.getEyePosition(),rifle),"head and variant rules");
        z.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
        h.assertTrue(!BulletImpact.lethal(z,z.getEyePosition(),pistol)
                && BulletImpact.lethal(z,z.getEyePosition(),rifle),"helmet caliber rules");
        z.addTag("afterfall.special");
        h.assertTrue(!BulletImpact.lethal(z,z.getEyePosition(),rifle),"special zombie override");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void playerHitscan(GameTestHelper h){
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2,1,4))));
        var stack=arm(p,"glock17");
        var gun=(GunItem)stack.getItem();
        var z=h.spawn(EntityType.ZOMBIE,5,1,4);
        z.setBaby(false);
        z.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
        z.setDeltaMovement(.04,.02,.01);
        var before=z.getDeltaMovement();
        gun.hurtEntity(p,new EntityHitResult(z,z.getBoundingBox().getCenter()),p,stack);
        h.assertTrue(z.isAlive() && z.getHealth()<z.getMaxHealth() && before.equals(z.getDeltaMovement()),"body hit or push");
        gun.hurtEntity(p,new EntityHitResult(z,z.getEyePosition()),p,stack);
        h.assertTrue(!z.isAlive(),"failed to finish during hurt cooldown");
        var other=h.spawn(EntityType.ZOMBIE,6,1,4);
        other.knockback(.4,1,0);
        h.assertTrue(other.getDeltaMovement().x<0,"melee knockback suppressed");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void npcBodyHitKeepsMomentum(GameTestHelper h){
        var v=h.spawn(EntityType.VILLAGER,2,1,4);
        var z=h.spawn(EntityType.ZOMBIE,5,1,4);
        z.setBaby(false);
        var stack=arm(v,"mp5");
        z.setDeltaMovement(.02,.01,-.03);
        var before=z.getDeltaMovement();
        h.assertTrue(ArmedSurvivors.shoot(h.getLevel(),v,z,stack,(GunItem)stack.getItem(),GunItem.getFireModeInstance(stack))
                && z.getHealth()<z.getMaxHealth() && z.isAlive() && before.equals(z.getDeltaMovement()),"NPC bullet impulse");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_support")
    public static void projectileImpacts(GameTestHelper h){
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2,1,4))));
        var stack=arm(p,"glock17");
        var z=h.spawn(EntityType.ZOMBIE,5,1,4);
        z.setBaby(false);
        z.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);
        class Bullet extends mod.pbj.entity.ProjectileBulletEntity {
            Bullet(){
                super(h.getLevel());
                setOwner(p);
                gunStack=stack;
                maxDistance=32;
                initPos=p.getEyePosition();
                damage=2;
                headshotMultiplier=1.25f;
            }
            void impact(Vec3 point){
                setPos(point.add(-2,0,0));
                setDeltaMovement(3,0,0);
                onHitEntity(new EntityHitResult(z,point));
            }
        }
        z.setDeltaMovement(.01,.02,-.03);
        var before=z.getDeltaMovement();
        new Bullet().impact(z.getBoundingBox().getCenter());
        h.assertTrue(z.isAlive() && z.getHealth()<z.getMaxHealth() && before.equals(z.getDeltaMovement()),"projectile impulse");
        new Bullet().impact(z.getEyePosition());
        h.assertTrue(!z.isAlive(),"projectile headshot ignored");
        h.succeed();
    }

    @GameTest(template="dispatch",batch="squad_loot")
    public static void collectForAnotherGuard(GameTestHelper h){
        var level=h.getLevel();
        for(int x=2;x<=6;x++){
            h.setBlock(x,0,4,Blocks.STONE);
            h.setBlock(x,4,4,Blocks.STONE);
        }
        var scout=h.spawn(EntityType.VILLAGER,2,1,4);
        var recipient=h.spawn(EntityType.VILLAGER,5,1,4);
        arm(scout,"mp5");
        arm(recipient,"m4a1");
        var ammo=jelly("ammo556");
        var drop=new net.minecraft.world.entity.item.ItemEntity(level,scout.getX(),scout.getY(),scout.getZ(),new ItemStack(ammo,8));
        drop.setDeltaMovement(Vec3.ZERO);
        drop.setNoPickUpDelay();
        level.addFreshEntity(drop);
        h.assertTrue(BuildingSweep.search(level,java.util.List.of(scout,recipient),scout.blockPosition())==2,"search failed");
        h.runAfterDelay(4,()->h.assertTrue(ArmedSurvivors.work(scout)==SquadSupport.LOOT,
                "scout did not start collecting rifle ammunition"));
        h.runAfterDelay(12,()->{
            h.assertTrue(!drop.isAlive() && scout.getInventory().countItem(ammo)==8
                    && recipient.getInventory().countItem(ammo)==0,"MP5 scout did not collect the rifle rounds");
            BuildingSweep.forget(scout);
            BuildingSweep.forget(recipient);
            h.succeed();
        });
    }
}
