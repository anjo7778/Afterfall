package dev.afterfall;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Change normal approach speed, never force ParCool actions, keys or stamina. */
final class TrailLoad {
    private static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath("afterfall","trail_load");

    static double penalty(boolean bleeding, Fatigue fatigue, int armor) {
        int percent=(bleeding?6:0)+(fatigue==Fatigue.EXHAUSTED?6:fatigue==Fatigue.TIRED?3:0)
                +Math.min(6,Math.max(0,armor-8)/2);
        return -percent/100.0;
    }

    static void update(ServerPlayer player,Fatigue fatigue) {
        var speed=player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed==null) return;
        double amount=AfterfallConfig.ALPHA1_OUTBREAK.get() && player.isAlive() && !player.isPassenger()
                && !player.isSpectator() && !player.getAbilities().invulnerable
                ? penalty(Wounds.remaining(player)>0,fatigue,player.getArmorValue())-ArmorRig.load(player)*.002:0;
        apply(speed,amount);
    }

    static void mob(LivingEntity mob) {
        var speed=mob.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed!=null) apply(speed,AfterfallConfig.ALPHA1_OUTBREAK.get()?-ArmorRig.load(mob)*.002:0);
    }

    private static void apply(net.minecraft.world.entity.ai.attributes.AttributeInstance speed,double amount) {
        var previous=speed.getModifier(ID);
        if (previous!=null && previous.amount()==amount) return;
        if (previous!=null) speed.removeModifier(ID);
        if (amount!=0) speed.addTransientModifier(new AttributeModifier(ID,amount,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    private TrailLoad() {}
}
