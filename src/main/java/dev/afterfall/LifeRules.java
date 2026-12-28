package dev.afterfall;

/** Values are percentages except years, experience and game ticks. */
public final class LifeRules {
    private LifeRules(){}
    public static int mix(int seed,int salt){
        int n=seed+salt*0x9e3779b9;
        n=(n^(n>>>16))*0x7feb352d;
        return (n^(n>>>15))&Integer.MAX_VALUE;
    }
    public static int years(int seed){return 19+mix(seed,1)%49;}
    public static int courage(int seed){return 30+mix(seed,2)%65;}
    public static int loyalty(int seed){return 30+mix(seed,3)%66;}
    public static float height(int seed){return .945f+mix(seed,4)%110*.001f;}
    public static int stage(int left,boolean secret){
        if(left<=0)return 0;
        if(left<=1200)return 3;
        if(left<=3600)return 2;
        return secret?0:1;
    }
    public static int delay(int courage,int stress,int xp){
        return Math.clamp((100-courage+stress)/18-Math.min(4,xp/8),0,10);
    }
    public static boolean retreat(int original,int able,int supplied,int frightened){
        return original>=3 && (able<3 || 2*able<original || supplied*2<able || frightened*2>able);
    }
}
