package dev.afterfall;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import static dev.afterfall.RoxyWardrobe.Slot;

// A gameplay heat balance in points. The thresholds are independent of real-world units.
public final class Comfort {
    private Comfort(){}
    private static final Slot[] SLOTS=Slot.values();
    public record Fabric(int warmth,int airflow,boolean shell){}
    public record Reading(int climate,int warmth,int score,boolean wet,boolean active){
        public String label(){
            return score<9?"Freezing":score<16?"Cold":score<=28?"Comfortable":score<=34?"Hot":"Overheating";
        }
        public int tint(){
            return score<16?0xff94d7ff:score>28?0xffff9a61:0xff91dec1;
        }
        public int strain(){return Math.max(0,Math.max(16-score,score-28));}
    }
    static Fabric fabric(Garment g){
        if(g.inner!=null)return g.inner.cut==3?new Fabric(g.slot==Slot.UNDER_TOP?3:2,3,false):new Fabric(1,5,false);
        if(g.hoodie!=null){
            int weight=g.hoodie.weight;
            return new Fabric(switch(weight){case 0->1;case 1->3;case 2->6;default->10;},5-weight,false);
        }
        Style s=g.style;
        if(s==null)return switch(g.slot){
            case UNDER_TOP,UNDER_BOTTOM -> throw new IllegalArgumentException("Missing base layer");
            case COAT -> new Fabric(g.fleece?6:4,3,!g.fleece);
            case SHIRT -> new Fabric(1,5,false);
            case PANTS -> new Fabric(3,3,false);
            case SHOES -> new Fabric(1,4,false);
        };
        if(s.summer())return new Fabric(1,g.slot==Slot.SHOES && s!=Style.DUNE && s!=Style.CABANA?4:5,false);
        if(s.winter())return switch(g.slot){
            case UNDER_TOP,UNDER_BOTTOM -> throw new IllegalArgumentException("Missing base layer");
            case COAT -> switch(s){
                case TUNDRA,NORTHERN -> new Fabric(8,3,false);
                case EMBER,POLAR -> new Fabric(9,3,true);
                case BLIZZARD,MULBERRY -> new Fabric(12,2,true);
                default -> new Fabric(11,2,true);
            };
            case SHIRT -> new Fabric(s==Style.EMBER || s==Style.NIGHTFALL?3:4,3,false);
            case PANTS -> new Fabric(s==Style.TUNDRA || s==Style.NORTHERN?4:5,2,false);
            case SHOES -> new Fabric(4,2,false);
        };
        boolean winter=s==Style.ALPINE || s==Style.SUMMIT;
        boolean shell=s==Style.STORM || s==Style.MARINA || winter;
        return switch(g.slot){
            case UNDER_TOP,UNDER_BOTTOM -> throw new IllegalArgumentException("Missing base layer");
            case COAT -> {
                if(winter)yield new Fabric(11,2,true);
                if(shell)yield new Fabric(4,2,true);
                yield switch(s){
                    case COAST,BALLET,VELO,TRACK,BOTANIC,FESTIVAL -> new Fabric(1,5,false);
                    case METRO,NIGHT,FLIGHT,LOUNGE -> new Fabric(7,3,false);
                    case RESCUE,MOTO,COURIER -> new Fabric(5,2,true);
                    default -> s.vest()?new Fabric(2,4,false):new Fabric(4,3,false);
                };
            }
            case SHIRT -> switch(s){
                case COAST,MOTO,DENIM,BALLET,FESTIVAL,TRACK,VELO,CLINIC -> new Fabric(1,5,false);
                case ALPINE,SUMMIT,NIGHT,METRO,RANCH -> new Fabric(4,3,false);
                default -> new Fabric(2,4,false);
            };
            case PANTS -> winter?new Fabric(5,2,false):s.shortLeg()?new Fabric(1,5,false):
                    new Fabric(s==Style.STORM || s==Style.RESCUE?4:3,s==Style.MOTO || s==Style.STORM?2:3,false);
            case SHOES -> new Fabric(winter?4:s.boot()?2:1,s.boot()?2:4,false);
        };
    }
    public static int warmth(ItemStack item){
        return item.getItem() instanceof Garment g?g.fabric.warmth()+(Garment.raised(item)?1:0):0;
    }
    public static Reading read(LivingEntity owner){
        var level=owner.level();
        var pos=owner.blockPosition();
        var biome=level.getBiome(pos).value();
        boolean exposed=level.canSeeSky(pos);
        boolean night=level.isNight() && level.dimensionType().hasSkyLight();
        boolean rain=level.isRainingAt(pos);
        boolean snow=exposed && level.isRaining() && biome.coldEnoughToSnow(pos);
        int ambient=level.dimensionType().ultraWarm()?38:
                Math.round(8+14*Math.clamp(biome.getBaseTemperature(),-.6f,1.65f));
        if(!level.dimensionType().ultraWarm()){
            ambient-=Math.clamp((pos.getY()-100)/18,0,7);
            if(exposed)ambient+=night?-5:rain || snow?-3:1;
            else ambient=(ambient*2+20)/3;
        }
        int heat=0,stuffy=0;
        boolean shell=false;
        for(var slot:SLOTS){
            var stack=slot.get(owner);
            if(!(stack.getItem() instanceof Garment g))continue;
            heat+=Math.round(warmth(stack)*(1-Garment.wear(stack)*.0025f));
            stuffy+=5-g.fabric.airflow();
            if(slot==Slot.COAT)shell=g.fabric.shell();
        }
        return evaluate(ambient,heat,stuffy,owner.isInWater() || (rain&&!shell),owner.isSprinting());
    }
    static Reading evaluate(int ambient,int insulation,int stuffy,boolean wet,boolean active){
        int retained=wet?Math.round(insulation*.55f):insulation;
        int score=ambient+retained-(wet?4:0)+(active?3+stuffy/3:0);
        return new Reading(ambient,retained,score,wet,active);
    }
    static void second(ServerPlayer p){
        if(!AfterfallConfig.CLOTHING_STRAIN.get() || !p.isAlive() || p.isSleeping() || p.isSpectator() ||
                p.getAbilities().invulnerable || p.tickCount%100!=0)return;
        var r=read(p);
        if(r.strain()==0)return;
        p.causeFoodExhaustion(Math.min(.28f,.015f*r.strain()));
        if(p.tickCount%600==0 && r.strain()>=7)
            p.displayClientMessage(Component.literal(r.label()+(r.score()<16?" • Add a warm layer":" • Remove a layer or seek shade")),true);
    }
}
