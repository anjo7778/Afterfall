package dev.afterfall;

import com.mojang.math.Axis;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

/** The server owns the capture. No skin swaps or persistent visibility changes. */
@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class GutmawLift {
    private static Gutmaw holder(LivingEntity actor) {
        for (var maw:actor.level().getEntitiesOfClass(Gutmaw.class,actor.getBoundingBox().inflate(3),
                g->g.isAlive() && g.captive()==actor.getId() && (g.mode()==Gutmaw.GULP || g.mode()==Gutmaw.INSIDE)))
            return maw;
        return null;
    }
    static boolean render(LivingEntity actor,RenderLivingEvent.Pre<?,?> event) {
        Gutmaw maw=holder(actor);
        if (maw==null) return false;
        if (maw.mode()==Gutmaw.INSIDE) return true;
        if (actor instanceof AbstractClientPlayer player) {
            var skin=CasualtyPlayerModel.of(player);
            draw(player,maw,skin,skin.getTextureLocation(player),skin.layers,event);
        } else if (actor instanceof Survivor npc && event.getRenderer() instanceof SurvivorRenderer renderer) {
            renderer.lifted(npc,maw,event);
        } else return false;
        return true;
    }
    static <T extends LivingEntity,M extends HumanoidModel<T>> void draw(T actor,Gutmaw maw,M model,
            ResourceLocation texture,List<RenderLayer<T,M>> layers,RenderLivingEvent.Pre<?,?> event) {
        var pose=event.getPoseStack();
        var buffers=event.getMultiBufferSource();
        int light=event.getPackedLight();
        float partial=event.getPartialTick(), t=Math.max(0,maw.elapsed()+partial);
        var belt=maw.head(partial).move(GutmawAnatomy.gripPoint(Gutmaw.UPRIGHT,t));
        var shift=GutmawAnatomy.world(maw,belt).subtract(actor.getPosition(partial));
        float scale=actor instanceof Survivor?RoxyModel.SCALE:.9375F;
        pose.pushPose();
        pose.translate(shift.x,shift.y,shift.z);
        pose.mulPose(Axis.YP.rotationDegrees(-maw.yBodyRot));
        pose.scale(-scale,-scale,scale);
        pose.translate(0,-(12-4.85*GutmawAnatomy.ease(t/19))/16,0);
        model.attackTime=0;
        model.crouching=model.young=model.riding=false;
        model.setupAnim(actor,0,0,actor.tickCount+partial,0,0);
        InfectedModel.liftedStanding(model,t,.06F);
        model.hat.copyFrom(model.head);
        if (actor instanceof AbstractClientPlayer p && model instanceof CasualtyPlayerModel skin) skin.dress(p);
        model.renderToBuffer(pose,buffers.getBuffer(model.renderType(texture)),light,OverlayTexture.NO_OVERLAY,-1);
        for (var layer:layers) if (layer instanceof HumanoidArmorLayer || layer instanceof PlateLayer)
            layer.render(pose,buffers,light,actor,0,0,partial,actor.tickCount,0,0);
        pose.popPose();
    }

    @SubscribeEvent public static void display(RenderGuiEvent.Post event) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || mc.options.hideGui || mc.screen!=null || mc.getCameraEntity()!=mc.player) return;
        var g=holder(mc.player);
        if (g==null || g.mode()!=Gutmaw.INSIDE) return;
        var ui=event.getGuiGraphics();
        int w=ui.guiWidth(),h=ui.guiHeight();
        int alpha=80+(int)(30*Math.cos(g.elapsed()*Math.PI/10));
        if (mc.options.getCameraType().isFirstPerson()) {
            ui.fill(0,0,w,h,alpha<<24|0x470819);
            ui.fillGradient(0,0,w,h/3,0xc3210714,0x00210714);
            ui.fillGradient(0,2*h/3,w,h,0x00210714,0xc3210714);
        }
        ui.drawCenteredString(mc.font,net.minecraft.network.chat.Component.translatable(
                "message.afterfall.gutmaw.escape",Math.max(1,(Gutmaw.HOLD-g.elapsed()+19)/20)),w/2,h/2+19,0xffffddaa);
    }
}
