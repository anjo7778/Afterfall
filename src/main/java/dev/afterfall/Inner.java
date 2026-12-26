package dev.afterfall;

import dev.afterfall.RoxyWardrobe.Slot;
import net.minecraft.world.item.ItemStack;

public enum Inner {
    GRAPHITE_SPORTS_BRA(Slot.UNDER_TOP,0x343440,0x49dacc,0),
    GRAPHITE_BRIEFS(Slot.UNDER_BOTTOM,0x343440,0x49dacc,0),
    LILAC_BRALETTE(Slot.UNDER_TOP,0x875ca4,0xffe1d6,1),
    LILAC_BOYSHORTS(Slot.UNDER_BOTTOM,0x875ca4,0xffe1d6,1),
    OCEAN_COMPRESSION_TOP(Slot.UNDER_TOP,0x254e78,0x9fe7ff,2),
    OCEAN_TRUNKS(Slot.UNDER_BOTTOM,0x254e78,0x9fe7ff,2),
    MERINO_UNDERSHIRT(Slot.UNDER_TOP,0x922e43,0xffdca2,3),
    MERINO_BOXERS(Slot.UNDER_BOTTOM,0x922e43,0xffdca2,3);
    public final Slot slot;
    public final int color,edge,cut;
    Inner(Slot slot,int color,int edge,int cut){
        this.slot=slot; this.color=color; this.edge=edge; this.cut=cut;
    }
    String id(){return name().toLowerCase(java.util.Locale.ROOT);}
    public static Inner of(ItemStack item){
        return item.getItem() instanceof Garment g?g.inner:null;
    }
}
