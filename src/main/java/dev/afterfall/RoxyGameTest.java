package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import static dev.afterfall.ClothingAction.CURSOR;
import static dev.afterfall.ClothingAction.EQUIP;
import static dev.afterfall.ClothingAction.STORE;
import static dev.afterfall.RoxyWardrobe.*;
import net.minecraft.world.entity.EntityType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class RoxyGameTest {
    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void namedSurvivorKeepsIdentity(GameTestHelper h){
        var actor=h.spawn(EntityType.VILLAGER,0,1,0);
        actor.setCustomName(Component.literal("Mara"));
        civilian(actor);
        h.assertTrue(SurvivorLook.of(actor)==SurvivorLook.MARA && contoured(actor),"named body");
        var shirt=Slot.SHIRT.get(actor).copy();
        Slot.COAT.put(actor,ItemStack.EMPTY);
        actor.setCustomName(null);
        var z=actor.convertTo(EntityType.ZOMBIE_VILLAGER,true);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new net.neoforged.neoforge.event.entity.living.LivingConversionEvent.Post(actor,z));
        civilian(z);
        h.assertTrue(SurvivorLook.of(z)==SurvivorLook.MARA && Slot.COAT.get(z).isEmpty()
                && !shirt.isEmpty() && ItemStack.isSameItemSameComponents(Slot.SHIRT.get(z),shirt),"look changed after infection");
        var human=z.convertTo(EntityType.VILLAGER,false);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new net.neoforged.neoforge.event.entity.living.LivingConversionEvent.Post(z,human));
        civilian(human);
        h.assertTrue(SurvivorLook.of(human)==SurvivorLook.MARA && Slot.COAT.get(human).isEmpty(),"cure reset look");
        h.succeed();
    }
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void playerModelChoice(GameTestHelper helper){
        var p=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var select=new ClothingAction(ClothingAction.MODEL,1);
        var restore=new ClothingAction(ClothingAction.MODEL,0);
        helper.assertTrue(!roxy(p) && !contoured(p),"new player must keep original skin");
        var jacket=new ItemStack(JACKET.get());
        Slot.COAT.put(p,jacket);
        var worn=Slot.COAT.get(p);
        helper.assertTrue(!new ClothingAction(ClothingAction.MODEL,2).apply(p),"invalid choice");
        p.inventoryMenu.setCarried(new ItemStack(Items.STICK));
        helper.assertTrue(!select.apply(p) && !roxy(p),"changed model while carrying a stack");
        p.inventoryMenu.setCarried(ItemStack.EMPTY);
        helper.assertTrue(select.apply(p) && roxy(p) && contoured(p),"model or fit did not switch");
        helper.assertTrue(Slot.COAT.get(p)==worn && Slot.SHIRT.get(p).isEmpty(),"outfit changed");
        var tag=new net.minecraft.nbt.CompoundTag();
        p.saveWithoutId(tag);
        helper.assertTrue(restore.apply(p) && !roxy(p),"failed to restore skin");
        p.load(tag);
        helper.assertTrue(roxy(p) && Slot.COAT.get(p).is(JACKET.get()),"model did not persist");
        new ClothingAction(ClothingAction.FIT,0).apply(p);
        helper.assertTrue(restore.apply(p) && select.apply(p) && !contoured(p),"overwrote explicit fit");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void alleyPreview(GameTestHelper helper) {
        var actor=helper.spawn(EntityType.VILLAGER,0,1,0);
        actor.setCustomName(Component.literal("Roxy"));
        actor.addTag("afterfall.roxy_preview");
        actor.addTag("afterfall.alley");
        RoxyWardrobe.initialize(actor);
        for(var slot:RoxyWardrobe.Slot.outfit()){
            var stack=slot.get(actor);
            helper.assertTrue(Style.of(stack)==Style.ALLEY && Garment.hooded(stack)==(slot==RoxyWardrobe.Slot.COAT),"wrong piece "+slot);
        }
        var coat=RoxyWardrobe.Slot.COAT;
        var raised=Garment.toggle(coat.get(actor));
        helper.assertTrue(Garment.raised(raised),"hood did not lift");
        coat.put(actor,net.minecraft.world.item.ItemStack.EMPTY);
        RoxyWardrobe.initialize(actor);
        helper.assertTrue(coat.get(actor).isEmpty(),"unequipped an Alley jacket and it reappeared");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void roxyKeepsNameThroughConversion(GameTestHelper helper) {
        var survivor = helper.spawn(EntityType.VILLAGER, 0, 1, 0);
        var name = Component.literal("Roxy");
        survivor.setCustomName(name);
        survivor.setData(RoxyWardrobe.OUTER, "hoodie");
        RoxyWardrobe.initialize(survivor);
        RoxyWardrobe.soil(survivor,25);
        var tag = new net.minecraft.nbt.CompoundTag();
        survivor.saveWithoutId(tag);
        RoxyWardrobe.Slot.COAT.put(survivor,net.minecraft.world.item.ItemStack.EMPTY);
        survivor.load(tag);
        helper.assertTrue("hoodie".equals(RoxyWardrobe.outfit(survivor)), "lost outfit on reload");
        var zombie = survivor.convertTo(EntityType.ZOMBIE_VILLAGER, true);
        helper.assertTrue(zombie != null && name.equals(zombie.getCustomName()), "lost Roxy on turning");
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new net.neoforged.neoforge.event.entity.living.LivingConversionEvent.Post(survivor,zombie));
        helper.assertTrue("hoodie".equals(RoxyWardrobe.outfit(zombie)), "lost hoodie on conversion event");
        var cured = zombie.convertTo(EntityType.VILLAGER, false);
        helper.assertTrue(cured != null && name.equals(cured.getCustomName()), "lost Roxy on cure");
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                new net.neoforged.neoforge.event.entity.living.LivingConversionEvent.Post(zombie,cured));
        helper.assertTrue("hoodie".equals(RoxyWardrobe.outfit(cured)), "lost hoodie on cure event");
        helper.assertTrue(Garment.dirt(RoxyWardrobe.Slot.COAT.get(cured))==25,"dirt lost");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void changeWashAndReequip(GameTestHelper helper) {
        var p = helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
        var coat=Slot.COAT;
        p.setItemInHand(hand,new ItemStack(JACKET.get()));
        p.getMainHandItem().use(helper.getLevel(),p,hand);
        helper.assertTrue(coat.get(p).is(RoxyWardrobe.JACKET.get()) && p.getMainHandItem().isEmpty(),"player equip failed");
        RoxyWardrobe.soil(p,50);
        for(int i=0;i<36;i++)p.getInventory().setItem(i,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STONE));
        helper.assertTrue(!new ClothingAction(STORE,0).apply(p) && !coat.get(p).isEmpty(),"full inventory lost coat");
        p.getInventory().clearContent();
        helper.assertTrue(new ClothingAction(STORE,0).apply(p),"failed to store jacket");
        var dirty=p.getMainHandItem();
        var label=Component.literal("Borrowed jacket");
        dirty.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,label);
        helper.assertTrue(Garment.dirt(dirty)==50 && Garment.dirt(Garment.washedCopy(dirty))==0,
                "dirty item or machine output incorrect");
        var pos=new net.minecraft.core.BlockPos(1,1,1);
        var block=net.minecraft.world.level.block.Blocks.WATER_CAULDRON;
        var water=net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL;
        helper.setBlock(pos,block.defaultBlockState().setValue(water,3));
        var abs=helper.absolutePos(pos);
        var hit=new net.minecraft.world.phys.BlockHitResult(abs.getCenter(),net.minecraft.core.Direction.UP,abs,false);
        for(int i=0;i<2;i++)p.getMainHandItem().useOn(new net.minecraft.world.item.context.UseOnContext(p,hand,hit));
        helper.assertTrue(helper.getBlockState(pos).getValue(water)==2,"washing must consume one level exactly once");
        helper.assertTrue(Garment.dirt(p.getMainHandItem())==0 && label.equals(p.getMainHandItem().getHoverName()),"clean item lost its label");
        helper.assertTrue(new ClothingAction(EQUIP,36).apply(p) && label.equals(coat.get(p).getHoverName()),"shift equip lost item");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void inventorySlots(GameTestHelper helper){
        var p=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var menu=p.inventoryMenu;
        menu.setCarried(new ItemStack(JACKET.get()));
        helper.assertTrue(!new ClothingAction(CURSOR,2).apply(p),"wrong slot accepted jacket");
        helper.assertTrue(new ClothingAction(CURSOR,0).apply(p) && menu.getCarried().isEmpty(),"cursor equip");
        menu.setCarried(new ItemStack(HOOD.get()));
        helper.assertTrue(new ClothingAction(CURSOR,0).apply(p) && menu.getCarried().is(JACKET.get()),"lost jacket on swap");
        helper.assertTrue(!new ClothingAction(STORE,0).apply(p),"store with occupied cursor");
        menu.setCarried(ItemStack.EMPTY);
        helper.assertTrue(new ClothingAction(CURSOR,0).apply(p) && menu.getCarried().is(HOOD.get()),"pickup");
        menu.setCarried(ItemStack.EMPTY);
        helper.assertTrue(!new ClothingAction(EQUIP,45).apply(p) && !new ClothingAction(STORE,-1).apply(p),"invalid index");
        menu.getSlot(9).set(new ItemStack(JACKET.get()));
        menu.getSlot(10).set(new ItemStack(HOOD.get()));
        helper.assertTrue(new ClothingAction(EQUIP,9).apply(p) && new ClothingAction(EQUIP,10).apply(p)
            && menu.getSlot(10).getItem().is(JACKET.get()) && Slot.COAT.get(p).is(HOOD.get()),"quick swap");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void giftAndTurn(GameTestHelper helper){
        var p=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var v=helper.spawn(EntityType.VILLAGER,0,1,0);
        p.setPos(v.position());
        v.setCustomName(Component.literal("Roxy"));
        initialize(v);
        var coat=Slot.COAT;
        var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
        p.setShiftKeyDown(true);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
            new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract(p,hand,v));
        helper.assertTrue(p.getMainHandItem().isEmpty() && coat.get(v).is(JACKET.get()),"empty hand stole coat");
        var gift=new ItemStack(HOOD.get());
        Garment.setDirt(gift,50);
        p.setItemInHand(hand,gift);
        int id=Item.getId(HOOD.get());
        helper.assertTrue(CivilianClothes.offer(p,v.getId(),false,id) && p.getMainHandItem().isEmpty(),"gift declined");
        helper.assertTrue(coat.spare(v).is(HOOD.get()) && coat.get(v).is(JACKET.get()),"gift forced a swap");
        p.setItemInHand(hand,new ItemStack(HOOD.get()));
        helper.assertTrue(!CivilianClothes.offer(p,v.getId(),false,id) && p.getMainHandItem().is(HOOD.get()),"refusal lost item");
        Garment.addWear(coat.get(v),60);
        CivilianClothes.choose(v);
        helper.assertTrue(coat.get(v).is(HOOD.get()) && coat.spare(v).is(JACKET.get()),"damage ignored");
        var tag=new net.minecraft.nbt.CompoundTag();
        v.saveWithoutId(tag);
        coat.stash(v,ItemStack.EMPTY);
        v.load(tag);
        helper.assertTrue(coat.spare(v).is(JACKET.get()),"spare lost on load");
        var z=v.convertTo(EntityType.ZOMBIE_VILLAGER,true);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
            new net.neoforged.neoforge.event.entity.living.LivingConversionEvent.Post(v,z));
        helper.assertTrue(coat.get(z).is(HOOD.get()) && coat.spare(z).is(JACKET.get()),"spare lost on conversion");
        helper.assertTrue(!CivilianClothes.offer(p,z.getId(),false,id),"zombie accepted a gift");
        var loot=new java.util.ArrayList<net.minecraft.world.entity.item.ItemEntity>();
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
            new net.neoforged.neoforge.event.entity.living.LivingDropsEvent(z,z.damageSources().generic(),loot,false));
        helper.assertTrue(loot.stream().filter(drop->drop.getItem().getItem() instanceof Garment).count()==5
            && coat.spare(z).isEmpty() && coat.get(z).isEmpty(),"lost clothing loot");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void shepherdSaleAndLaundry(GameTestHelper helper){
        var p=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var v=helper.spawn(EntityType.VILLAGER,0,1,0);
        p.setPos(v.position());
        v.setVillagerData(v.getVillagerData().setProfession(net.minecraft.world.entity.npc.VillagerProfession.SHEPHERD));
        p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(HOOD.get()));
        helper.assertTrue(CivilianClothes.offer(p,v.getId(),true,Item.getId(HOOD.get())) && p.getMainHandItem().is(Items.EMERALD),"sale failed");
        var coat=Slot.COAT;
        var hood=coat.get(v);
        var jacket=new ItemStack(JACKET.get());
        helper.assertTrue(CivilianClothes.score(hood,false,true)>CivilianClothes.score(jacket,false,true)
            && CivilianClothes.score(hood,true,false)<CivilianClothes.score(jacket,true,false),"weather preferences");
        soil(v,50);
        var pos=new net.minecraft.core.BlockPos(1,1,0);
        var water=net.minecraft.world.level.block.LayeredCauldronBlock.LEVEL;
        helper.setBlock(pos,net.minecraft.world.level.block.Blocks.WATER_CAULDRON.defaultBlockState().setValue(water,3));
        helper.assertTrue(!CivilianClothes.washNearby(v),"used private cauldron");
        helper.setBlock(pos.below(),net.minecraft.world.level.block.Blocks.CYAN_WOOL);
        helper.assertTrue(CivilianClothes.washNearby(v) && helper.getBlockState(pos).getValue(water)==2
            && Garment.dirt(coat.get(v))==0,"shared laundry failed");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void collectionsAndFit(GameTestHelper helper){
        var p=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var coat=Slot.COAT;
        helper.assertTrue(!contoured(p),"unexpected default player fit");
        for(var style:Style.values()){
            for(var slot:Slot.outfit()){
                String id=style.ids[slot.ordinal()];
                var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("afterfall",id));
                var stack=new ItemStack(item);
                helper.assertTrue(item instanceof Garment && Style.of(stack)==style && fits(stack,slot),"missing garment "+id);
                p.inventoryMenu.getSlot(9).set(stack);
                helper.assertTrue(new ClothingAction(EQUIP,9).apply(p) && slot.get(p).is(item),"failed to equip "+id);
            }
        }
        soil(p,30);
        var item=coat.get(p);
        helper.assertTrue(new ClothingAction(ClothingAction.FIT,1).apply(p) && contoured(p)
                && coat.get(p)==item && Garment.dirt(item)==30,"changed the item on refit");
        helper.assertTrue(new ClothingAction(ClothingAction.FIT,0).apply(p) && !contoured(p),"could not reset fit");
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void hoodUpAndDown(GameTestHelper helper){
        var p=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        var button=new ClothingAction(ClothingAction.HOOD,0);
        var coat=Slot.COAT;
        coat.put(p,new ItemStack(JACKET.get()));
        helper.assertTrue(!button.apply(p),"non-hooded jacket was changed");
        var ids=new java.util.ArrayList<String>();
        ids.add("teal_hoodie");
        for(var h:Hoodie.values())ids.add(h.id);
        for(var id:ids){
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("afterfall:"+id));
            var stack=new ItemStack(item);
            Garment.setDirt(stack,40);
            Garment.addWear(stack,10);
            var name=Component.literal("My "+id);
            stack.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,name);
            coat.put(p,stack);
            int base=Comfort.warmth(stack);
            helper.assertTrue(base>0 && button.apply(p) && Garment.raised(coat.get(p)) && !Garment.raised(stack),"raise "+id);
            helper.assertTrue(Comfort.warmth(coat.get(p))==base+1,"hood has no warmth");
            var clean=Garment.washedCopy(coat.get(p));
            helper.assertTrue(Garment.raised(clean) && name.equals(clean.getHoverName()) && Garment.wear(clean)==10 && Garment.dirt(clean)==0,"wash "+id);
            helper.assertTrue(button.apply(p) && !Garment.raised(coat.get(p)) && Garment.dirt(coat.get(p))==40,"lower "+id);
        }
        helper.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty")
    public static void thermalLayers(GameTestHelper helper){
        var hot=Comfort.evaluate(30,10,9,false,false);
        var dry=Comfort.evaluate(9,10,9,false,false);
        var wet=Comfort.evaluate(9,10,9,true,false);
        helper.assertTrue(dry.strain()==0 && wet.strain()>0 && hot.strain()>0,"comfort bands");
        helper.assertTrue(Comfort.evaluate(15,10,9,false,true).score()>Comfort.evaluate(15,10,1,false,true).score(),"breathability");
        int summer=0,winter=0;
        for(var style:Style.values())for(String id:style.ids){
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("afterfall:"+id));
            int warmth=Comfort.warmth(new ItemStack(item));
            helper.assertTrue(warmth>0 && item instanceof Garment g && g.fabric.airflow()>=1 && g.fabric.airflow()<=5,"missing comfort "+id);
            if(style.summer())helper.assertTrue(warmth==1 && ((Garment)item).fabric.airflow()>=4,"summer rating "+id);
            if(style.winter())helper.assertTrue(warmth>=3,"cold weather rating "+id);
            if(style==Style.COAST)summer+=warmth;
            if(style==Style.ALPINE)winter+=warmth;
        }
        var player=helper.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        for(var inner:Inner.values()){
            var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("afterfall:"+inner.id()));
            var stack=new ItemStack(item);
            helper.assertTrue(Inner.of(stack)==inner && !fits(stack,Slot.COAT) && Comfort.warmth(stack)>0,"base layer "+inner);
            player.inventoryMenu.getSlot(9).set(stack);
            helper.assertTrue(new ClothingAction(EQUIP,9).apply(player) && inner.slot.get(player).is(item),"equip "+inner);
            soil(player,30);
            helper.assertTrue(Garment.dirt(Garment.washedCopy(inner.slot.get(player)))==0,"wash "+inner);
            helper.assertTrue(new ClothingAction(STORE,inner.slot.ordinal()).apply(player) && inner.slot.get(player).isEmpty(),"store "+inner);
        }
        helper.assertTrue(winter>summer+10,"seasonal loadouts");
        helper.succeed();
    }
}
