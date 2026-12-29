package dev.afterfall;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class RescueDisplay {
    @SubscribeEvent public static void hold(MovementInputUpdateEvent event) {
        if (!FieldRescue.down(event.getEntity())) return;
        var input=event.getInput();
        input.forwardImpulse=input.leftImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=false;
    }

    @SubscribeEvent public static void draw(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if (p==null || mc.options.hideGui || mc.screen!=null || p.isSpectator()) return;
        LivingEntity patient=FieldRescue.down(p)?p:
                mc.crosshairPickEntity instanceof LivingEntity target && FieldRescue.down(target)?target:null;
        if (patient==null || !patient.isAlive()) return;
        var g=event.getGuiGraphics();
        var time=(FieldRescue.remaining(patient)+19)/20;
        var title=Component.translatable("message.afterfall.rescue.timer",patient.getDisplayName(),time);
        var prompt=Component.translatable("message.afterfall.rescue."+(patient==p?"self":"hint"));
        int x=g.guiWidth()/2, y=12;
        int w=Math.min(x-3,Math.max(mc.font.width(title),mc.font.width(prompt))/2+9);
        g.fill(x-w,y-3,x+w,y+24,0xe3101718);
        g.fill(x-w,y-3,x-w+2,y+24,0xffe56849);
        g.drawCenteredString(mc.font,title,x,y,time<=10?0xffff7a68:0xffffd287);
        g.drawCenteredString(mc.font,prompt,x,y+12,0xfff5f0df);
    }
}
