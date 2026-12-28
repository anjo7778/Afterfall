package dev.afterfall;

import java.util.Locale;
import net.minecraft.world.entity.Entity;

/** The named crew have authored looks. Other adults inherit a stable mix
 * of silhouette, complexion and wardrobe from their survivor seed. */
public enum SurvivorLook {
    EZRA(0x915b43,0x24191d,0xa47737,0xb63546,false,Style.VARSITY),
    MARA(0xf4b797,0x993f22,0x418264,0xd5a04b,true,Style.FOREST),
    COLE(0xc38d6a,0xbb8a4e,0x658293,0x964235,false,Style.MOTO),
    NICO(0xe0aa7c,0x262632,0x714325,0x264c72,false,Style.ALPINE),
    JULES(0x784438,0x281c27,0x99743f,0xe48c36,true,Style.UTILITY),
    SAGE(0xc78059,0x514234,0x718348,0x83a06c,true,Style.BOTANIC),
    FINN(0xf2c5aa,0x644333,0x789cac,0x954b37,false,Style.RANCH),
    IRIS(0xe9b591,0x3d2d4e,0x53678f,0xb35c87,true,Style.DENIM);

    public final int skin,hair,eyes,accent;
    public final boolean fitted;
    final Style outfit;
    private static final SurvivorLook[] ALL=values();
    SurvivorLook(int skin,int hair,int eyes,int accent,boolean fitted,Style outfit){
        this.skin=skin;this.hair=hair;this.eyes=eyes;this.accent=accent;
        this.fitted=fitted;this.outfit=outfit;
    }
    static int initial(Entity e){
        if(e.hasCustomName()){
            var name=e.getCustomName().getString().toUpperCase(Locale.ROOT);
            for(var look:ALL)if(look.name().equals(name))return look.ordinal();
        }
        return Math.floorMod(e.getUUID().hashCode(),ALL.length*ALL.length);
    }
    static SurvivorLook at(int seed){return ALL[Math.floorMod(seed,ALL.length)];}
    static Style clothes(int seed){
        return at(seed/ALL.length+Math.floorMod(seed,ALL.length)).outfit;
    }
    public static SurvivorLook cut(Entity e){
        var look=of(e);
        if(look==null || e.hasCustomName())return look;
        return at(LifeRules.mix(SurvivorLife.seed(e),5));
    }
    public static SurvivorLook of(Entity e){
        if(!RoxyWardrobe.eligible(e) || RoxyWardrobe.matches(e))return null;
        return at(RoxyWardrobe.identity(e));
    }
}
