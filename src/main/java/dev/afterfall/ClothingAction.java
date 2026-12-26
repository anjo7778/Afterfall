package dev.afterfall;

import dev.afterfall.RoxyWardrobe.Slot;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

// The inventory protocol has no target entity or client-provided stack.
// Slot indices 9..44 are the vanilla Survival inventory and hotbar.
public record ClothingAction(int mode, int index) implements CustomPacketPayload {
    public static final int CURSOR=0, STORE=1, EQUIP=2,FIT=3,HOOD=4,MODEL=5;
    private static final Type<ClothingAction> ID=new Type<>(ResourceLocation.fromNamespaceAndPath("afterfall","clothing"));
    private static final StreamCodec<ByteBuf,ClothingAction> CODEC=StreamCodec.composite(
            ByteBufCodecs.VAR_INT,ClothingAction::mode,ByteBufCodecs.VAR_INT,ClothingAction::index,ClothingAction::new);
    @Override public Type<ClothingAction> type(){return ID;}

    static void register(IEventBus bus){
        bus.addListener(RegisterPayloadHandlersEvent.class,event->{
            var registrar=event.registrar("1");
            registrar.playToServer(ID,CODEC,(msg,ctx)->msg.apply(ctx.player()));
            registrar.playToServer(Offer.ID,Offer.CODEC,(msg,ctx)->CivilianClothes.offer(ctx.player(),msg.villager,msg.sale,msg.item));
        });
    }

    public record Offer(int villager,boolean sale,int item) implements CustomPacketPayload {
        static final Type<Offer> ID=new Type<>(ResourceLocation.fromNamespaceAndPath("afterfall","offer_garment"));
        static final StreamCodec<ByteBuf,Offer> CODEC=StreamCodec.composite(
                ByteBufCodecs.VAR_INT,Offer::villager,ByteBufCodecs.BOOL,Offer::sale,
                ByteBufCodecs.VAR_INT,Offer::item,Offer::new);
        @Override public Type<Offer> type(){return ID;}
    }

    boolean apply(Player p){
        var menu=p.inventoryMenu;
        if(!p.isAlive() || p.isSpectator() || p.containerMenu!=menu)return false;
        var carried=menu.getCarried();
        if(mode==HOOD){
            var coat=Slot.COAT.get(p);
            if(!carried.isEmpty() || index!=0 || !Garment.hooded(coat))return false;
            Slot.COAT.put(p,Garment.toggle(coat));
            return true;
        }
        if(mode==MODEL){
            if(!carried.isEmpty() || index<0 || index>1)return false;
            RoxyWardrobe.choose(p,index==1);
            return true;
        }
        if(mode==FIT){
            if(!carried.isEmpty() || index<0 || index>1)return false;
            p.setData(RoxyWardrobe.FIT,index==1);
            return true;
        }
        if(mode==EQUIP){
            if(!carried.isEmpty() || index<9 || index>44)return false;
            var source=menu.getSlot(index);
            var item=source.getItem();
            if(!source.mayPickup(p) || !(item.getItem() instanceof Garment g) || item.getCount()!=1)return false;
            var old=g.slot.get(p);
            g.slot.put(p,item.copy());
            source.setByPlayer(old);
        } else {
            if(index<0 || index>=Slot.values().length)return false;
            var slot=Slot.values()[index];
            var worn=slot.get(p);
            if(mode==STORE){
                int free=p.getInventory().getFreeSlot();
                if(free<0 || !carried.isEmpty() || worn.isEmpty())return false;
                slot.put(p,ItemStack.EMPTY);
                p.getInventory().setItem(free,worn);
            }else if(mode==CURSOR){
                if(!RoxyWardrobe.fits(carried,slot) || carried.isEmpty() && worn.isEmpty())return false;
                slot.put(p,carried.copy());
                menu.setCarried(worn);
            }else return false;
        }
        menu.broadcastChanges();
        return true;
    }
}
