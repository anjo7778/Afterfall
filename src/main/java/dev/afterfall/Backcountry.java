package dev.afterfall;

import net.minecraft.util.Mth;

/** Pure coordinate functions, shared by chunk generation, signposts and routing tests. */
final class Backcountry {
    static final int SPAN=384;
    static final int[] SIZES={24,48,96,160,256};
    enum Land { PLAIN, FOREST, HILLS, PEAK, MARSH, MEADOW }
    enum Road { NONE, DIRT, TRACK, GRAVEL, DECK }
    record Site(int x,int z,int width,Land land,int elevation,boolean farm) {}
    record Column(int ground,int surface,int eighths,Road road,boolean plot,boolean verge,boolean farm) {
        int top() { return Math.max(63,surface); }
    }
    final long seed;
    final double phase;
    Backcountry(long seed) {
        this.seed=seed;
        phase=Math.floorMod(seed,6283)/1000.;
    }

    static int cell(int x) { return Math.floorDiv(x+SPAN/2,SPAN); }
    private long hash(int x,int z) {
        long a=seed+x*341873128712L+z*132897987541L;
        a=(a^(a>>>30))*0xbf58476d1ce4e5b9L;
        a=(a^(a>>>27))*0x94d049bb133111ebL;
        return a^(a>>>31);
    }
    Site site(int x,int z) {
        int a=cell(x),b=cell(z);
        long n=hash(a,b);
        int roll=Math.floorMod(n,100);
        Land land=roll<35?Land.PLAIN:roll<60?Land.FOREST:roll<75?Land.HILLS:
                roll<85?Land.PEAK:roll<95?Land.MARSH:Land.MEADOW;
        int size=SIZES[Math.floorMod(n>>10,5)];
        if (a==0 && b==0) { land=Land.FOREST; size=96; }
        int y=switch(land) {
            case PEAK -> size==256?77:86;
            case HILLS -> 76;
            case MARSH -> 65;
            default -> 70+Math.floorMod(n>>16,4);
        };
        return new Site(a*SPAN,b*SPAN,size,land,y,land==Land.PLAIN && (n&4)==0);
    }

    private static double ramp(double distance,double length) {
        double a=Math.clamp(distance/length,0,1);
        return a*a*(3-2*a);
    }

    Column sample(Site s,int x,int z) {
        int u=x-s.x,v=z-s.z,half=s.width/2;
        double edge=Math.max(Math.abs(u+.5),Math.abs(v+.5))-half;
        boolean plot=edge<0;
        double a=phase+x*.019,b=phase+z*.021;
        double major=70+2*Math.sin(a)+2*Math.cos(b);
        double trailZ=6*Math.sin(a)+3*Math.sin(a*2);
        double offset=Math.abs(z-10*Math.sin(a*1.2)-8*Math.sin(a*.6)+192);
        double east=Math.abs(offset-SPAN*Math.rint(offset/SPAN));
        double north=Math.abs(x-12*Math.sin(b)+192);
        north=Math.abs(north-SPAN*Math.rint(north/SPAN));
        double trunk=Math.min(east,north);
        double spur=u< -half || u>=192+12*Math.sin(b)-2.6?Math.abs(v-trailZ):Double.MAX_VALUE;
        double river=Math.abs(u+151-6*Math.sin(b*1.5));
        double waves=Math.sin(a*1.7)*Math.cos(b*1.4);
        double local=switch(s.land) {
            case PEAK -> 93+25*waves+12*Math.sin(a*.6+b);
            case HILLS -> 74+8*waves;
            case MARSH -> 63+2*waves;
            default -> 70+3*waves;
        };
        double land=Mth.lerp(ramp(192-Math.max(Math.abs(u),Math.abs(v)),72),major,local);
        double approach=u>170?major:Mth.lerp(ramp(-u-half,Math.min(110,177-half)),s.elevation,major);
        double grade=Mth.lerp(ramp(spur-3,20),approach,land);
        grade=Mth.lerp(ramp(trunk-4,26),major,grade);
        grade=Mth.lerp(ramp(edge,Math.min(42,163-half)),s.elevation,grade);
        double bed=Mth.lerp(ramp(river-5,12),59+waves,grade);
        int ground=(int)Math.floor(bed);
        boolean gravel=east<=3.35, dirt=north<=2.6, trail=spur<=1.85;
        Road road=gravel?Road.GRAVEL:dirt?Road.DIRT:trail?Road.TRACK:Road.NONE;
        boolean verge=trunk<6 || spur<4;
        if (road==Road.NONE) return new Column(ground,ground,8,road,plot,verge,
                s.farm && edge>=1 && edge<8 && v>half && Math.abs(u)<half);
        double bump=road==Road.GRAVEL?.035:road==Road.DIRT?.075:.115;
        double height=grade+1-.5*ramp(edge,8)+bump*Math.sin(.57*x+.42*z+phase);
        int eighths=(int)Math.round(height*8);
        int top=Math.floorDiv(eighths+7,8);
        if (river<16 && top>ground+1) road=Road.DECK;
        return new Column(road==Road.DECK?ground:top-1,top,Math.floorMod(eighths-1,8)+1,road,false,true,false);
    }
}
