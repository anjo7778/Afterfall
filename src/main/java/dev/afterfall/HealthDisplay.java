package dev.afterfall;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.effect.MobEffects;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class HealthDisplay {
    // Single-entry render-thread caches. No inventory, entity or world references.
    private static float lastHp,lastMax,lastShield;
    private static String hpLabel,shieldLabel,ammoLabel;
    private static Firearm lastGun;
    private static CustomData lastMagazine;

    static String healthLabel(float hp,float max) {
        if (hpLabel==null || hp!=lastHp || max!=lastMax) {
            hpLabel=number(hp)+" / "+number(max)+" HP";
            lastHp=hp;
            lastMax=max;
        }
        return hpLabel;
    }

    static String ammo(Firearm gun,ItemStack stack) {
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY);
        if (lastGun!=gun || lastMagazine!=data) {
            ammoLabel=gun.status(stack);
            lastGun=gun;
            lastMagazine=data;
        }
        return ammoLabel;
    }

    static String number(float hp) {
        return hp>0 && hp<.1F?"<0.1":hp==(int)hp?Integer.toString((int)hp):String.format(Locale.ROOT,"%.1f",hp);
    }

    @SubscribeEvent public static void health(RenderGuiLayerEvent.Pre event) {
        if (!VanillaGuiLayers.PLAYER_HEALTH.equals(event.getName())) return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if (p==null || mc.options.hideGui || mc.gameMode==null || !mc.gameMode.canHurtPlayer()) return;
        event.setCanceled(true);
        var g=event.getGuiGraphics();
        int x=g.guiWidth()/2-91,y=g.guiHeight()-mc.gui.leftHeight;
        float hp=p.getHealth(),max=p.getMaxHealth(),extra=p.getAbsorptionAmount();
        float ratio=Mth.clamp(hp/Math.max(1,max),0,1);
        int tint=p.hasEffect(MobEffects.WITHER)?0xff6d5889:p.hasEffect(MobEffects.POISON)?0xff729334:
                p.getTicksFrozen()>0?0xff4687ae:ratio<=.25F?0xffbe343b:ratio<=.5F?0xffac6025:0xff17755f;
        g.fill(x,y-2,x+81,y+9,0xee081014);
        g.fill(x+1,y-1,x+1+Mth.ceil(79*ratio),y+8,tint);
        g.drawCenteredString(mc.font,healthLabel(hp,max),x+40,y,0xffffffff);
        mc.gui.leftHeight+=12;
        if (extra>0) {
            if (lastShield!=extra) {
                lastShield=extra;
                shieldLabel="+"+number(extra)+" shield";
            }
            g.drawCenteredString(mc.font,shieldLabel,x+40,y-12,0xffffcd65);
            mc.gui.leftHeight+=11;
        }
        var stack=p.getMainHandItem();
        if (stack.getItem() instanceof Firearm gun && AfterfallConfig.ALPHA1_OUTBREAK.get()) {
            String text=p.isUsingItem() && p.getUseItem()==stack?"Reloading…":ammo(gun,stack);
            int left=g.guiWidth()-mc.font.width(text)-10,top=g.guiHeight()-74;
            g.fill(left-4,top-4,g.guiWidth()-5,top+12,0xdd101b20);
            g.drawString(mc.font,text,left,top,0xffffcf7a);
        }
    }
}
