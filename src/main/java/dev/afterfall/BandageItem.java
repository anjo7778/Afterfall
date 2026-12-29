package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class BandageItem extends Item {
    BandageItem() {
        super(new Properties().stacksTo(8));
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return 40;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide) {
            if (!AfterfallConfig.ALPHA1_OUTBREAK.get()) return InteractionResultHolder.pass(stack);
            if (!Wounds.needsCare(player)) {
                player.displayClientMessage(Component.translatable("message.afterfall.care.healthy"), true);
                return InteractionResultHolder.fail(stack);
            }
            player.displayClientMessage(Component.translatable("message.afterfall.bandage.using"), true);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (!level.isClientSide && entity instanceof Player helper && FieldRescue.treating(helper)) {
            if (!stack.isEmpty() && FieldRescue.complete(helper)) {
                if (!helper.getAbilities().instabuild) stack.shrink(1);
                helper.getCooldowns().addCooldown(this,100);
            }
            return stack;
        }
        if (!level.isClientSide && entity instanceof Player player && !stack.isEmpty()
                && AfterfallConfig.ALPHA1_OUTBREAK.get() && Wounds.treat(player, 2)) {
            if (!player.getAbilities().instabuild) stack.shrink(1);
            player.getCooldowns().addCooldown(this, 100);
            player.displayClientMessage(Component.translatable("message.afterfall.bandage.applied"), true);
        }
        return stack;
    }
}
