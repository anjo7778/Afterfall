package dev.afterfall;

import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.Backcountry.*;

@GameTestHolder(Afterfall.MOD_ID)
public final class TrailGameTest {
    @GameTest(template="empty")
    @PrefixGameTestTemplate(false)
    public static void chunkPlanParity(GameTestHelper h) {
        var pending=new Plans();
        for (int s=0;s<4;s++) {
            var map=new Backcountry(77331L*s);
            for (int i=-24;i<24;i++) for (int j=-12;j<=12;j++) {
                int x=i*16,z=j*16;
                var site=map.site(x,z);
                var grid=pending.surface(map,x,z);
                if (j%3==0) pending.surface(map,x+4096,z);
                var next=pending.decorate(map,x,z);
                for (int k=0;k<256;k++) {
                    var col=map.sample(site,x+(k&15),z+(k>>4));
                    if (!col.equals(grid.at(k)) || !col.equals(next.at(k))) throw new AssertionError("terrain mismatch "+x+","+z);
                    boolean included=(next.mask(k>>>6)&(1L<<(k&63)))!=0;
                    if (included!=(col.plot() || col.verge() || col.farm())) throw new AssertionError("decoration mask");
                }
            }
        }
        var a=new Backcountry(7);
        var b=new Backcountry(8);
        pending.surface(a,0,0);
        h.assertTrue(pending.decorate(b,0,0).seed==8,"seed isolation");
        h.succeed();
    }

    private static void checkGrade(GameTestHelper h,Column a,Column b,int x,int z) {
        if (b.road()==Road.NONE) return;
        int difference=(a.surface()-b.surface())*8+a.eighths()-b.eighths();
        if (Math.abs(difference)>5) h.assertTrue(false,"excessive step at "+x+","+z+": "+a+" to "+b);
    }

    @GameTest(template="empty")
    @PrefixGameTestTemplate(false)
    public static void gradedCorridors(GameTestHelper h) {
        var sizes=new HashSet<Integer>();
        int bridges=0;
        for (int seed=0;seed<8;seed++) {
            var plan=new Backcountry(seed*17231L);
            for (int n=-8;n<=8;n++) {
                var site=plan.site(n*SPAN,0);
                sizes.add(site.width());
                int half=site.width()/2;
                for (int u=-half;u<half;u+=3) for (int v=-half;v<half;v+=3) {
                    var col=plan.sample(site,site.x()+u,v);
                    h.assertTrue(col.plot() && col.ground()==site.elevation(),"broken clearing");
                }
                for (int x=site.x()-192;x<site.x()-half;x++) {
                    int count=0;
                    for (int z=-11;z<=11;z++) {
                        var col=plan.sample(site,x,z);
                        if (col.road()==Road.NONE) continue;
                        count++;
                        if (col.road()==Road.DECK) bridges++;
                        checkGrade(h,col,plan.sample(plan.site(x-1,z),x-1,z),x,z);
                        checkGrade(h,col,plan.sample(site,x,z+1),x,z);
                    }
                    h.assertTrue(count>=3,"spur gap");
                }
            }
        }
        h.assertTrue(sizes.size()==5 && bridges>0,"site variety and crossings");
        h.succeed();
    }

    @GameTest(template="empty")
    @PrefixGameTestTemplate(false)
    public static void driverAndRoads(GameTestHelper h) {
        var level=h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer,"isolated only");
        var flag=AfterfallConfig.ALPHA1_OUTBREAK;
        boolean old=flag.get();
        var driver=h.spawnWithNoFreeWill(Population.HUMAN.get(),2,1,2);
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        var car=Population.ROVER.get().create(level);
        var base=h.absolutePos(new BlockPos(2,1,2));
        try {
            flag.set(true);
            var track=RoadBed.BEDS.get(Road.TRACK).get().defaultBlockState();
            for (int i=-1;i<=1;i++) for (int k=-1;k<=5;k++)
                level.setBlockAndUpdate(base.offset(i,-1,k),track);
            p.moveTo(driver.position());
            driver.squad.command(p,false,null);
            car.moveTo(base.getX()+.5,base.getY(),base.getZ()+.5,0,0);
            h.assertTrue(level.addFreshEntity(car) && driver.startRiding(car),"boarding");
            h.assertTrue(Rover.grip(track,false)>Rover.grip(Blocks.MUD.defaultBlockState(),true)
                    && Rover.grip(track,true)<Rover.grip(track,false),"traction");
            // The easier direct line is off-road. Navigation should divert to the parallel trail.
            for (int k=1;k<=4;k++) level.setBlockAndUpdate(base.offset(0,-1,k),Blocks.GRASS_BLOCK.defaultBlockState());
            var route=driver.getNavigation().createPath(base.offset(0,0,5),0);
            boolean detour=false;
            if (route!=null) for (int k=0;k<route.getNodeCount();k++) {
                var pos=route.getNodePos(k);
                if (pos.getX()!=base.getX() && level.getBlockState(pos.below()).getBlock() instanceof RoadBed) detour=true;
            }
            h.assertTrue(detour,"driver ignored the road");
            for (int k=1;k<=4;k++) level.setBlockAndUpdate(base.offset(0,-1,k),track);
            car.setOnGround(true);
            car.pilot(driver,car.position().add(0,0,5));
            double start=car.getZ();
            for (int i=0;i<8;i++) car.tick();
            h.assertTrue(car.getZ()>start+.1,"driver did not advance on trail");
            h.assertTrue(driver.getNavigation() instanceof RoadNavigation,"navigation");
        } finally {
            driver.discard();
            car.discard();
            flag.set(old);
        }
        h.succeed();
    }
}
