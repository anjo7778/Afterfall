package dev.afterfall;

import java.io.IOException;
import java.util.EnumMap;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** One atlas per palette and form. Derive it from the active resource pack
 * so its painted shadows, fabric, blood, teeth and highlights stay intact. */
final class SurvivorPalette {
    private final EnumMap<SurvivorLook,ResourceLocation> textures=new EnumMap<>(SurvivorLook.class);
    private final ResourceLocation original;

    SurvivorPalette(ResourceLocation original,boolean turned){
        this.original=original;
        var mc=Minecraft.getInstance();
        try(var input=mc.getResourceManager().open(original);var source=NativeImage.read(input)){
            if(source.getWidth()!=256 || source.getHeight()!=256)return;
            for(var look:SurvivorLook.values()){
                var image=new NativeImage(256,256,false);
                image.copyFrom(source);
                int skin=turned?blend(look.skin,0x849271,.60f):look.skin;
                paint(image,0,skin);
                paint(image,24,blend(skin,0x301c22,.28f));
                paint(image,25,blend(skin,turned?0x605542:0x9d4541,.26f));
                paint(image,1,look.hair);
                paint(image,4,look.accent);
                paint(image,23,blend(look.accent,0x191727,.34f));
                paint(image,2,blend(look.hair,0x000000,.22f));
                if(!turned){
                    paint(image,10,look.eyes);
                    paint(image,28,blend(look.eyes,0x0f101b,.58f));
                }
                String suffix=look.name().toLowerCase(java.util.Locale.ROOT)+(turned?"_infected":"");
                var id=ResourceLocation.fromNamespaceAndPath("afterfall","survivors/"+suffix);
                mc.getTextureManager().register(id,new DynamicTexture(image));
                textures.put(look,id);
            }
        }catch(IOException failure){
            com.mojang.logging.LogUtils.getLogger().warn("Unable to read survivor palette {}",original,failure);
        }
    }
    ResourceLocation forLook(SurvivorLook look){return look==null?original:textures.getOrDefault(look,original);}
    static int blend(int a,int b,float amount){
        int color=0;
        for(int shift=0;shift<24;shift+=8)
            color|=Math.round(((a>>shift)&255)*(1-amount)+((b>>shift)&255)*amount)<<shift;
        return color;
    }
    private static int brightness(int abgr){
        return ((abgr&255)*3+((abgr>>8)&255)*5+((abgr>>16)&255))/9;
    }
    private static void paint(NativeImage image,int cell,int rgb){
        int left=cell%4*64,top=cell/4*32;
        int reference=Math.max(1,brightness(image.getPixelRGBA(left+2,top+2)));
        for(int y=top;y<top+32;y++)for(int x=left;x<left+64;x++){
            int old=image.getPixelRGBA(x,y);
            float light=Math.clamp(brightness(old)/(float)reference,.58f,1.25f);
            int abgr=old&0xff000000;
            for(int shift=0;shift<24;shift+=8)
                abgr|=Math.min(255,Math.round(((rgb>>(16-shift))&255)*light))<<shift;
            image.setPixelRGBA(x,y,abgr);
        }
    }
}
