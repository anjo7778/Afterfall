package dev.afterfall;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.minecraft.client.renderer.texture.DynamicTexture;

/** One player-triggered world-only viewfinder image. Never saved to disk or sent to a server. */
@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class ReconPhoto {
    static final ResourceLocation ID=ResourceLocation.fromNamespaceAndPath("afterfall","survey_frame");
    private static boolean requested;
    static boolean ready;

    static void shutter() { requested=true; }

    @SubscribeEvent public static void frame(RenderLevelStageEvent e) {
        if (!requested || e.getStage()!=RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        requested=false;
        var mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.player==null || mc.getOverlay()!=null) return;
        try (NativeImage pixels=Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            int w=pixels.getWidth(), h=pixels.getHeight(), side=Math.min(w,h);
            NativeImage photo=new NativeImage(192,192,false);
            pixels.resizeSubRectTo((w-side)/2,(h-side)/2,side,side,photo);
            mc.getTextureManager().register(ID,new DynamicTexture(photo));
            ready=true;
        }
    }

    @SubscribeEvent public static void close(ClientPlayerNetworkEvent.LoggingOut e) {
        if (ready) Minecraft.getInstance().getTextureManager().release(ID);
        ready=false;
        requested=false;
    }
}
