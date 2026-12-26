package dev.afterfall;

import net.minecraft.world.item.ItemStack;

public enum Hoodie {
    PIT_LANE("pit_lane_hoodie",Cut.TRACK,1,0xad2735,0xffefe0,0x262430),
    CANYON("canyon_hoodie",Cut.TRAIL,2,0xcf6434,0xf4c08b,0x512e28),
    SUNBEAM("sunbeam_hoodie",Cut.SUN,0,0xf5bd40,0xfff1c1,0x964938),
    VOLTAGE("voltage_hoodie",Cut.TRACK,1,0xa6c843,0x272b34,0x627437),
    EVERGREEN("evergreen_hoodie",Cut.SHERPA,3,0x35604b,0xe3c496,0x1d3833),
    LAGOON("lagoon_hoodie",Cut.SUN,0,0x1a9694,0xe1fbdf,0x135c6a),
    COBALT("cobalt_hoodie",Cut.CAMPUS,2,0x3654a6,0xf1e7d0,0x18284e),
    GLACIER("glacier_hoodie",Cut.SHERPA,3,0x79b0d4,0xf6f1e5,0x395b7a),
    AFTER_HOURS("after_hours_hoodie",Cut.CAMPUS,2,0x664897,0xde98fa,0x2a213e),
    PULSE("pulse_hoodie",Cut.TRACK,1,0xac3974,0xffcfa5,0x441f41),
    BLOSSOM("blossom_hoodie",Cut.SUN,0,0xe4a2ae,0xfce5cd,0x9e5362),
    CLOUD("cloud_hoodie",Cut.TRACK,1,0xefe9d9,0x5b8391,0xb6afa7),
    FOG("fog_hoodie",Cut.TRAIL,2,0x9fadb7,0xff934a,0x394655),
    GRAPHITE("graphite_hoodie",Cut.CAMPUS,2,0x4b505b,0xbbe5de,0x272b35),
    MIDNIGHT("midnight_hoodie",Cut.SHERPA,3,0x282832,0xf38449,0x13161e),
    TIMBER("timber_hoodie",Cut.SHERPA,3,0x73503f,0xf5d7a4,0x422c27);
    public enum Cut { SUN, TRACK, CAMPUS, TRAIL, SHERPA }
    public final String id;
    public final Cut cut;
    public final int weight, main, accent, rib;
    Hoodie(String id,Cut cut,int weight,int main,int accent,int rib){
        this.id=id; this.cut=cut; this.weight=weight;
        this.main=main; this.accent=accent; this.rib=rib;
    }
    public static Hoodie of(ItemStack stack){
        return stack.getItem() instanceof Garment g?g.hoodie:null;
    }
}
