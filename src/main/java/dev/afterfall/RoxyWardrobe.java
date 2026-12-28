package dev.afterfall;

import com.mojang.serialization.Codec;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameRules;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.*;
import net.neoforged.neoforge.event.entity.player.*;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.registries.*;
import static dev.afterfall.RoxyWardrobe.Slot.*;

public final class RoxyWardrobe {
    private static final DeferredRegister<AttachmentType<?>> TYPES =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Afterfall.MOD_ID);
    // Read old cosmetic selections once. Empty equipment must stay empty after reload.
    static final Supplier<AttachmentType<String>> OUTER = TYPES.register("outerwear",
            () -> AttachmentType.builder(() -> "racing").serialize(Codec.STRING)
                    .sync(ByteBufCodecs.STRING_UTF8).build());
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(Afterfall.MOD_ID);
    public enum Slot {
        COAT("coat"), SHIRT("shirt"), PANTS("pants"), SHOES("shoes"), UNDER_TOP("under_top"), UNDER_BOTTOM("under_bottom");
        static Slot[] outfit(){return new Slot[]{COAT,SHIRT,PANTS,SHOES};}
        public final String key;
        final Supplier<AttachmentType<ItemStack>> data, reserve;
        Slot(String key){
            this.key=key;
            reserve=TYPES.register("spare_"+key,()->AttachmentType.builder(()->ItemStack.EMPTY)
                    .serialize(ItemStack.OPTIONAL_CODEC).build());
            data=TYPES.register("worn_"+key,()->AttachmentType.builder(()->ItemStack.EMPTY)
                    .serialize(ItemStack.OPTIONAL_CODEC).sync(ItemStack.OPTIONAL_STREAM_CODEC).build());
        }
        public ItemStack get(Entity e){return e.hasData(data)?e.getData(data):ItemStack.EMPTY;}
        ItemStack spare(Entity e){return e.hasData(reserve)?e.getData(reserve):ItemStack.EMPTY;}
        void stash(Entity e,ItemStack stack){e.setData(reserve,stack);}
        public void put(Entity e, ItemStack stack){e.setData(data,stack);}
    }
    static final Supplier<AttachmentType<Integer>> SEED=TYPES.register("survivor_seed",
            ()->AttachmentType.builder(()->0).serialize(Codec.INT).sync(ByteBufCodecs.VAR_INT).build());
    static final Supplier<AttachmentType<Integer>> FLAGS=TYPES.register("survivor_condition",
            ()->AttachmentType.builder(()->0).serialize(Codec.INT).sync(ByteBufCodecs.VAR_INT).build());
    static final Supplier<AttachmentType<Boolean>> FIT=TYPES.register("body_fit",
            ()->AttachmentType.builder(()->false).serialize(Codec.BOOL).sync(ByteBufCodecs.BOOL).build());
    private static final Supplier<AttachmentType<Boolean>> AVATAR=TYPES.register("roxy_player",
            ()->AttachmentType.builder(()->false).serialize(Codec.BOOL).sync(ByteBufCodecs.BOOL).build());
    public static boolean roxy(Entity owner){
        return owner instanceof Player && owner.hasData(AVATAR) && owner.getData(AVATAR);
    }
    static void choose(Player p,boolean selected){
        p.setData(AVATAR,selected);
    }
    private static final Supplier<AttachmentType<Integer>> IDENTITY=TYPES.register("survivor_identity",
            ()->AttachmentType.builder(()->0).serialize(Codec.INT).sync(ByteBufCodecs.VAR_INT).build());
    static int identity(Entity e){
        return e.hasData(IDENTITY)?e.getData(IDENTITY):SurvivorLook.initial(e);
    }
    public static boolean contoured(Entity owner){
        if(owner.hasData(FIT))return owner.getData(FIT);
        var look=SurvivorLook.of(owner);
        return look==null?matches(owner) || roxy(owner):look.fitted;
    }

    private static final Slot[] SLOTS=Slot.values();
    static final Supplier<Garment> JACKET=piece("racing_jacket",COAT);
    static final Supplier<Garment> HOOD=ITEMS.register("teal_hoodie",()->new Garment(COAT,null,null,true));
    static final Supplier<Garment> TANK=piece("ribbed_tank",SHIRT);
    static final Supplier<Garment> CARGO=piece("cargo_pants",PANTS);
    static final Supplier<Garment> KICKS=piece("high_tops",SHOES);
    private static Supplier<Garment> piece(String id,Slot slot){
        return ITEMS.register(id,()->new Garment(slot));
    }
    static void register(IEventBus bus){
        for(var layer:Inner.values())ITEMS.register(layer.id(),()->new Garment(layer));
        for(var style:Style.values())for(var slot:Slot.outfit())
            ITEMS.register(style.ids[slot.ordinal()],()->new Garment(slot,style));
        for(var h:Hoodie.values())ITEMS.register(h.id,()->new Garment(COAT,null,h));
        TYPES.register(bus);
        ITEMS.register(bus);
        bus.addListener(net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent.class, event->{
            if(event.getTabKey()==CreativeModeTabs.COMBAT)
                for(var item:ITEMS.getEntries())event.accept(item.get());
        });
        var events=NeoForge.EVENT_BUS;
        ClothingAction.register(bus);
        events.addListener(CivilianClothes::trades);
        events.addListener(CivilianClothes::reserveInteraction);
        events.addListener(RoxyWardrobe::convert);
        events.addListener(SurvivorLife::converted);
        events.addListener(SurvivorLife::firstAid);
        events.addListener(SurvivorLife::wounded);
        events.addListener(SurvivorLife::tick);
        events.addListener(SurvivorLife::drops);
        events.addListener(net.neoforged.bus.api.EventPriority.LOWEST,SurvivorLife::death);
        events.addListener(RoxyWardrobe::tick);
        events.addListener(RoxyWardrobe::hurt);
        events.addListener(RoxyWardrobe::drops);
        events.addListener(RoxyWardrobe::clonePlayer);
        events.addListener(RoxyWardrobe::modelCommand);
    }

    private static void modelCommand(RegisterCommandsEvent event){
        var skins=net.minecraft.commands.Commands.literal("skin");
        for(String name:new String[]{"roxy","default"}){
            skins.then(net.minecraft.commands.Commands.literal(name).executes(c->{
                var p=c.getSource().getPlayerOrException();
                choose(p,name.equals("roxy"));
                c.getSource().sendSuccess(()->Component.literal(roxy(p)?"Roxy model selected":"Using your Minecraft skin"),false);
                return 1;
            }));
        }
        event.getDispatcher().register(net.minecraft.commands.Commands.literal("afterfall").then(skins));
    }
    public static boolean eligible(Entity e){
        return (e instanceof Villager || e instanceof ZombieVillager) && !((Mob)e).isBaby();
    }
    public static boolean matches(Entity e){
        return eligible(e) && e.hasCustomName() && "Roxy".equals(e.getCustomName().getString());
    }
    public static String outfit(Entity e){
        var coat=COAT.get(e);
        if(coat.is(HOOD.get()))return "hoodie";
        if(coat.is(JACKET.get()))return "racing";
        return SHIRT.get(e).isEmpty()?"base":"tank";
    }
    static void initialize(Entity e){
        if(!matches(e)||"equipped".equals(e.getData(OUTER)))return;
        for(Slot existing:SLOTS)if(!existing.get(e).isEmpty()){
            e.setData(OUTER,"equipped");
            return;
        }
        String old=e.getData(OUTER);
        e.setData(OUTER,"equipped");
        if(e.getTags().contains("afterfall.alley") && e.getTags().contains("afterfall.roxy_preview")){
            for(var slot:Slot.outfit()){
                var id=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID,Style.ALLEY.ids[slot.ordinal()]);
                slot.put(e,new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id)));
            }
            if(e instanceof ZombieVillager)soil(e,60);
            return;
        }
        if(!old.equals("tank")) COAT.put(e,new ItemStack(old.equals("hoodie")?HOOD.get():JACKET.get()));
        SHIRT.put(e,new ItemStack(TANK.get()));
        PANTS.put(e,new ItemStack(CARGO.get()));
        SHOES.put(e,new ItemStack(KICKS.get()));
        if(e instanceof ZombieVillager)soil(e,60);
    }
    // Only dress an entirely new civilian. An empty slot after this first
    // visit is intentional, even when the survivor has changed form.
    static void civilian(Entity e){
        if(!eligible(e) || matches(e) || e.hasData(IDENTITY))return;
        int seed=SurvivorLook.initial(e);
        e.setData(IDENTITY,seed);
        if(e.hasData(OUTER) && "equipped".equals(e.getData(OUTER)))return;
        for(var slot:SLOTS)if(!slot.get(e).isEmpty() || !slot.spare(e).isEmpty())return;
        var outfit=SurvivorLook.clothes(seed);
        for(var slot:Slot.outfit()){
            var id=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID,outfit.ids[slot.ordinal()]);
            slot.put(e,new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id)));
        }
        if(e instanceof ZombieVillager)soil(e,60);
    }
    /** Explicitly select a named profile without replacing existing clothes. */
    public static void identify(Entity e,SurvivorLook look){
        if(eligible(e) && !e.level().isClientSide)e.setData(IDENTITY,look.ordinal());
    }
    private static void tick(EntityTickEvent.Post event){
        Entity e=event.getEntity();
        if(e.level().isClientSide || !(e instanceof Player || e instanceof Villager || e instanceof ZombieVillager))return;
        if(!(e instanceof Player) && e.tickCount%10==1){initialize(e);civilian(e);}
        if(e.tickCount%2400==0)soil(e,10);
        if(e instanceof Villager v && (v.tickCount+v.getId())%200==0)CivilianClothes.routine(v);
    }
    private static void hurt(LivingDamageEvent.Post event){
        var e=event.getEntity();
        if(event.getNewDamage()<=0 || e.level().isClientSide || !(e instanceof Player || eligible(e)))return;
        for(Slot slot:SLOTS){
            var old=slot.get(e);
            if(old.isEmpty())continue;
            var next=old.copy();
            Garment.setDirt(next,Garment.dirt(next)+25);
            if(event.getSource().getEntity() instanceof LivingEntity)Garment.stain(next);
            Garment.addWear(next,Math.max(1,Math.round(event.getNewDamage())));
            slot.put(e,next);
        }
    }
    static void soil(Entity e,int amount){
        for(Slot slot:SLOTS){
            var old=slot.get(e);
            if(old.isEmpty()||Garment.dirt(old)>=100)continue;
            var next=old.copy();
            Garment.setDirt(next,Garment.dirt(old)+amount);
            slot.put(e,next);
        }
    }
    private static void convert(LivingConversionEvent.Post event){
        var from=event.getEntity();
        var to=event.getOutcome();
        if(eligible(from) && eligible(to) && !matches(from))to.setData(IDENTITY,identity(from));
        if(from.hasData(FIT))to.setData(FIT,from.getData(FIT));
        if(from.hasData(OUTER))to.setData(OUTER,from.getData(OUTER));
        for(Slot slot:SLOTS){
            if(!slot.get(from).isEmpty()){
                slot.put(to,slot.get(from).copy());
                slot.put(from,ItemStack.EMPTY);
            }
            if(!slot.spare(from).isEmpty()){
                slot.stash(to,slot.spare(from).copy());
                slot.stash(from,ItemStack.EMPTY);
            }
        }
    }
    private static boolean keep(Player p){
        return p.level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)||p.isSpectator();
    }
    private static void clonePlayer(PlayerEvent.Clone event){
        if(roxy(event.getOriginal()))choose(event.getEntity(),true);
        if(event.getOriginal().hasData(FIT))event.getEntity().setData(FIT,contoured(event.getOriginal()));
        if(!event.isWasDeath()||keep(event.getOriginal()))
            for(Slot slot:SLOTS)slot.put(event.getEntity(),slot.get(event.getOriginal()).copy());
    }
    private static void drops(LivingDropsEvent event){
        var owner=event.getEntity();
        if(owner instanceof Player p && keep(p))return;
        for(Slot slot:SLOTS){
            var spare=slot.spare(owner);
            if(!spare.isEmpty()){
                event.getDrops().add(new ItemEntity(owner.level(),owner.getX(),owner.getY(),owner.getZ(),spare.copy()));
                slot.stash(owner,ItemStack.EMPTY);
            }
            var stack=slot.get(owner);
            if(stack.isEmpty())continue;
            event.getDrops().add(new ItemEntity(owner.level(),owner.getX(),owner.getY(),owner.getZ(),stack.copy()));
            slot.put(owner,ItemStack.EMPTY);
        }
    }
    static boolean fits(ItemStack stack,Slot slot){
        return stack.isEmpty() || stack.getCount()==1 && stack.getItem() instanceof Garment g && g.slot==slot;
    }

    static void wear(Player p,Slot slot,InteractionHand hand){
        var held=p.getItemInHand(hand);
        if(!fits(held,slot)||held.isEmpty())return;
        var old=slot.get(p);
        slot.put(p,held.copy());
        p.setItemInHand(hand,old);
    }
}
