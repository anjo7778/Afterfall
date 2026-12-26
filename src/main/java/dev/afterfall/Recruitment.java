package dev.afterfall;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class Recruitment {
    private Recruitment() {}

    static void interact(PlayerInteractEvent.EntityInteract event) {
        var player = event.getEntity();
        if (!(player.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !AfterfallConfig.ALPHA4_SETTLEMENTS.get() || event.getHand() != InteractionHand.MAIN_HAND
                || !player.isShiftKeyDown() || !player.getMainHandItem().is(Items.EMERALD)
                || !player.getOffhandItem().isEmpty() || !player.isAlive() || player.isSpectator()
                || !(event.getTarget() instanceof AbstractVillager villager)
                || (!(villager instanceof Responder) && villager.getType() != EntityType.VILLAGER)
                || villager.level() != level) return;
        if (villager instanceof Responder && !Responder.enabled()) return;

        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.CONSUME);
        boolean reachable = player.canInteractWithEntity(villager, 0) && player.hasLineOfSight(villager);
        if (!reachable || (villager instanceof Villager civilian
                && (civilian.getVillagerData().getProfession() != VillagerProfession.NONE
                    || !LocalResponders.safe(level, civilian)))) {
            player.sendSystemMessage(Component.translatable(villager instanceof Responder
                    ? "message.afterfall.recruit.busy" : "message.afterfall.recruit.ineligible"));
            return;
        }
        var result = SettlementData.offer(villager, player.getUUID());
        String key = "message.afterfall.recruit." + result.name().toLowerCase(Locale.ROOT);
        switch (result) {
            case JOINED, FOUNDED -> {
                var survivor = SettlementData.resolve(villager).orElseThrow();
                if (!player.getAbilities().instabuild) player.getMainHandItem().shrink(1);
                var role = Component.translatable("role.afterfall." + survivor.role().name().toLowerCase(Locale.ROOT));
                player.sendSystemMessage(Component.translatable(key, role));
            }
            case UNAVAILABLE -> player.sendSystemMessage(Component.translatable(villager instanceof Responder
                    ? "message.afterfall.recruit.busy" : key));
            default -> player.sendSystemMessage(Component.translatable(key));
        }
    }
}
