package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class SuppressantItem extends Item {
    SuppressantItem() {
        super(new Properties().stacksTo(8));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        if (!Infection.enabled() || player.isSpectator()) return InteractionResultHolder.pass(stack);
        administer(player, player, stack);
        return InteractionResultHolder.consume(stack);
    }

    static void interact(PlayerInteractEvent.EntityInteract event) {
        var player = event.getEntity();
        if (player.level().isClientSide || !player.isShiftKeyDown() || player.isSpectator()
                || !(event.getTarget() instanceof Villager villager) || !villager.isAlive()
                || !event.getItemStack().is(Afterfall.SUPPRESSANT.get()) || !Infection.enabled()) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.CONSUME);
        administer(player, villager, event.getItemStack());
    }

    private static void administer(Player player, LivingEntity patient, ItemStack dose) {
        if (Infection.suppress(patient) && !player.getAbilities().instabuild) dose.shrink(1);
        player.sendSystemMessage(Component.translatable("message.afterfall.infection.patient",
                patient.getDisplayName(), Infection.report(patient)));
    }
}
