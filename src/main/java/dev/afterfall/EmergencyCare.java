package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class EmergencyCare {
    private EmergencyCare() {}

    static void villagerDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        if (isCivilianLoss(event)) {
            var victim = event.getEntity();
            RegionalOutbreak.get(level).recordLoss(victim instanceof Responder staff ? staff.district()
                    : District.at(victim.getBlockX(), victim.getBlockZ()));
        }
    }

    static boolean isCivilianLoss(LivingDeathEvent event) {
        return !event.isCanceled() && (event.getEntity() instanceof Villager
                || (event.getEntity() instanceof Responder && Responder.enabled()))
                && event.getSource().getEntity() instanceof Zombie;
    }

    static void interact(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        if (!(player.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !AfterfallConfig.ALPHA1_OUTBREAK.get() || !requestsCare(event)) return;

        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.CONSUME);
        if (event.getTarget() instanceof AbstractVillager patient && Infection.offDuty(patient)) {
            player.sendSystemMessage(Component.translatable("message.afterfall.care.off_duty"));
            return;
        }
        if (event.getTarget() instanceof Responder responder && !responder.onDuty()) {
            player.sendSystemMessage(Component.translatable("message.afterfall.staff.unavailable"));
            return;
        }
        if (event.getTarget() instanceof AbstractVillager clinician && !LocalResponders.safe(level, clinician)) {
            player.sendSystemMessage(Component.translatable("message.afterfall.care.danger"));
            return;
        }
        var district = event.getTarget() instanceof Responder staff ? staff.district()
                : District.at(event.getTarget().getBlockX(), event.getTarget().getBlockZ());
        var data = RegionalOutbreak.get(level);
        String result = treat(player, data, level.getSeed(), district);
        player.sendSystemMessage(Component.translatable("message.afterfall.care." + result));
    }

    static boolean requestsCare(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        return event.getHand() == InteractionHand.MAIN_HAND && player.isShiftKeyDown()
                && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()
                && player.isAlive() && !player.isSpectator()
                && event.getTarget() instanceof AbstractVillager villager && villager.isAlive()
                && !villager.isBaby() && !villager.isTrading()
                && LocalResponders.provides(villager, true);
    }

    static String treat(Player player, RegionalOutbreak data, long seed, District district) {
        if (!data.readable()) return "unavailable";
        District.Report report = data.report(seed, district);
        if (report.stage() == District.Stage.OFFLINE) return "closed";
        if (report.aid() == 0) return "empty";
        if (!Wounds.needsCare(player)) return "healthy";
        if (!Wounds.treat(player, 4)) return "failed";
        data.useAid(seed, district);
        return "treated";
    }
}
