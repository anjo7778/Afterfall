package dev.afterfall;

import static java.lang.Math.*;

/** Pixel-art cutaway from inside the digestive sac. Time is measured in server ticks. */
final class GutmawInterior {
    static final int W=320,H=180;
    final int[] pixels=new int[W*H];
    // Lookup tables keep the moving wall independent of screen resolution and frame rate.
    private static final double[] SIN=new double[4096],ANGLE=new double[201*241],RADIUS=new double[201*241];
    private static final double[] DEPTH=new double[4096],RIDGE=new double[1024];
    static {
        for(int i=0;i<SIN.length;i++) {
            SIN[i]=Math.sin(i*PI/2048);
            DEPTH[i]=log1p(i/448.)*3.26;
        }
        for(int i=0;i<RIDGE.length;i++) RIDGE[i]=Math.sin(PI*pow(i/1024.,.72));
        for(int y=-120;y<=120;y++) for(int x=0;x<=200;x++) {
            int j=(y+120)*201+x;
            ANGLE[j]=atan2(y,x*.77);RADIUS[j]=hypot(y,x*.77);
        }
    }
    private static double sin(double a) { return SIN[(int)(a*(2048/PI))&4095]; }
    private static double cos(double a) { return sin(a+PI*.5); }
    private static final int[] FLESH={0x16091b,0x260c24,0x3c1129,0x55142d,0x751e34,0x99273b,0xb73946,0xd55051,0xed7460,0xffad79,0xffdf9f};
    private static final int[] BILE={0x27151a,0x4c241a,0x72361b,0x97471a,0xc26c1d,0xe89b24,0xffc344,0xffec86,0xfff5c9};
    private static int ink(int[] colors,double value) {
        return colors[max(0,min(colors.length-1,(int)value))];
    }
    private static int hash(int x,int y) {
        int n=x*5689+y*19391;
        n=(n^(n>>>13))*1597334677;
        return (n^(n>>>16))&255;
    }
    private void dot(int x,int y,int rgb) {
        if(x>=0 && y>=0 && x<W && y<H) pixels[x+y*W]=rgb;
    }
    private void bead(int x,int y,int r) {
        for(int b=-r;b<=r;b++) for(int a=-r;a<=r;a++) {
            int d=a*a+b*b;
            if(d<=r*r) dot(x+a,y+b,ink(BILE,d>(r-1)*(r-1)?5:2+(b+1)*1.7/r));
        }
        dot(x-r/2,y-r/2,0xfff5b3);
        if(r>2) dot(x-r/2+1,y-r/2-1,0xffdb65);
    }
    private static double squeeze(double t) { return .5+.5*cos(t*PI/10); }
    private int tide(int x,double t) {
        return (int)(156-t*.53-6*squeeze(t)+3*sin(x*.052+t*.28)+1.7*cos(x*.116-t*.25)+sin(x*.31+t*.44));
    }
    void paint(double t,double pan,double tilt) {
        double wave=squeeze(t);
        int cx=160+(int)(6*sin(t*.14)+max(-16,min(16,pan)));
        int cy=73+(int)(4*cos(t*.21)+max(-10,min(10,tilt)));
        // Project successive ridges toward the closing valve. Near folds contract first.
        for(int y=0;y<H;y++) for(int x=0;x<W;x++) {
            int dy=y-cy,j=(dy+120)*201+abs(x-cx);
            double r=RADIUS[j],a=x<cx?PI-ANGLE[j]:ANGLE[j],twist=a+.0025*r+.06*sin(.18*t-r*.04);
            double flute=sin(9*twist+1.15*sin(3*a)+r*.031);
            double fold=r*(1+.067*flute+.03*sin(5*a-t*.14)) + 3*sin(3*a+.12*t);
            double hole=12+11*(1-wave)+4*sin(5*a+.05*t)+2*sin(9*a);
            double u=(fold-hole);
            int rgb=0x100815;
            if(u>=0) {
                double z=DEPTH[min(4095,(int)(u*16))]+.17*sin(.314*t-r*.054)+.11*sin(4*a+t*.08);
                double f=z-floor(z);
                double ridge=RIDGE[min(1023,(int)(f*1024))];
                double grain=(hash((int)(x+flute*3)/2,(int)(y+4*z)/2)-128)/290.;
                double rib=cos(23*twist+sin(7*a)+r*.042);
                double shade=.48+ridge*(5.6+flute*1.05+.64*rib)+grain;
                if(f<.1 || f>.92) shade-=.72;
                if(rib<-.89 && flute<.45) shade-=1.2;
                if(u<3) shade=4+u;
                if(abs(f-.28)<.045 && rib>.12) shade+=1.8;
                if(abs(f-.24)<.025 && rib>.68 && grain>-.18) shade+=3;
                if(dy>0) shade+=.58;
                shade-=max(0,(r-83)/18);
                rgb=ink(FLESH,shade);
            }
            pixels[x+y*W]=rgb;
        }
        // Inward-facing serrations grow out of the side folds.
        for(int sign:new int[]{-1,1}) for(int k=0;k<6;k++) {
            double a=(k-2.5)*.41+.048*sin(t*.13+k), cs=cos(a)*sign,sn=sin(a);
            double base=113-12*wave+6*cos(k*4.1), len=22+7*sin(k*2.21+sign);
            for(int j=0;j<=len;j++) {
                double p=j/len;
                int rad=(int)(8*(1-p)+.4);
                for(int b=-rad;b<=rad;b++) {
                    double q=b+5*p*p;
                    int x=(int)(cx+(cs*(base-j)-sn*q)*1.29);
                    int y=(int)(cy+sn*(base-j)+cs*q);
                    int c=j<5?0x571732:abs(b)==rad && rad>1?0x502035:b*sign>1?0xaf5741:b*sign< -3?0xffda93:0xe6945b;
                    dot(x,y,c);dot(x+1,y,c);
                }
            }
        }
        for(int n=0;n<13;n++) {
            int x=9+n*24+hash(n,0)%13+(int)(pan*.5+3*sin(n+t*.11));
            double f=(t+hash(0,n))%27/27;
            int end=(int)(6+hash(33,n)%35+10*f+6*wave);
            for(int y=0;y<end;y++) {
                int w=1+max(0,7-y/2);
                for(int i=-w;i<=w;i++) dot(x+i,y,ink(BILE,i==0?5:i<0?3:1));
            }
            bead(x,end,3);
            if(f>.4) bead(x,(int)(end+8+316*(f-.4)*(f-.4)),2);
        }
        for(int x=0;x<W;x++) {
            int top=tide(x,t);
            for(int y=top;y<H;y++) {
                int h=y-top;
                double shimmer=sin(.46*y+.027*x+t*.46+sin(.081*x+t*.17));
                double v=4.5-.069*h+shimmer+.86*cos(.84*y+.06*x-t*.5)+(hash(x/5,y)/255.0);
                if(h<2) v=7+shimmer;
                if(h>2 && h<5) v=3;
                if(h>5 && shimmer>.91 && hash(x/7,y)>158) v+=2;
                dot(x,y,ink(BILE,v));
            }
        }
        for(int i=0;i<36;i++) {
            double f=(t+hash(i,4))%22/22;
            int x=(int)(hash(i,3)*1.24+2*sin(t*.19+i)),y=tide(x,t)+(int)(15-f*23);
            if(f<.84) bead(x,y,1+(int)(f*(2+i%5)));
            else for(int k=-1;k<=1;k++) dot(x+k*4,y-3+abs(k)*2,0xffe376);
        }
    }
}
