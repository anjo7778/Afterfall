package dev.afterfall;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LayeredCauldronBlock;

public final class Garment extends Item {
    final RoxyWardrobe.Slot slot;
    final Style style;
    final Hoodie hoodie;
    final Inner inner;
    final boolean fleece;
    final Comfort.Fabric fabric;
    private static final String SOIL="afterfall_dirt";
    Garment(RoxyWardrobe.Slot slot){this(slot,null);}
    Garment(RoxyWardrobe.Slot slot,Style style){this(slot,style,null);}
    Garment(RoxyWardrobe.Slot slot,Style style,Hoodie hoodie){this(slot,style,hoodie,false);}
    Garment(Inner inner){this(inner.slot,null,null,false,inner);}
    Garment(RoxyWardrobe.Slot slot,Style style,Hoodie hoodie,boolean fleece){this(slot,style,hoodie,fleece,null);}
    private Garment(RoxyWardrobe.Slot slot,Style style,Hoodie hoodie,boolean fleece,Inner inner){
        
        super(new Properties().stacksTo(1));
        this.slot=slot;
        this.inner=inner;
        this.style=style;
        this.hoodie=hoodie;
        this.fleece=fleece;
        this.fabric=Comfort.fabric(this);
    }
    public static boolean hooded(ItemStack stack){
        return stack.getItem() instanceof Garment g && (g.fleece || g.hoodie!=null || g.style==Style.ALLEY && g.slot==RoxyWardrobe.Slot.COAT);
    }
    public static boolean raised(ItemStack stack){
        return hooded(stack) && stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getBoolean("afterfall_hood_up");
    }
    static ItemStack toggle(ItemStack stack){
        if(!hooded(stack))return stack;
        var copy=stack.copy();
        boolean up=raised(stack);
        CustomData.update(DataComponents.CUSTOM_DATA,copy,t->{
            if(up)t.remove("afterfall_hood_up"); else t.putBoolean("afterfall_hood_up",true);
        });
        return copy;
    }
    public static int dirt(ItemStack stack){
        return stack.has(DataComponents.CUSTOM_DATA)?
                Math.clamp(stack.get(DataComponents.CUSTOM_DATA).copyTag().getInt(SOIL),0,100):0;
    }
    public static int wear(ItemStack stack){
        return stack.has(DataComponents.CUSTOM_DATA)?
                Math.clamp(stack.get(DataComponents.CUSTOM_DATA).copyTag().getInt("afterfall_wear"),0,100):0;
    }
    public static boolean bloody(ItemStack stack){
        return stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag().getBoolean("afterfall_blood");
    }
    static void stain(ItemStack stack){
        CustomData.update(DataComponents.CUSTOM_DATA,stack,t->t.putBoolean("afterfall_blood",true));
    }
    static void addWear(ItemStack stack,int damage){
        int value=Math.clamp(wear(stack)+damage,0,100);
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->tag.putInt("afterfall_wear",value));
    }
    static void setDirt(ItemStack stack,int value){
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
            if(value<=0)tag.remove(SOIL);
            else tag.putInt(SOIL,Math.min(100,value));
        });
    }
    // Machines can simulate the output before committing water, power and input.
    public static ItemStack washedCopy(ItemStack input){
        if(!(input.getItem() instanceof Garment)||dirt(input)==0)return ItemStack.EMPTY;
        ItemStack clean=input.copy();
        setDirt(clean,0);
        CustomData.update(DataComponents.CUSTOM_DATA,clean,t->t.remove("afterfall_blood"));
        return clean;
    }
    @Override public InteractionResult useOn(UseOnContext ctx){
        var level=ctx.getLevel();
        var pos=ctx.getClickedPos();
        var state=level.getBlockState(pos);
        if(!state.is(Blocks.WATER_CAULDRON))return InteractionResult.PASS;
        var player=ctx.getPlayer();
        if(player==null||!player.mayBuild()||!level.mayInteract(player,pos))return InteractionResult.FAIL;
        var clean=washedCopy(ctx.getItemInHand());
        if(!level.isClientSide){
            if(!clean.isEmpty()){
                LayeredCauldronBlock.lowerFillLevel(state,level,pos);
                player.setItemInHand(ctx.getHand(),clean);
            }
            player.displayClientMessage(Component.literal(clean.isEmpty()?"Already clean":"Washed"),true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    @Override public InteractionResultHolder<ItemStack> use(Level level,Player player,InteractionHand hand){
        if(!level.isClientSide && !player.isSpectator() && player.isAlive())
            RoxyWardrobe.wear(player,slot,hand);
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand),level.isClientSide);
    }
    @Override public void appendHoverText(ItemStack stack,TooltipContext ctx,List<Component> lines,TooltipFlag flag){
        if(hooded(stack))lines.add(Component.literal(raised(stack)?"Hood up • Right-click worn slot to lower":"Hood down • Right-click worn slot to raise"));
        lines.add(Component.literal("Warmth +"+Comfort.warmth(stack)+"   Breathability "+fabric.airflow()+"/5"+(fabric.shell()?"   Rain shell":"")).withStyle(net.minecraft.ChatFormatting.AQUA));
        lines.add(Component.literal("Dirt "+dirt(stack)+"%   Wear "+wear(stack)+"%"));
        lines.add(Component.literal("Use to wear • Crouch-use to offer to a villager"));
        lines.add(Component.literal("Wash in a water cauldron"));
    }
}
