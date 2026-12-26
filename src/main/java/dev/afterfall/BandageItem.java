package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class BandageItem extends Item {
    private static final int APPLY_TICKS = 40;

    BandageItem() {
        super(new Properties().stacksTo(8));
    }

    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return APPLY_TICKS;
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
    public void onUseTick(Level level, LivingEntity entity, ItemStack stack, int remaining) {
        if (level.isClientSide || !(entity instanceof Player player) || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        int elapsed = APPLY_TICKS - remaining;
        if (elapsed > 0 && remaining > 0 && elapsed % (APPLY_TICKS / 4) == 0) {
            player.displayClientMessage(Component.translatable("message.afterfall.bandage.progress",
                    elapsed * 100 / APPLY_TICKS), true);
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int remaining) {
        if (!level.isClientSide && remaining > 0 && entity instanceof Player player
                && AfterfallConfig.ALPHA1_OUTBREAK.get()) {
            player.displayClientMessage(Component.translatable("message.afterfall.bandage.interrupted"), true);
        }
    }

    @Override
    public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
        if (!level.isClientSide && entity instanceof Player player && !stack.isEmpty()
                && AfterfallConfig.ALPHA1_OUTBREAK.get() && Wounds.treat(player, 2)) {
            if (!player.getAbilities().instabuild) stack.shrink(1);
            player.getCooldowns().addCooldown(this, 100);
            level.playSound(null, player.blockPosition(), SoundEvents.WOOL_PLACE, SoundSource.PLAYERS, 0.45F, 1.2F);
            player.displayClientMessage(Component.translatable("message.afterfall.bandage.applied"), true);
        }
        return stack;
    }
}
