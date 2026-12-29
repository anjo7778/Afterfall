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

    private record NorthSouth(double angle,double sin,double trail,double first,double second,double wave) {
        static NorthSouth at(double a) {
            double sine=Math.sin(a);
            return new NorthSouth(a,sine,6*sine+3*Math.sin(a*2),10*Math.sin(a*1.2),8*Math.sin(a*.6),Math.sin(a*1.7));
        }
    }

    private record EastWest(double angle,double cos,double bend,double river,double wave) {
        static EastWest at(double b) {
            return new EastWest(b,Math.cos(b),12*Math.sin(b),6*Math.sin(b*1.5),Math.cos(b*1.4));
        }
    }

    /** A private, read-only chunk plan. No world, chunk or entity references escape. */
    static final class Grid {
        final long seed;
        final int x0,z0;
        private final Column[] cells=new Column[256];
        private final long[] clear=new long[4];
        Grid(Backcountry map,int x0,int z0) {
            seed=map.seed;
            this.x0=x0;
            this.z0=z0;
            var site=map.site(x0,z0);
            var flat=new Column(site.elevation,site.elevation,8,Road.NONE,true,false,false);
            int half=site.width/2;
            // Region boundaries are multiples of 16. Streams and trunk roads never enter a plot.
            if (x0>=site.x-half && z0>=site.z-half && x0+15<site.x+half && z0+15<site.z+half) {
                java.util.Arrays.fill(cells,flat);
                java.util.Arrays.fill(clear,-1L);
                return;
            }
            var ns=new NorthSouth[16];
            for (int i=0;i<16;i++) ns[i]=NorthSouth.at(map.phase+(x0+i)*.019);
            for (int j=0;j<16;j++) {
                int z=z0+j;
                var ew=EastWest.at(map.phase+z*.021);
                for (int i=0;i<16;i++) {
                    int x=x0+i,k=j*16+i;
                    var c=map.sample(site,x,z,ns[i],ew);
                    cells[k]=c;
                    if (c.plot || c.verge || c.farm) clear[k>>>6]|=1L<<(k&63);
                }
            }
        }
        Column at(int i) { return cells[i]; }
        boolean needsWork() { return (clear[0]|clear[1]|clear[2]|clear[3])!=0; }
        long mask(int word) { return clear[word]; }
    }

    static final class Plans {
        // Eviction only costs a recomputation. Cap retention even if generation is interrupted.
        private final java.util.concurrent.atomic.AtomicReferenceArray<Grid> pending=
                new java.util.concurrent.atomic.AtomicReferenceArray<>(256);
        private int slot(int x,int z) { return ((x>>4)*31+(z>>4)*17)&255; }
        Grid surface(Backcountry map,int x,int z) {
            var grid=new Grid(map,x,z);
            pending.set(slot(x,z),grid);
            return grid;
        }
        Grid decorate(Backcountry map,int x,int z) {
            int slot=slot(x,z);
            var grid=pending.get(slot);
            if (grid==null || grid.x0!=x || grid.z0!=z || grid.seed!=map.seed) return new Grid(map,x,z);
            pending.compareAndSet(slot,grid,null);
            return grid;
        }
    }

    Column sample(Site s,int x,int z) {
        return sample(s,x,z,NorthSouth.at(phase+x*.019),EastWest.at(phase+z*.021));
    }

    private Column sample(Site s,int x,int z,NorthSouth ns,EastWest ew) {
        int u=x-s.x,v=z-s.z,half=s.width/2;
        double edge=Math.max(Math.abs(u+.5),Math.abs(v+.5))-half;
        boolean plot=edge<0;
        double a=ns.angle,b=ew.angle;
        double major=70+2*ns.sin+2*ew.cos;
        double offset=Math.abs(z-ns.first-ns.second+192);
        double east=Math.abs(offset-SPAN*Math.rint(offset/SPAN));
        double north=Math.abs(x-ew.bend+192);
        north=Math.abs(north-SPAN*Math.rint(north/SPAN));
        double trunk=Math.min(east,north);
        double spur=u< -half || u>=192+ew.bend-2.6?Math.abs(v-ns.trail):Double.MAX_VALUE;
        double river=Math.abs(u+151-ew.river);
        double waves=ns.wave*ew.wave;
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
