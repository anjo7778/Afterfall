package dev.afterfall;

import java.util.Locale;
import net.minecraft.world.entity.Entity;

/** Stable squad appearance. A named crew member always uses the authored cut. */
public enum SurvivorLook {
    EZRA(0x915b43,0x24191d,0xa47737,0xb63546,false),
    MARA(0xf4b797,0x993f22,0x418264,0xd5a04b,true),
    COLE(0xc38d6a,0xbb8a4e,0x658293,0x964235,false),
    NICO(0xe0aa7c,0x262632,0x714325,0x264c72,false),
    JULES(0x784438,0x281c27,0x99743f,0xe48c36,true),
    SAGE(0xc78059,0x514234,0x718348,0x83a06c,true),
    FINN(0xf2c5aa,0x644333,0x789cac,0x954b37,false),
    IRIS(0xe9b591,0x3d2d4e,0x53678f,0xb35c87,true);

    public final int skin,hair,eyes,accent;
    public final boolean fitted;

    private static final SurvivorLook[] ALL=values();
    SurvivorLook(int skin,int hair,int eyes,int accent,boolean fitted){
        this.skin=skin;this.hair=hair;this.eyes=eyes;this.accent=accent;
        this.fitted=fitted;
    }
    static SurvivorLook of(Entity e) {
        if (e.hasCustomName()) {
            String name = e.getCustomName().getString().toUpperCase(Locale.ROOT);
            if (name.equals("ROXY")) return null;
            for (var look : ALL) if (name.equals(look.name())) return look;
        }
        int roll = Math.floorMod(e.getUUID().hashCode(), ALL.length + 1);
        return roll == ALL.length ? null : ALL[roll];
    }
}
