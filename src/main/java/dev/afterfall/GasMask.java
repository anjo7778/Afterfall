package dev.afterfall;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

/** The standalone helmet has a built-in cartridge. North gear carries a separate socketed item. */
final class GasMask extends Item implements Equipable {
    static final int CAPACITY=180;
    private static final ResourceLocation MASK=ResourceLocation.fromNamespaceAndPath("afnorth","gas_mask");
    private static final ResourceLocation HOOD=ResourceLocation.fromNamespaceAndPath("afnorth","sealed_hood");
    private static final ResourceLocation FILTER=ResourceLocation.fromNamespaceAndPath("afnorth","filter");
    private static final String SOCKET="afnorth_filter";
    GasMask() { super(new Properties().durability(CAPACITY)); }
    @Override public EquipmentSlot getEquipmentSlot() { return EquipmentSlot.HEAD; }

    @Override public void appendHoverText(ItemStack stack,TooltipContext context,List<Component> lines,TooltipFlag flags) {
        lines.add(Component.translatable("message.afterfall.mask.charge",CAPACITY-stack.getDamageValue(),CAPACITY));
        lines.add(Component.translatable("message.afterfall.mask.fit"));
        lines.add(Component.translatable("message.afterfall.mask.refill"));
    }
    @Override public InteractionResultHolder<ItemStack> use(Level level,Player p,InteractionHand hand) {
        ItemStack mask=p.getItemInHand(hand);
        ItemStack other=p.getItemInHand(hand==InteractionHand.MAIN_HAND?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
        if (p.isShiftKeyDown() && other.is(Items.CHARCOAL) && mask.isDamaged()) {
            if (!level.isClientSide) {
                if (!p.isCreative()) other.shrink(1);
                mask.setDamageValue(0);
                p.displayClientMessage(Component.translatable("message.afterfall.mask.charge",CAPACITY,CAPACITY),true);
            }
            return InteractionResultHolder.sidedSuccess(mask,level.isClientSide);
        }
        return swapWithEquipmentSlot(this,level,p,hand);
    }
    @Override public InteractionResult interactLivingEntity(ItemStack stack,Player p,LivingEntity target,InteractionHand hand) {
        if (!(target instanceof Survivor s) || !s.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) return InteractionResult.PASS;
        if (!p.level().isClientSide) {
            if (!ArmorRig.authorized(p,s)) return InteractionResult.FAIL;
            s.setItemSlot(EquipmentSlot.HEAD,stack.copyWithCount(1));
            s.setDropChance(EquipmentSlot.HEAD,1);
            if (!p.isCreative()) stack.shrink(1);
        }
        return InteractionResult.sidedSuccess(p.level().isClientSide);
    }

    private static boolean is(ItemStack item,ResourceLocation id) {
        return !item.isEmpty() && item.getCount()==1 && id.equals(BuiltInRegistries.ITEM.getKey(item.getItem()));
    }
    // Return charges remaining AFTER filtering. Zero still protects the final pulse.
    private static int spend(ItemStack stack) {
        if (!stack.isDamageableItem() || stack.getDamageValue()>=stack.getMaxDamage()) return -1;
        stack.setDamageValue(stack.getDamageValue()+1);
        return stack.getMaxDamage()-stack.getDamageValue();
    }
    static int filter(LivingEntity wearer) {
        var head=wearer.getItemBySlot(EquipmentSlot.HEAD);
        if (head.is(Afterfall.GAS_MASK.get())) return spend(head);
        if (is(head,HOOD)) return filterSocket(wearer,head);
        if (!(wearer instanceof ServerPlayer player) || !BuiltInRegistries.ITEM.containsKey(MASK)) return -1;
        // North's authoritative face slot. Keep gear and unrelated custom components intact.
        var gear=player.getPersistentData().getCompound("PlayerPersisted").getCompound("AfterfallV3");
        if (!gear.contains("i92")) return -1;
        var face=ItemStack.parseOptional(player.registryAccess(),gear.getCompound("i92"));
        if (!is(face,MASK)) return -1;
        int left=filterSocket(player,face);
        if (left>=0) gear.put("i92",face.save(player.registryAccess()));
        return left;
    }
    private static int filterSocket(LivingEntity wearer,ItemStack host) {
        var tag=host.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        if (!tag.contains(SOCKET)) return -1;
        var cartridge=ItemStack.parseOptional(wearer.registryAccess(),tag.getCompound(SOCKET));
        if (!is(cartridge,FILTER)) return -1;
        int left=spend(cartridge);
        if (left>=0) CustomData.update(DataComponents.CUSTOM_DATA,host,
                data->data.put(SOCKET,cartridge.save(wearer.registryAccess())));
        return left;
    }
}
