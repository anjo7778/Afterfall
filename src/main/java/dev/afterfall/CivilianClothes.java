package dev.afterfall;

import dev.afterfall.RoxyWardrobe.Slot;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.neoforged.neoforge.event.village.VillagerTradesEvent;

// The spare slots are persisted server-side. They never appear in a player's equipment screen.
final class CivilianClothes {
    private static final Slot[] SLOTS=Slot.values();
    private CivilianClothes(){}

    // The client opens a confirmation prompt. Prevent vanilla trading from replacing it.
    static void reserveInteraction(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract e){
        var p=e.getEntity();
        if(!p.level().isClientSide && p.isShiftKeyDown() && p.mayBuild() && !p.isSpectator()
                && e.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND
                && p.getMainHandItem().getItem() instanceof Garment && e.getTarget() instanceof Villager v && !v.isBaby()){
            e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            e.setCanceled(true);
        }
    }

    static void trades(VillagerTradesEvent event){
        if(event.getType()!=VillagerProfession.SHEPHERD)return;
        event.getTrades().get(2).add((vendor,random)->new MerchantOffer(new ItemCost(Items.EMERALD,4),
                new ItemStack(random.nextBoolean()?RoxyWardrobe.HOOD.get():RoxyWardrobe.JACKET.get()),3,5,.05f));
    }

    static boolean offer(Player p,int id,boolean sale,int expectedItem){
        if(!p.isAlive() || p.isSpectator() || !p.mayBuild() || p.containerMenu!=p.inventoryMenu ||
                !(p.level().getEntity(id) instanceof Villager v) || v.isBaby() || !v.isAlive() ||
                p.distanceToSqr(v)>16 || !p.hasLineOfSight(v))return false;
        var item=p.getMainHandItem();
        if(!(item.getItem() instanceof Garment g) || item.getCount()!=1 || Item.getId(g)!=expectedItem)return false;
        if(sale && (v.getVillagerData().getProfession()!=VillagerProfession.SHEPHERD ||
                Garment.dirt(item)>0 || Garment.wear(item)>0 || p.isCreative()))return false;
        RoxyWardrobe.initialize(v);
        if(!available(v) || !g.slot.spare(v).isEmpty()){
            p.displayClientMessage(Component.literal("Offer declined. You kept your clothing."),true);
            return false;
        }
        g.slot.stash(v,item.copy());
        p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,sale?new ItemStack(Items.EMERALD):ItemStack.EMPTY);
        choose(v);
        p.displayClientMessage(Component.literal(sale?"Sold for one emerald.":"Gift accepted."),true);
        return true;
    }

    private static boolean available(Villager v){
        return !v.isBaby() && v.isAlive() && !v.isTrading() && !v.isSleeping() && !CivilianAlerts.inDanger(v);
    }

    static void routine(Villager v){
        if(v.isNoAi() || !available(v))return;
        boolean owns=false;
        for(var slot:SLOTS)if(!slot.get(v).isEmpty() || !slot.spare(v).isEmpty()){owns=true;break;}
        if(!owns)return;
        if((v.tickCount+v.getId())%1200==0)washNearby(v);
        choose(v);
    }

    static void choose(Villager v){
        var level=v.level();
        var pos=v.blockPosition();
        boolean wet=level.isRainingAt(pos);
        boolean cold=level.getBiome(pos).value().coldEnoughToSnow(pos);
        int climate=Comfort.read(v).climate();
        for(var slot:SLOTS){
            var spare=slot.spare(v);
            if(spare.isEmpty())continue;
            var current=slot.get(v);
            if(current.isEmpty() || climateScore(spare,wet,cold,climate)>climateScore(current,wet,cold,climate)){
                slot.stash(v,current);
                slot.put(v,spare);
            }
        }
    }

    static int climateScore(ItemStack item,boolean wet,boolean cold,int climate){
        int insulation=Comfort.warmth(item);
        return score(item,wet,cold)+(climate<=12?4*insulation:climate>=23?-5*insulation:0);
    }

    static int score(ItemStack item,boolean wet,boolean cold){
        int protection=0;
        if(wet && item.is(RoxyWardrobe.JACKET.get()))protection=35;
        else if(cold && item.is(RoxyWardrobe.HOOD.get()))protection=35;
        var style=Style.of(item);
        if(style!=null && item.getItem() instanceof Garment g && g.slot==Slot.COAT){
            if(wet && (style==Style.STORM || style.winter() && g.fabric.shell()))protection=55;
            else if(cold && (style==Style.ALPINE || style.winter()))protection=55;
            else if(cold && style==Style.LOUNGE)protection=20;
        }
        return protection-Garment.dirt(item)-2*Garment.wear(item);
    }

    // Cyan wool marks a shared laundry cauldron. Ordinary cauldrons stay private.
    static boolean washNearby(Villager v){
        var level=v.level();
        if(!level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING))return false;
        for(var slot:SLOTS){
            for(int i=0;i<2;i++){
                var item=i==0?slot.get(v):slot.spare(v);
                if(Garment.dirt(item)<25)continue;
                var clean=Garment.washedCopy(item);
                if(clean.isEmpty())continue;
                for(var pos:BlockPos.betweenClosed(v.blockPosition().offset(-1,0,-1),v.blockPosition().offset(1,0,1))){
                    var state=level.getBlockState(pos);
                    if(!state.is(Blocks.WATER_CAULDRON) || !level.getBlockState(pos.below()).is(Blocks.CYAN_WOOL))continue;
                    LayeredCauldronBlock.lowerFillLevel(state,level,pos);
                    if(i==0)slot.put(v,clean);
                    else slot.stash(v,clean);
                    return true;
                }
                return false;
            }
        }
        return false;
    }
}
