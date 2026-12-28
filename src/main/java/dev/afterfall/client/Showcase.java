package dev.afterfall.client;

import dev.afterfall.ClothingAction;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import net.minecraft.Util;
import net.minecraft.client.*;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/** Development recorder. Drives the real client through fixed scenes and saves one
 * frame per game tick. Excluded from the release jar, and inert without its property. */
final class Showcase {
    private record Scene(String name,int ticks,float orbit,float tilt,boolean first,Runnable setup,IntConsumer step){}
    private final Minecraft mc=Minecraft.getInstance();
    private final net.minecraft.world.entity.HumanoidArm originalSide=mc.options.mainHand().get();
    private final List<Scene> scenes=new ArrayList<>();
    private final File output=new File("showcase",System.getProperty("afterfall.take",""));
    private boolean started,shoot;
    private int warmup,scene=-1,clock,frame,drawn;
    private long began;
    private static final int SETTLE=24;

    static void install(){new Showcase();}
    private Showcase(){
        script();
        String only=System.getProperty("afterfall.showcase","all");
        if(!only.equals("all"))scenes.removeIf(s->!List.of(only.split(",")).contains(s.name));
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class,e->tick());
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Post.class,e->capture());
        NeoForge.EVENT_BUS.addListener(ViewportEvent.ComputeCameraAngles.class,e->{
            if(scene<0 || scene>=scenes.size() || mc.player==null)return;
            if(terminal() || scenes.get(scene).name.equals("sweep_district") || scenes.get(scene).name.equals("sweep_depot")){aimCamera(e);return;}
            if(scenes.get(scene).first)return;
            var s=scenes.get(scene);
            e.setYaw(mc.player.getViewYRot((float)e.getPartialTick())+s.orbit);
            e.setPitch(s.tilt);
        });
    }
    private void send(String... commands){for(String c:commands)mc.player.connection.sendCommand(c);}
    private void wear(int from,String... items){
        for(int i=0;i<items.length;i++)send("item replace entity @s inventory."+(from+i)+" with afterfall:"+items[i]);
    }
    private void equip(int... slots){
        for(int i:slots)PacketDistributor.sendToServer(new ClothingAction(ClothingAction.EQUIP,9+i));
    }
    private void act(int mode,int value){PacketDistributor.sendToServer(new ClothingAction(mode,value));}
    private void hold(String main,String off){
        send("item replace entity @s weapon.mainhand with "+main,"item replace entity @s weapon.offhand with "+off);
    }
    private void home(float yaw){
        send("gamemode creative","execute if entity @e[type=!player] run kill @e[type=!player]","tp @s 0.5 -60 0.5 "+yaw+" 0");
        hold("air","air");
    }
    private void release(){
        var o=mc.options;
        for(var k:new KeyMapping[]{o.keyUp,o.keyDown,o.keyLeft,o.keyRight,o.keyJump,o.keyShift,o.keySprint,o.keyUse})k.setDown(false);
    }
    private void add(String name,int ticks,float orbit,float tilt,Runnable setup,IntConsumer step){
        scenes.add(new Scene(name,ticks,orbit,tilt,false,setup,step));
    }
    private void view(String name,int ticks,Runnable setup,IntConsumer step){
        scenes.add(new Scene(name,ticks,0,0,true,setup,step));
    }
    private void swing(int t,int every){if(t%every==4)mc.player.swing(InteractionHand.MAIN_HAND);}

    private void script(){
        var o=mc.options;
        IntConsumer none=t->{};
        if(System.getProperty("afterfall.showcase","").contains("sweep_district"))
            view("sweep_district",Integer.getInteger("afterfall.duration",2750),this::district,this::districtStep);
        if(System.getProperty("afterfall.showcase","").contains("sweep_home"))
            view("sweep_home",Integer.getInteger("afterfall.duration",4200),this::complex,this::complexStep);
        if(System.getProperty("afterfall.showcase","").contains("sweep_rescue"))
            view("sweep_rescue",Integer.getInteger("afterfall.duration",3800),this::complex,this::complexStep);
        if(System.getProperty("afterfall.showcase","").contains("sweep_terminal"))
            view("sweep_terminal",Integer.getInteger("afterfall.duration",3600),this::complex,this::complexStep);
        view("sweep_depot",Integer.getInteger("afterfall.duration",2500),this::complex,this::complexStep);
        for(String camera:List.of("hall","side","loft","office"))
            view("sweep_"+camera,840,this::house,t->houseStep(camera,t));
        for(String camera:List.of("moving","cross","close","high","watch"))
            view("mobile_"+camera,300,()->defense(camera),t->defenseStep(camera,t));
        for(String camera:List.of("line","rifle","rear","pump","team"))
            view("defense_"+camera,220,()->defense(camera),t->defenseStep(camera,t));
        IntConsumer walk=t->o.keyUp.setDown(true);
        IntConsumer sprint=t->{o.keyUp.setDown(true);o.keySprint.setDown(true);};
        for(String gun:List.of("glock17","m4a1","mp5","m870")){
            view("movefp_"+gun,240,()->drill(gun),this::drillStep);
            add("movetp_"+gun,240,gun.equals("mp5")?-112:gun.equals("glock17")?128:gun.equals("m870")?102:119,7,()->drill(gun),this::drillStep);
            view("fp_"+gun,82,()->range(gun,false),this::fire);
            add("tp_"+gun,82,gun.equals("mp5")?-113:gun.equals("m870")?100:125,6,()->range(gun,false),this::fire);
            view("npc_"+gun,90,()->range(gun,true),none);
        }
        view("civilian_m4a1",66,()->range("m4a1",true),none);
        add("idle_front",70,180,6,()->home(0),none);
        add("idle_side",40,90,6,()->home(0),none);
        add("idle_back",40,0,6,()->home(0),none);
        add("walk_front",44,180,6,()->home(0),walk);
        add("walk_back",44,0,6,()->home(0),walk);
        add("walk_side",60,90,4,()->home(0),walk);
        add("sprint_side",56,90,4,()->home(0),sprint);
        add("sprint_front",44,180,6,()->home(0),sprint);
        add("stop_start",70,90,4,()->home(0),t->o.keyUp.setDown(t%36<18));
        add("jump_side",70,90,4,()->home(0),t->{o.keyUp.setDown(t>26);o.keyJump.setDown(t%28>3&&t%28<7);});
        add("crouch_side",60,90,4,()->home(0),t->{o.keyShift.setDown(t>6&&t<52);o.keyUp.setDown(t>16&&t<44);});
        add("strafe",60,180,6,()->home(0),t->{o.keyLeft.setDown(t<30);o.keyRight.setDown(t>=30);});
        add("backward_side",50,90,4,()->home(0),t->o.keyDown.setDown(true));
        add("turn_in_place",70,155,8,()->home(0),t->mc.player.setYRot(mc.player.getYRot()+(t<30?7:t<40?0:-7)));
        add("look_around",70,180,4,()->home(0),t->{
            mc.player.setYRot(38*(float)Math.sin(t*.15));mc.player.setXRot(30*(float)Math.sin(t*.27));});
        add("stairs",96,90,4,()->{home(0);send("tp @s 12.5 -60 0.5 0 0");},walk);
        add("slab_stance",40,180,14,()->{home(0);send("tp @s 14.87 -59.5 -3.5 0 0");},none);
        add("sword_third",50,150,6,()->{home(0);hold("iron_sword","air");},t->swing(t,12));
        add("axe_sprint",50,90,4,()->{home(0);hold("iron_axe","shield");},t->{sprint.accept(t);swing(t,14);});
        add("shield_bow",70,150,6,()->{home(0);hold("bow","air");send("give @s arrow 8");},t->o.keyUse.setDown(t>8&&t<56));
        add("shield_third",50,150,6,()->{home(0);hold("iron_sword","shield");},t->o.keyUse.setDown(t>8&&t<40));
        add("crossbow_third",50,150,6,()->{home(0);hold("crossbow","air");},t->o.keyUse.setDown(t>8&&t<40));
        add("eat_third",50,165,4,()->{home(0);hold("golden_apple 4","air");},t->o.keyUse.setDown(t>6));
        add("wall_third",50,80,6,()->{home(0);send("tp @s 0.5 -60 -9.75 180 0");},none);
        view("fp_empty",70,()->home(0),t->{o.keyUp.setDown(t>20&&t<52);swing(t,30);});
        view("fp_sword",50,()->{home(0);hold("iron_sword","air");},t->swing(t,14));
        view("fp_axe",50,()->{home(0);hold("iron_axe","air");},t->swing(t,14));
        view("fp_bow",60,()->{home(0);hold("bow","air");send("give @s arrow 8");},t->o.keyUse.setDown(t>8&&t<48));
        view("fp_crossbow",50,()->{home(0);hold("crossbow","air");},t->o.keyUse.setDown(t>8&&t<40));
        view("fp_shield",50,()->{home(0);hold("iron_sword","shield");},t->o.keyUse.setDown(t>8&&t<36));
        view("fp_torch",40,()->{home(0);hold("torch","air");},walk);
        view("fp_block",30,()->{home(0);hold("cobblestone","air");},none);
        view("fp_eat",50,()->{home(0);hold("golden_apple 4","air");},t->o.keyUse.setDown(t>6));
        view("fp_drink",50,()->{home(0);hold("honey_bottle","air");},t->o.keyUse.setDown(t>6));
        view("fp_mine",60,()->{home(0);send("gamemode survival","tp @s 0.5 -60 -8.9 180 12");hold("iron_pickaxe","air");},t->{
            var pos=new BlockPos(0,-59,-11);
            if(t==2)mc.gameMode.startDestroyBlock(pos,Direction.SOUTH);
            else if(t>2)mc.gameMode.continueDestroyBlock(pos,Direction.SOUTH);
            if(t>1)mc.player.swing(InteractionHand.MAIN_HAND);
        });
        view("fp_axe_shield",46,()->{home(0);hold("iron_axe","shield");},t->swing(t,14));
        view("fp_switch",50,()->{home(0);send("item replace entity @s hotbar.0 with iron_sword","item replace entity @s hotbar.1 with iron_axe","item replace entity @s hotbar.2 with air");},
            t->mc.player.getInventory().selected=t<14?0:t<30?1:2);
        view("fp_wall",50,()->{home(0);mc.player.getInventory().selected=0;send("setblock 0 -59 -11 stone_bricks","tp @s 0.5 -60 -5.5 180 0");hold("iron_sword","air");},walk);
        add("hood_up",60,150,8,()->{home(0);act(ClothingAction.HOOD,0);},t->o.keyUp.setDown(t>30));
        add("hood_up_front",30,180,4,()->home(0),none);
        add("hood_down",30,20,8,()->{home(0);act(ClothingAction.HOOD,0);},none);
        add("no_jacket_run",50,125,6,()->{home(0);act(ClothingAction.STORE,0);},sprint);
        view("fp_no_jacket",40,()->{home(0);if(scenes.stream().noneMatch(s->s.name.equals("no_jacket_run")))act(ClothingAction.STORE,0);hold("iron_sword","air");},t->swing(t,14));
        view("fp_left",50,()->{
            home(0);
            mc.options.mainHand().set(net.minecraft.world.entity.HumanoidArm.LEFT);
            hold("iron_sword","shield");
        },t->{swing(t,14);o.keyUse.setDown(t>24&&t<42);});
        add("default_skin_walk",44,135,6,()->{home(0);send("afterfall skin default");},walk);
        view("human_infected",60,()->{home(0);send("afterfall skin roxy","tp @s 0.5 -60 0.5 0 2","function afterfall:roxy/alley");},none);
        view("infected_wander",120,()->{home(0);send("tp @s 0.5 -59 -4.5 0 10");
            for(int i=-1;i<=1;i++)send("summon zombie_villager "+(i*3)+" -60 3 "+ROXY);},none);
        view("infected_pursuit",80,()->{home(0);send("gamemode survival","effect give @s resistance infinite 255 true","tp @s 0.5 -60 -8.5 0 4");
            for(int i=-1;i<=1;i++)send("summon zombie_villager "+(i*2.5)+" -60 "+(6+i)+" "+ROXY);},none);
        add("infected_attack",80,110,8,()->{home(0);send("gamemode survival","attribute @s minecraft:generic.knockback_resistance base set 1","summon zombie_villager 0.5 -60 3.5 "+ROXY);},none);
        view("infected_hurt",60,()->{home(0);send("tp @s 0.5 -60 -2.5 0 6","summon zombie_villager 0.5 -60 1 "+ROXY);},t->{
            if(t%20==8)send("damage @e[type=zombie_villager,limit=1] 2 minecraft:player_attack by @s");});
        view("horde",120,()->{home(0);send("gamemode survival","tp @s 0.5 -59 -9 0 10");
            for(int i=0;i<12;i++)send("summon zombie "+((i%4)*2-3)+" -60 "+(4+i/4*2)+" {PersistenceRequired:1b}");},none);
        add("infected_wall",90,70,16,()->{home(0);send("gamemode survival","tp @s 0.5 -60 -12.5 0 0","summon zombie_villager 0.5 -60 -6.5 "+ROXY);},none);
    }
    private static final String ROXY="{CustomName:'{\"text\":\"Roxy\"}',Tags:[\"afterfall.roxy_preview\",\"afterfall.alley\"],PersistenceRequired:1b,Silent:1b}";

    private boolean inside(){return scenes.get(scene).name.startsWith("sweep_");}
    private net.minecraft.world.phys.Vec3 focus;
    private void aimCamera(ViewportEvent.ComputeCameraAngles e){
        if(focus==null || mc.player==null)return;
        var ray=focus.subtract(mc.player.getEyePosition());
        e.setYaw((float)Math.toDegrees(Math.atan2(-ray.x,ray.z)));
        e.setPitch((float)-Math.toDegrees(Math.atan2(ray.y,ray.horizontalDistance())));
    }
    private boolean homeRun(){return scenes.get(scene).name.equals("sweep_home");}
    private boolean rescue(){return homeRun() || scenes.get(scene).name.equals("sweep_rescue");}

    private void workshops(){
        send("fill -4 -61 -10 4 -61 -6 cyan_terracotta",
                "fill -2 -61 -9 2 -61 -7 smooth_stone",
                "setblock 0 -60 -8 air","setblock 0 -60 -8 chest[facing=south]",
                "fill -3 -60 -9 -3 -59 -9 barrel","fill 3 -60 -9 3 -59 -9 barrel",
                "setblock -2 -60 -9 lantern","setblock 2 -60 -9 lantern");
        for(int side:new int[]{-1,1}){
            int wall=side*12,end=side*23,mid=side*17;
            send("fill "+wall+" -61 24 "+end+" -50 34 polished_deepslate hollow",
                 "fill "+(side*13)+" -60 25 "+(side*22)+" -51 33 air",
                 "fill "+(side*13)+" -56 25 "+(side*22)+" -56 33 smooth_stone");
            for(int y:new int[]{-60,-55}){
                int roof=y==-60?-56:-50;
                send("fill "+wall+" "+y+" 28 "+wall+" "+(y+1)+" 28 air",
                     "fill "+mid+" "+roof+" 25 "+mid+" "+roof+" 33 sea_lantern",
                     "fill "+(14*side)+" "+(y-1)+" 27 "+(21*side)+" "+(y-1)+" 29 yellow_terracotta",
                     "fill "+end+" "+(y+1)+" 25 "+end+" "+(y+2)+" 33 yellow_stained_glass",
                     "fill "+(20*side)+" "+y+" 32 "+(22*side)+" "+(y+1)+" 33 waxed_cut_copper",
                     "setblock "+(15*side)+" "+y+" 26 chest[facing=south]{LootTable:\"afterfall:chests/field_supplies\"}");
            }
        }
    }

    private void freight(){
        send("fill -12 -61 49 12 -50 63 deepslate_tiles hollow",
                "fill -11 -60 50 11 -51 62 air",
                "fill -11 -56 50 11 -56 62 smooth_stone",
                "fill -2 -61 50 2 -61 62 smooth_stone",
                "fill -2 -60 49 2 -57 49 air","fill -2 -55 49 2 -51 49 air",
                "fill -2 -56 49 2 -56 49 smooth_stone");
        for(int y:new int[]{-60,-55}){
            int roof=y==-60?-56:-50;
            send("fill -10 "+(y+1)+" 63 10 "+(y+2)+" 63 light_blue_stained_glass",
                 "fill 0 "+roof+" 50 0 "+roof+" 61 sea_lantern");
            for(int s:new int[]{-1,1}){
                int x=s*3;
                send("fill "+x+" "+y+" 50 "+x+" "+(roof-1)+" 62 dark_oak_planks",
                     "fill "+x+" "+(y+2)+" 50 "+x+" "+(y+2)+" 62 lime_terracotta",
                     "fill "+x+" "+y+" 55 "+x+" "+(y+1)+" 55 air",
                     "fill "+(s*8)+" "+roof+" 51 "+(s*8)+" "+roof+" 61 sea_lantern",
                     "fill "+(s*12)+" "+(y+1)+" 51 "+(s*12)+" "+(y+2)+" 61 light_gray_stained_glass",
                     "fill "+(s*7)+" "+y+" 60 "+(s*10)+" "+(y+1)+" 61 barrel",
                     "fill "+(s*6)+" "+y+" 52 "+(s*8)+" "+y+" 52 polished_andesite",
                     "fill "+(s*4)+" "+(y-1)+" 54 "+(s*9)+" "+(y-1)+" 56 green_terracotta");
            }
        }
        for(var p:new int[][]{{-2,-60,4},{1,-55,34},{-2,-60,44},{6,-55,54},{-6,-60,54},{-5,-55,4}}){
            send("setblock "+p[0]+" "+p[1]+" "+p[2]+" chest[facing=north]{LootTable:\"afterfall:chests/field_supplies\"}");
        }
    }

    private boolean terminal(){return rescue() || scenes.get(scene).name.equals("sweep_terminal");}

    private void annex(){
        send("fill -12 -61 35 12 -50 49 polished_deepslate hollow",
                "fill -11 -60 36 11 -51 48 air",
                "fill -11 -56 36 11 -56 48 smooth_stone",
                "fill -2 -61 36 2 -61 48 smooth_stone",
                "fill -2 -60 35 2 -57 35 air",
                "fill -2 -55 35 2 -51 35 air",
                "fill -2 -56 35 2 -56 35 smooth_stone");
        for(int y:new int[]{-60,-55}){
            int ceiling=y==-60?-56:-50;
            String band=y==-60?"orange_concrete":"light_blue_concrete";
            send("fill -1 "+ceiling+" 37 1 "+ceiling+" 47 sea_lantern",
                 "fill -10 "+(y+1)+" 49 10 "+(y+2)+" 49 light_gray_stained_glass");
            for(int s:new int[]{-1,1}){
                int x=s*3;
                send("fill "+x+" "+y+" 36 "+x+" "+(ceiling-1)+" 48 polished_andesite",
                     "fill "+x+" "+(y+2)+" 36 "+x+" "+(y+2)+" 48 "+band,
                     "fill "+x+" "+y+" 41 "+x+" "+(y+1)+" 41 air",
                     "fill "+(2*s)+" "+(y-1)+" 36 "+(2*s)+" "+(y-1)+" 48 "+band,
                     "fill "+(s*8)+" "+ceiling+" 38 "+(s*8)+" "+ceiling+" 46 sea_lantern",
                     "fill "+(s*12)+" "+(y+1)+" 37 "+(s*12)+" "+(y+2)+" 47 light_blue_stained_glass",
                     "fill "+(s*5)+" "+y+" 37 "+(s*9)+" "+y+" 38 dark_oak_planks",
                     "fill "+(s*9)+" "+y+" 46 "+(s*11)+" "+(y+1)+" 48 barrel",
                     "fill "+(s*5)+" "+y+" 47 "+(s*6)+" "+(y+1)+" 48 bookshelf",
                     "fill "+(s*8)+" "+(y-1)+" 39 "+(s*10)+" "+(y-1)+" 45 stripped_spruce_wood");
            }
        }
        send("summon villager 1.5 -60 -7.5 {Tags:[\"wing3\"],Silent:1b,PersistenceRequired:1b}");
    }

    private void district(){
        var server=mc.getSingleplayerServer();
        server.execute(()->{
            for(var e:com.google.common.collect.ImmutableList.copyOf(server.overworld().getAllEntities()))
                if(!(e instanceof net.minecraft.world.entity.player.Player))e.discard();
        });
        hold("air","air");
        send("gamemode spectator","effect give @s night_vision infinite 0 true",
                "fill -20 -49 -20 20 -49 60 air","fill -5 -60 -11 5 -56 -11 air",
                "fill 15 -60 -4 16 -60 -3 air",
                "tp @s 5 -58.65 -10.4 0 12","fill -32 -61 -15 32 -61 30 polished_andesite",
                "fill -31 -61 -6 31 -61 -2 gray_concrete",
                "fill -4 -61 -12 4 -61 -7 dark_prismarine",
                "setblock 0 -60 -10 chest[facing=south]",
                "fill -4 -60 -11 -3 -59 -11 barrel","fill 3 -60 -11 4 -59 -11 barrel",
                "setblock -2 -60 -11 lantern","setblock 2 -60 -11 lantern");
        for(int x=-30;x<=30;x+=4)send("fill "+x+" -61 -4 "+(x+1)+" -61 -4 yellow_concrete");
        for(int cx:new int[]{-15,15}){
            String wall=cx<0?"bricks":"polished_deepslate",color=cx<0?"orange_concrete":"cyan_concrete";
            send("fill "+(cx-11)+" -60 0 "+(cx+11)+" -55 26 "+wall+" hollow",
                 "fill "+(cx-10)+" -60 1 "+(cx+10)+" -56 25 air",
                 "fill "+(cx-10)+" -61 1 "+(cx+10)+" -61 25 smooth_stone",
                 "fill "+(cx-11)+" -57 0 "+(cx+11)+" -57 0 "+color,
                 "fill "+(cx-1)+" -58 0 "+(cx+1)+" -58 0 sea_lantern",
                 "fill "+cx+" -60 0 "+cx+" -59 0 air",
                 "fill "+cx+" -55 1 "+cx+" -55 25 sea_lantern",
                 "fill "+(cx-2)+" -59 26 "+(cx+2)+" -58 26 light_blue_stained_glass");
            for(int s:new int[]{-1,1}){
                int x=cx+s*3;
                send("fill "+(cx+s*4)+" -59 0 "+(cx+s*9)+" -58 0 light_blue_stained_glass",
                     "fill "+x+" -60 1 "+x+" -56 25 "+(cx<0?"terracotta":"prismarine_bricks"),
                     "fill "+x+" -58 1 "+x+" -58 25 "+color,
                     "fill "+x+" -60 13 "+(cx+s*10)+" -56 13 "+wall,
                     "fill "+(cx+s*2)+" -61 1 "+(cx+s*2)+" -61 25 "+color);
                for(int z:new int[]{7,19}){
                    send("fill "+x+" -60 "+z+" "+x+" -59 "+z+" air",
                         "fill "+(cx+s*7)+" -55 "+(z-4)+" "+(cx+s*7)+" -55 "+(z+4)+" sea_lantern",
                         "fill "+(cx+s*11)+" -59 "+(z-3)+" "+(cx+s*11)+" -58 "+(z+3)+" light_blue_stained_glass",
                         "fill "+(cx+s*6)+" -61 "+(z-1)+" "+(cx+s*9)+" -61 "+(z+1)+" "+color,
                         "fill "+(cx+s*6)+" -60 "+(z-5)+" "+(cx+s*9)+" -59 "+(z-5)+" "+(cx<0?"bookshelf":"barrel"),
                         "setblock "+(cx+s*5)+" -60 "+(z+1)+" chest[facing=north]{LootTable:\"afterfall:chests/field_supplies\"}");
                }
            }
        }
        send("summon villager 0.5 -60 -8.5 "+ROXY);
        int i=0;
        for(int[] at:new int[][]{{-2,-8},{2,-8},{0,-6},{-2,-6},{2,-6}})
            send("summon villager "+(at[0]+.5)+" -60 "+(at[1]+.5)+" {Tags:[\"wing"+(++i)+"\"],Silent:1b,PersistenceRequired:1b}");
        send("execute as @e[type=villager] run attribute @s minecraft:generic.movement_speed base set 0");
        angle=-100;focus=null;
    }

    private static final boolean BOARD_DEMO=Boolean.getBoolean("afterfall.boardDemo");

    private void operate(int t){
        if(t==0){
            focus=new net.minecraft.world.phys.Vec3(1.1,-59.23,-9.5);
            send("gamemode creative","tp @s 2.1 -60 -12.4 0 10","setblock 1 -60 -10 afterfall:command_board");
        }
        if(t==28){
            var pos=new BlockPos(1,-60,-10);
            mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,new net.minecraft.world.phys.BlockHitResult(
                    pos.getCenter().add(0,0,-.5),net.minecraft.core.Direction.NORTH,pos,false));
        }
        if(t==251)send("execute as @e[type=villager] run attribute @s minecraft:generic.movement_speed base set 0.5");
        if(mc.screen instanceof BoardScreen board){
            // Replay normal screen clicks in the recorded fixture. No orders
            // or stock edits bypass the board after the fixture is created.
            int[][] clicks={{47,380,217},{55,75,138},{60,380,217},{68,75,171},{73,380,217},
                {81,75,204},{86,480,217},{94,75,237},{99,480,217},{107,75,270},{112,480,217},
                {123,75,108},{138,241,52},{160,400,180},{181,469,223},{197,469,266},
                {216,449,51},{230,429,135},{240,429,165},{263,258,268}};
            double gui=mc.getWindow().getGuiScale();
            float size=(float)(Math.floor(Math.min((board.width-12f)/546,(board.height-12f)/324)*gui)/gui);
            for(var click:clicks)if(t==click[0]){
                boolean ok=board.mouseClicked(Math.round((board.width-546*size)/2)+click[1]*size,
                        Math.round((board.height-324*size)/2)+click[2]*size,0);
                System.out.println("[board] t="+t+" clicked="+ok);
            }
            if(t==278)board.onClose();
        }
        if(t==278){
            send("gamemode spectator","tp @s 5.1 -58.7 -12.9 0 10");
            focus=null;
        }
    }
    private static final boolean LIFE=Boolean.getBoolean("afterfall.life");
    private final dev.afterfall.SurvivorRehearsal rehearsal=new dev.afterfall.SurvivorRehearsal();
    private void lifeStep(int t){
        if(t==84){
            focus=new net.minecraft.world.phys.Vec3(7.5,-58.82,-6.5);
            send("tp @s 7.78 -60.37 -8.79 0 6");
        }
        if(t==203){
            focus=new net.minecraft.world.phys.Vec3(-1.1,-58.83,-6.55);
            send("tp @s -4.93 -60.18 -7.18 0 5");
        }
        if(t==260){
            focus=new net.minecraft.world.phys.Vec3(.5,-59,-5.5);
            send("tp @s 0.5 -60.34 -10.35 0 6");
        }
        if(t==270)send("afterfall squad board 0 -60 -10");
        if(t==282 && mc.screen instanceof BoardScreen board){
            double gui=mc.getWindow().getGuiScale();
            float scale=(float)(Math.floor(Math.min((board.width-12f)/546,(board.height-12f)/324)*gui)/gui);
            board.mouseClicked(Math.round((board.width-546*scale)/2)+478*scale,
                    Math.round((board.height-324*scale)/2)+50*scale,0);
        }
        if(t==312 && mc.screen instanceof BoardScreen board)board.onClose();
        if(t==84 || t==113 || t==140 || t==166 || t==184 || t==203 || t==260 || t==318){
            var server=mc.getSingleplayerServer();
            server.execute(()->rehearsal.step(server.overworld(),cast,t));
        }
    }
    private static final boolean CAST=Boolean.getBoolean("afterfall.cast");
    private final List<net.minecraft.world.entity.npc.Villager> cast=new ArrayList<>();
    private void castStep(int t){
        if(t==0 || t==31 || t==58){
            double x=t==0?.5:t==31?-1.63:2.63;
            focus=new net.minecraft.world.phys.Vec3(x,-58.97,-5.5);
            send("tp @s "+(x+.22)+" -60.34 "+(t==0?-10.46:-8.24)+" 0 5");
        }
        if(t==84 && LIFE)lifeStep(84);
        if(t==(LIFE?335:84)){
            focus=null;angle=-100;
            var server=mc.getSingleplayerServer();
            server.execute(()->{
                if(cast.size()!=6)throw new IllegalStateException("Missing crew");
                for(var v:cast)v.setNoAi(false);
                if(!dev.afterfall.SupplyRuns.stage(server.overworld(),new BlockPos(0,-60,-10),
                        cast.subList(0,3),cast.subList(3,6),5,2,0))throw new IllegalStateException("No dispatch");
            });
        }
    }
    private void districtStep(int t){
        if(t==(LIFE?334:CAST?83:BOARD_DEMO?249:0))for(int cx:new int[]{-15,15}){
            for(int z:new int[]{9,14,21})send("summon zombie "+(cx+.5)+" -60 "+z+" {IsBaby:0b,PersistenceRequired:1b}");
            for(int s:new int[]{-1,1})for(int z:new int[]{7,19})for(int dz:new int[]{-3,-1,1,3})
                send("summon zombie "+(cx+s*9+.5)+" -60 "+(z+dz+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
        }
        defenseStep("district",t);
        if(LIFE && t>84 && t<335){lifeStep(t);return;}
        if(CAST && t<=(LIFE?335:84)){castStep(t);return;}
        if(BOARD_DEMO && t<=278){operate(t);return;}
        int left=0;
        for(var e:mc.level.entitiesForRendering())if(e instanceof net.minecraft.world.entity.monster.Zombie && e.isAlive())left++;
        for(var e:mc.level.entitiesForRendering()){
            if(!(e instanceof net.minecraft.world.entity.npc.Villager v))continue;
            var item=dev.afterfall.ArmedSurvivors.weapon(v);
            if(!(item.getItem() instanceof mod.pbj.item.GunItem g))continue;
            if(t%5==0)System.out.printf("[block] %d %d %s %.2f %.2f %d%n",t,v.getId(),g.getName(),v.getX(),v.getZ(),left);
            if(!v.getName().getString().equals("Roxy"))continue;
            var point=v.position().add(0,1.14,0);
            focus=focus==null?point:focus.lerp(point,.32);
            double x=v.getX(),z=v.getZ();
            int cx=x<0?-15:15;
            double local=x-cx-.5;
            int side=local>2.95?1:local< -2.95?-1:0;
            int stage=z<.55?(Math.abs(x-.5)<5?0:cx<0?1:2):
                    (cx<0?100:200)+(side==0?(int)((z+2)/7):20+side+(z>13?10:0));
            if(stage==angle)continue;
            angle=stage;focus=point;
            if(stage==0)send("tp @s 3.1 -59.2 -9.45 0 10");
            else if(stage<3)send("tp @s "+(cx+(cx<0?4:-3))+" -59.1 -7.8 0 14");
            else if(side!=0)send("tp @s "+(cx+.5+side*7.3)+" -58.85 "+(z>13?23.8:11.6)+" 0 10");
            else send("tp @s "+(cx+2.3)+" -59.6 "+(z>=19?16.4:Math.min(25.6,6.7+7*(int)((z+2)/7)))+" 0 10");
        }
    }

    private void complex(){
        var server=mc.getSingleplayerServer();
        server.execute(()->{
            for(var e:com.google.common.collect.ImmutableList.copyOf(server.overworld().getAllEntities()))
                if(!(e instanceof net.minecraft.world.entity.player.Player))e.discard();
        });
        hold("air","air");
        send("gamemode spectator","effect give @s night_vision infinite 0 true",
                "tp @s -3 -58.65 -8.7 -24 11",
                "fill -20 -49 -20 20 -49 60 air",
                "fill -14 -61 -9 14 -61 35 deepslate_tiles",
                "fill -12 -60 0 12 -50 35 polished_deepslate hollow",
                "fill -11 -60 1 11 -51 34 air",
                "fill -11 -56 1 11 -56 34 smooth_stone",
                "fill -2 -61 -8 2 -61 34 smooth_stone",
                "fill -1 -58 0 1 -58 0 sea_lantern");
        for(int y:new int[]{-60,-55}){
            String color=y==-60?"orange_concrete":"light_blue_concrete";
            send("fill -12 "+(y+2)+" 0 12 "+(y+2)+" 0 "+color,
                "fill -11 "+y+" 24 11 "+(y+3)+" 24 stone_bricks",
                "fill -2 "+y+" 24 2 "+(y+3)+" 24 air",
                "fill -11 "+(y+1)+" 35 11 "+(y+2)+" 35 light_blue_stained_glass",
                "fill -11 "+(y+1)+" 0 -4 "+(y+2)+" 0 cyan_stained_glass",
                "fill 4 "+(y+1)+" 0 11 "+(y+2)+" 0 cyan_stained_glass");
            int roof=y==-60?-56:-50;
            for(int side:new int[]{-1,1}){
                int x=3*side;
                send("fill "+x+" "+y+" 1 "+x+" "+(y+3)+" 23 cyan_terracotta",
                    "fill "+x+" "+(y+2)+" 1 "+x+" "+(y+2)+" 23 "+color,
                    "fill "+x+" "+y+" 12 "+(11*side)+" "+(y+3)+" 12 polished_andesite",
                    "fill "+(2*side)+" "+(y-1)+" 1 "+(2*side)+" "+(y-1)+" 24 "+color,
                    "fill "+(6*side)+" "+y+" 31 "+(10*side)+" "+(y+1)+" 32 barrel");
                for(int z:new int[]{6,18}){
                    String stuff=(side>0)==(z==6)?"bookshelf":"waxed_cut_copper";
                    send("fill "+x+" "+y+" "+z+" "+x+" "+(y+1)+" "+z+" air",
                        "fill "+(side*12)+" "+(y+1)+" "+(z-3)+" "+(side*12)+" "+(y+2)+" "+(z+3)+" cyan_stained_glass",
                        "fill "+(side*11)+" "+y+" "+(z-4)+" "+(side*11)+" "+(y+1)+" "+(z-2)+" "+stuff,
                        "fill "+(side*6)+" "+y+" "+(z+4)+" "+(side*9)+" "+(y+1)+" "+(z+5)+" "+stuff,
                        "fill "+(side*7)+" "+y+" "+(z-4)+" "+(side*7)+" "+y+" "+(z-2)+" stripped_spruce_wood",
                        "fill "+(side*8)+" "+roof+" "+(z-3)+" "+(side*8)+" "+roof+" "+(z+3)+" sea_lantern",
                        "fill "+(side*6)+" "+(y-1)+" "+(z-1)+" "+(side*9)+" "+(y-1)+" "+(z+1)+" polished_andesite",
                        "fill "+x+" "+(y+2)+" "+z+" "+x+" "+(y+2)+" "+z+" sea_lantern");
                }
            }
            for(int z:new int[]{3,10,15,21,33})
                send("fill -1 "+roof+" "+z+" 1 "+roof+" "+z+" sea_lantern");
        }
        send("fill 0 -60 0 0 -59 0 air","fill -1 -56 26 1 -56 30 air",
                "fill -5 -55 24 5 -52 24 air",
                "fill -2 -60 26 -2 -56 30 stone_bricks","fill 2 -60 26 2 -56 30 stone_bricks",
                "fill -2 -55 26 -2 -55 30 iron_bars","fill 2 -55 26 2 -55 30 iron_bars",
                "fill -2 -55 25 2 -55 25 iron_bars","fill -4 -50 28 4 -50 28 sea_lantern");
        for(int i=0;i<5;i++){
            int z=26+i,y=-60+i;
            if(i>0)send("fill -1 -60 "+z+" 1 "+(y-1)+" "+z+" polished_andesite");
            send("fill -1 "+y+" "+z+" 1 "+y+" "+z+" stone_brick_stairs[facing=south]");
        }
        if(terminal())annex();
        if(rescue())freight();
        if(homeRun())workshops();
        send("summon villager 0.5 -60 -3.5 "+ROXY,
                "summon villager -1.5 -60 -5.5 {Tags:[\"wing1\"],Silent:1b,PersistenceRequired:1b}",
                "summon villager 2.5 -60 -5.5 {Tags:[\"wing2\"],Silent:1b,PersistenceRequired:1b}",
                "execute as @e[type=villager] run attribute @s minecraft:generic.movement_speed base set 0");
        angle=-100;focus=null;
    }

    private void complexStep(int t){
        if(t==0){
            for(int y:new int[]{-60,-55}){
                if(homeRun())for(int x:new int[]{-20,20})for(int z:new int[]{27,30})
                    send("summon zombie "+(x+.5)+" "+y+" "+(z+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
                if(rescue())for(int x:new int[]{-9,9})for(int z:new int[]{54,57})
                    send("summon zombie "+(x+.5)+" "+y+" "+(z+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
                if(terminal())for(int x:new int[]{-9,9})for(int z:new int[]{40,42,44})
                    send("summon zombie "+(x+.5)+" "+y+" "+(z+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
                for(int x:new int[]{-9,9})for(int z:new int[]{6,18})
                    for(int dz:new int[]{-1,2})
                        send("summon zombie "+(x+.5)+" "+y+" "+(z+dz+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
                for(int[] p:new int[][]{{1,10},{-1,15},{0,21},{-6,27},{6,28}})
                    send("summon zombie "+(p[0]+.5)+" "+y+" "+(p[1]+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
            }
        }
        defenseStep(rescue()?"rescue":terminal()?"terminal":"depot",t);
        int count=0;
        for(var e:mc.level.entitiesForRendering())if(e instanceof net.minecraft.world.entity.monster.Zombie && e.isAlive())count++;
        for(var e:mc.level.entitiesForRendering()){
            if(!(e instanceof net.minecraft.world.entity.npc.Villager v))continue;
            var gun=dev.afterfall.ArmedSurvivors.weapon(v);
            if(!(gun.getItem() instanceof mod.pbj.item.GunItem g))continue;
            if(t%5==0)System.out.printf("[floor] depot %d %s %.2f %.2f %.2f %d%n",t,g.getName(),v.getX(),v.getY(),v.getZ(),count);
            if(!g.getName().equals("m4a1"))continue;
            double x=v.getX(),z=v.getZ();
            int y=v.getY()>=-55.6?-55:-60;
            var point=v.position().add(0,1.08,0);
            focus=focus==null?point:focus.lerp(point,.28);
            if(z<-.3){
                if(homeRun() && angle!=-12 && angle!=-100){
                    angle=-12;
                    send("tp @s 4.3 -58.7 -7.9 0 12");
                }
                continue;
            }
            int side=x>3.35?1:x<-2.35?-1:0;
            int bay=z<12?6:18;
            int stage=z>24.4?70+(x>3?1:x<-2?2:0)+(z>=30?4:0):side==0?((int)(z+2)/6):bay+side;
            if(terminal() && z>=35)stage=80+side+(z>=42?4:0);
            if(homeRun() && Math.abs(x-.5)>11.4)stage=95+side;
            if(rescue() && z>=49)stage=90+side+(z>=56?4:0);
            if(y==-55)stage+=100;
            if(angle!=stage){
                angle=stage;
                focus=point;
                if(homeRun() && Math.abs(x-.5)>11.4){
                    send("tp @s "+(.5+side*17.4)+" "+(y+1.1)+" 32.8 0 12");
                }else if(terminal() && z>=35){
                    double cx=side==0?2.4:.5+side*7.7;
                    double cz=side==0?(z>=42?36.7:47.8):(z>=42?36.85:45.85);
                    if(rescue() && z>=49){
                        cz=side==0?(z>=56?50.7:61.8):(z>=56?53.05:58.85);
                        if(side!=0)cx=.5+side*5.1;
                    }
                    send("tp @s "+cx+" "+(y+1.1)+" "+cz+" 0 15");
                }else if(z>24.4){
                    if(y==-60 && z<30 && side==0)send("tp @s -0.8 -58.5 21.3 -9 -4");
                    else if(z>=30)send("tp @s "+(x>3?1.6:-.6)+" "+(y+1.24)+" 34.6 0 14");
                    else if(side!=0)send("tp @s "+(side>0?11.45:-10.6)+" "+(y+1.52)+" 29.7 0 12");
                    else send("tp @s "+(x>3?10:-9)+" "+(y+1.4)+" 33.8 "+(x>3?123:-121)+" 15");
                }else if(side!=0){
                    double cx=.5+side*7.3;
                    send("tp @s "+cx+" "+(y+1.32)+" "+(bay+3.75)+" "+(side>0?154:-154)+" 16");
                }else{
                    double cz=z>18?15.1:Math.min(23.65,6.7+6*((int)(z+2)/6));
                    send("tp @s 2.72 "+(y+1.2)+" "+cz+" "+(z>18?23:156)+" 16");
                }
            }
        }
    }

    private void house(){
        var server=mc.getSingleplayerServer();
        server.execute(()->{
            for(var e:com.google.common.collect.ImmutableList.copyOf(server.overworld().getAllEntities()))
                if(!(e instanceof net.minecraft.world.entity.player.Player))e.discard();
        });
        hold("air","air");
        send("gamemode spectator","effect give @s night_vision infinite 0 true",
            "tp @s 1.65 -58.7 -9.4 9 13",
            "fill -10 -61 -10 10 -61 32 deepslate_tiles",
            "fill -9 -60 0 9 -50 32 polished_deepslate hollow",
            "fill -8 -60 1 8 -51 31 air",
            "fill -8 -56 1 8 -56 31 smooth_stone",
            "fill -8 -60 1 8 -57 15 stone_bricks outline",
            "fill -8 -60 1 8 -57 14 air",
            "fill -8 -60 1 8 -60 14 air",
            "fill -8 -55 18 8 -51 18 cyan_terracotta",
            "fill -8 -54 18 8 -54 18 stripped_spruce_wood",
            "fill -9 -58 0 9 -58 0 yellow_concrete",
            "fill -7 -59 0 -2 -58 0 light_gray_stained_glass",
            "fill 2 -59 0 7 -58 0 light_gray_stained_glass",
            "fill -1 -58 -1 1 -58 -1 polished_andesite_slab",
            "fill -1 -61 -6 1 -61 9 smooth_stone",
            "fill -8 -61 9 8 -61 15 polished_andesite",
            "fill 2 -56 10 4 -56 14 air",
            "fill 1 -60 10 1 -56 14 polished_andesite",
            "fill 5 -60 10 5 -56 14 polished_andesite",
            "fill 1 -55 10 1 -55 14 iron_bars",
            "fill 5 -55 10 5 -55 14 iron_bars",
            "fill 2 -55 9 4 -55 9 iron_bars",
            "fill 2 -56 15 4 -56 30 polished_andesite",
            "fill 0 -60 0 0 -59 0 air","fill 3 -55 18 3 -54 18 air",
            "fill -8 -60 7 -4 -58 7 cyan_terracotta",
            "fill -8 -59 7 -4 -59 7 glass",
            "fill -7 -60 4 -4 -60 4 stripped_spruce_wood",
            "fill 5 -60 6 7 -59 7 barrel","fill -5 -60 12 -2 -59 13 barrel",
            "fill -7 -55 23 -2 -52 23 cyan_terracotta",
            "fill -7 -54 23 -2 -53 23 light_gray_stained_glass",
            "fill 6 -55 26 8 -54 27 waxed_cut_copper",
            "fill -5 -55 27 -2 -54 28 bookshelf",
            "fill -8 -55 30 8 -55 30 dark_oak_planks",
            "fill -6 -53 32 6 -52 32 light_blue_stained_glass",
            "fill 0 -55 21 0 -55 22 barrel");
        for(int i=0;i<5;i++){
            int z=10+i,y=-60+i;
            if(i>0)send("fill 2 -60 "+z+" 4 "+(y-1)+" "+z+" polished_andesite");
            send("fill 2 "+y+" "+z+" 4 "+y+" "+z+" stone_brick_stairs[facing=south]");
        }
        for(int z:new int[]{2,6,10,14,17,21,25,29}){
            int y=z<15?-60:-55;
            for(int x:new int[]{-9,9}){
                send("fill "+x+" "+(y+1)+" "+z+" "+x+" "+(y+2)+" "+(z+2)+" cyan_stained_glass",
                    "fill "+x+" "+y+" "+z+" "+x+" "+y+" "+(z+2)+" stripped_spruce_wood");
            }
            if(z<10 || z>=17)send("fill -5 "+(z<10?-56:-50)+" "+z+" 5 "+(z<10?-56:-50)+" "+z+" sea_lantern");
        }
        send("fill -8 -55 25 8 -51 25 cyan_terracotta",
                "fill -8 -54 25 8 -54 25 stripped_spruce_wood",
                "fill 3 -55 25 3 -54 25 air",
                "fill 0 -54 18 2 -53 18 air","fill 4 -54 18 6 -53 18 air",
                "fill 0 -55 18 2 -55 18 stripped_spruce_wood","fill 4 -55 18 6 -55 18 stripped_spruce_wood",
                "fill 0 -54 25 2 -53 25 air","fill 4 -54 25 6 -53 25 air",
                "fill -5 -53 25 -1 -52 25 light_gray_stained_glass",
                "fill -4 -50 13 4 -50 13 sea_lantern",
                "summon villager 0.5 -60 -3.5 "+ROXY,
                "summon villager -1.5 -60 -5.5 {Tags:[\"wing1\"],Silent:1b,PersistenceRequired:1b}",
                "summon villager 2.5 -60 -5.5 {Tags:[\"wing2\"],Silent:1b,PersistenceRequired:1b}",
                "execute as @e[type=villager] run attribute @s minecraft:generic.movement_speed base set 0");
    }

    private static void door(net.minecraft.server.level.ServerLevel level,int x,int y,int z){
        var at=new net.minecraft.core.BlockPos(x,y,z);
        var door=net.minecraft.world.level.block.Blocks.OAK_DOOR.defaultBlockState();
        if(z!=0 && (Math.abs(x)==12 || Math.abs(x)==18) || Math.abs(x)==3 && (z==55 || z==41 || (z==6 || z==18) && level.getBlockState(at.north()).is(net.minecraft.world.level.block.Blocks.CYAN_TERRACOTTA)))
            door=door.setValue(net.minecraft.world.level.block.DoorBlock.FACING,x<0?Direction.WEST:Direction.EAST);
        level.setBlock(at,door,2);
        level.setBlock(at.above(),door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER),2);
    }

    private int angle;
    private void houseStep(String camera,int t){
        boolean loft=camera.equals("loft") || camera.equals("office");
        if(t==0){
            if(loft){
                send("fill 0 -53 25 2 -53 25 cyan_terracotta","fill 4 -53 25 6 -53 25 cyan_terracotta",
                        "fill 0 -53 18 2 -53 18 cyan_terracotta","fill 4 -53 18 6 -53 18 cyan_terracotta",
                        "fill -7 -55 18 -7 -53 18 bookshelf","fill 7 -55 19 7 -54 20 barrel");
            }
            angle=0;
            for(int[] pos:new int[][]{{-2,6},{3,7},{0,9},{6,9},{-3,10},{-1,13},
                    {2,23},{5,24},{0,22},{-3,21},{-1,27},{4,28},{1,29},{6,29}}){
                send("summon zombie "+(pos[0]+.5)+" "+(pos[1]<18?-60:-55)+" "+(pos[1]+.5)+" {IsBaby:0b,PersistenceRequired:1b}");
            }
        }
        defenseStep(camera,t);
        if(t%5!=0)return;
        int count=0;
        for(var e:mc.level.entitiesForRendering())if(e instanceof net.minecraft.world.entity.monster.Zombie && e.isAlive())count++;
        for(var e:mc.level.entitiesForRendering()){
            if(!(e instanceof net.minecraft.world.entity.npc.Villager v))continue;
            var gun=dev.afterfall.ArmedSurvivors.weapon(v);
            if(!(gun.getItem() instanceof mod.pbj.item.GunItem g))continue;
            System.out.printf("[floor] %s %d %s %.2f %.2f %.2f %d%n",camera,t,g.getName(),v.getX(),v.getY(),v.getZ(),count);
            if(!g.getName().equals("m4a1"))continue;
            int stage=v.getZ()>24.2?6:v.getZ()>18.8?5:v.getZ()>13?4:v.getZ()>7?3:v.getZ()>1?2:v.getZ()>-2?1:0;
            if(stage<=angle)continue;
            angle=stage;
            if(loft){
                boolean wide=camera.equals("loft");
                send("tp @s "+switch(stage){
                    case 1 -> "3.65 -59.4 3.35 126 12";
                    case 2 -> wide?"0.14 -58.76 1.42 -39 14":"8.48 -58.88 3.85 69 11";
                    case 3 -> wide?"3.5 -58.9 4.75 0 -6":"1.0 -58.4 5.5 -17 -3";
                    case 4 -> wide?"3.5 -54.1 11.6 0 12":"7.5 -53.84 15.5 90 17";
                    case 5 -> wide?"-0.72 -53.7 20.4 -79 15":"7.9 -53.6 22 95 17";
                    default -> wide?"0.2 -53.6 27.4 -94 16":"7.95 -53.73 28 105 16";
                });
                continue;
            }
            boolean alt=camera.equals("side");
            send("tp @s "+switch(stage){
                case 1 -> alt?"3.9 -59.25 3.2 125 10":"-1.6 -59.52 2.55 -145 10";
                case 2 -> alt?"7.9 -58.75 4.3 86 14":"0.04 -58.54 1.2 -40 14";
                case 3 -> alt?"-2 -58.55 9.5 -64 -4":"3.5 -58.7 5 0 -8";
                case 4 -> alt?"-1.2 -54.8 16.8 -104 10":"3.75 -54.11 11 1 10";
                case 5 -> alt?"7.9 -53.8 21 95 15":"-0.5 -53.75 21.7 -100 17";
                default -> alt?"7.9 -53.7 28 105 17":"0.2 -53.72 29 -124 13";
            });
        }
    }

    private boolean mobile(){return scenes.get(scene).name.startsWith("mobile_");}
    private void defense(String camera){
        if(mobile()){
            // The development recorder owns a fresh level. Discard the actors
            // between encounters without carrying death particles into the next take.
            var server=mc.getSingleplayerServer();
            server.execute(()->{
                for(var e:com.google.common.collect.ImmutableList.copyOf(server.overworld().getAllEntities()))
                    if(!(e instanceof net.minecraft.world.entity.player.Player))e.discard();
            });
            hold("air","air");
        }else home(0);
        send("gamemode spectator","effect give @s night_vision infinite 0 true",
                "fill -13 -61 -7 13 -61 27 polished_deepslate",
                "fill 13 -60 -7 13 -49 27 deepslate_tiles",
                "fill 13 -57 -7 13 -57 26 orange_concrete",
                "fill -13 -60 -7 -13 -49 27 deepslate_tiles",
                "fill -13 -60 27 13 -49 27 deepslate_tiles",
                "fill -13 -60 -7 13 -49 -7 deepslate_tiles",
                "fill -12 -57 -7 12 -57 -7 orange_concrete",
                "fill -13 -57 -6 -13 -57 26 orange_concrete",
                "fill -8 -61 2 8 -61 2 yellow_concrete",
                "fill -5 -61 3 -5 -61 25 smooth_stone","fill 5 -61 3 5 -61 25 smooth_stone");
        for(int i=-10;i<=10;i+=5){
            send("fill "+i+" -60 -6 "+i+" -49 -6 polished_basalt",
                    "fill "+i+" -54 -5 "+i+" -54 -5 sea_lantern",
                    "fill "+i+" -60 26 "+i+" -49 26 polished_basalt",
                    "fill "+(i+1)+" -60 26 "+(i+4)+" -56 26 iron_block");
        }
        for(int z=-4;z<=24;z+=6){
            send("fill -12 -60 "+z+" -12 -49 "+z+" polished_basalt",
                    "fill -12 -54 "+(z+1)+" -12 -52 "+(z+5)+" cyan_stained_glass",
                    "fill -11 -55 "+z+" -11 -55 "+z+" sea_lantern",
                    "fill -12 -50 "+z+" 12 -50 "+z+" gray_concrete",
                    "fill -1 -50 "+z+" 1 -50 "+z+" sea_lantern");
        }
        send("fill -9 -60 3 -7 -58 9 weathered_cut_copper","fill -8 -60 10 -6 -59 11 barrel",
                "fill -9 -60 -4 -6 -59 -2 barrel","fill 6 -60 -4 9 -58 -1 red_terracotta",
                "fill 7 -60 15 9 -58 20 oxidized_cut_copper",
                "fill -4 -60 26 4 -56 26 black_concrete",
                "tp @s "+switch(camera){
                    case "watch" -> "0.25 -59.4 5.15 -178 11";
                    case "moving" -> "0.48 -56.52 -4.85 0 22";
                    case "cross" -> "9.55 -57.81 4.05 87 13";
                    case "close" -> "5.02 -59.06 4.38 143 15";
                    case "high" -> "4.5 -53.0 -4.55 21 36";
                    case "team" -> "1.45 -59.85 5.55 170 8";
                    case "line" -> "8.6 -58.4 6.2 103 11";
                    case "rifle" -> "2.42 -60.12 2.22 121 11";
                    case "pump" -> "2.77 -60.02 1.77 111 12";
                    default -> "2.5 -58.9 -4.35 18 13";
                });
        if(mobile()){
            send("fill -1 -60 1 1 -60 1 waxed_cut_copper",
                    "fill -5 -60 2 -3 -60 2 waxed_oxidized_cut_copper",
                    "fill 3 -60 2 5 -60 2 waxed_oxidized_cut_copper",
                    "fill -3 -60 -2 -2 -59 -2 barrel",
                    "fill 2 -60 -2 3 -59 -2 barrel",
                    "fill -6 -60 7 -5 -59 8 barrel","fill 5 -60 7 6 -59 8 barrel");
        }
        for(int i=0;i<3;i++){
            double x=i==0?.5:i==1?-2.15:3.15;
            if(mobile())x=i==0?1.46:i==1?-3.5:4.5;
            String data=i==0?ROXY:"{Tags:[\"wing"+i+"\"],Silent:1b,PersistenceRequired:1b}";
            send("summon villager "+x+" -60 "+(mobile()?(i==0?3.52:-.45):i==0?1.05:-.65)+" "+data);
        }
        send("execute as @e[type=villager] run attribute @s minecraft:generic.movement_speed base set 0");
    }

    private void defenseStep(String camera,int t){
        boolean district=camera.equals("district"),haul=homeRun(),moving=mobile(),building=inside(),relief=district || camera.equals("rescue"),large=relief || camera.equals("terminal");
        if(t==0){
            var server=mc.getSingleplayerServer();
            server.execute(()->{
                var group=new ArrayList<net.minecraft.world.entity.npc.Villager>();
                if(district){
                    for(int cx:new int[]{-15,15}){
                        door(server.overworld(),cx,-60,0);
                        for(int s:new int[]{-1,1})for(int z:new int[]{7,19})door(server.overworld(),cx+s*3,-60,z);
                    }
                }else if(building){
                    door(server.overworld(),0,-60,0);
                    if(large || camera.equals("depot")){
                        if(haul)for(int y:new int[]{-60,-55})for(int x:new int[]{-12,12})door(server.overworld(),x,y,28);
                        if(relief)for(int y:new int[]{-60,-55})for(int x:new int[]{-3,3})door(server.overworld(),x,y,55);
                        if(large)for(int y:new int[]{-60,-55})for(int x:new int[]{-3,3})door(server.overworld(),x,y,41);
                        for(int y:new int[]{-60,-55})for(int x:new int[]{-3,3})for(int z:new int[]{6,18})
                            door(server.overworld(),x,y,z);
                    }else{
                        door(server.overworld(),3,-55,18);
                        door(server.overworld(),3,-55,25);
                    }
                }
                // Removing prior drops mutates the level's live entity iterator.
                for(var e:com.google.common.collect.ImmutableList.copyOf(server.overworld().getAllEntities())){
                    if(e instanceof net.minecraft.world.entity.item.ItemEntity){e.discard();continue;}
                    if(!(e instanceof net.minecraft.world.entity.npc.Villager v) || !v.isAlive())continue;
                    if(building)group.add(v);
                    if(moving || building)v.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(.5);
                    boolean center=v.getTags().contains("afterfall.roxy_preview");
                    boolean wing=v.getTags().contains("wing1");
                    boolean fourth=large && v.getTags().contains("wing3");
                    if(!center){
                        var clothes=v.getTags().contains("wing4")?new String[]{"glacier_parka","thermal_knit","snow_pants","snow_boots"}
                                :v.getTags().contains("wing5")?new String[]{"high_vis_vest","mechanic_shirt","workshop_trousers","steel_toe_boots"}
                                :fourth?new String[]{"racing_jacket","campus_tee","indigo_jeans","court_sneakers"}:wing?new String[]{"varsity_jacket","campus_tee","indigo_jeans","court_sneakers"}
                                :new String[]{"ranger_jacket","olive_henley","trail_trousers","hiking_boots"};
                        for(int slot=0;slot<4;slot++){
                            var id=net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("afterfall",clothes[slot]);
                            dev.afterfall.RoxyWardrobe.Slot.values()[slot].put(v,new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id)));
                        }
                    }
                    String weapon=v.getTags().contains("wing4")?"mp5":v.getTags().contains("wing5")?"glock17":fourth?"glock17":center?(camera.equals("pump")?"m870":"m4a1"):wing?"mp5":camera.equals("pump")?"glock17":"m870";
                    var item=new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("pointblank",weapon)));
                    var gun=(mod.pbj.item.GunItem)item.getItem();
                    gun.inventoryTick(item,v.level(),v,0,true);
                    var mode=mod.pbj.item.GunItem.getFireModeInstance(item);
                    mod.pbj.item.GunItem.setAmmo(item,mode,large?(center?(district?9:18):wing || v.getTags().contains("wing4")?26:fourth || v.getTags().contains("wing5")?17:6):camera.equals("depot")?(center?12:wing?16:6):building?(center?7:wing?13:6):moving?(center?2:wing?8:5):center?2:wing?4:3);
                    var ammo=gun.getCompatibleAmmo().stream().filter(a->!a.getName().equals("ammocreative")).findFirst().orElseThrow();
                    v.getInventory().setItem(0,new net.minecraft.world.item.ItemStack(ammo,building?64:32));
                    if(relief){
                        if(!district && (haul?center:wing))v.setHealth(v.getMaxHealth()-4);
                        v.getInventory().setItem(2,new net.minecraft.world.item.ItemStack(ammo,32));
                        var dressing=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("afterfall","bandage"));
                        v.getInventory().setItem(1,new net.minecraft.world.item.ItemStack(dressing,3));
                        if(haul && center)v.getInventory().clearContent();
                        if(haul && wing){
                            var rifle=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("pointblank","ammo556"));
                            v.getInventory().setItem(3,new net.minecraft.world.item.ItemStack(rifle,64));
                            v.getInventory().setItem(4,new net.minecraft.world.item.ItemStack(rifle,32));
                        }
                        System.out.println("[roster] "+v.getId()+" "+weapon+" hp="+v.getHealth());
                    }
                    v.setItemInHand(InteractionHand.OFF_HAND,item);
                }
                if(district){
                    var base=new BlockPos(0,-60,-10);
                    group.sort(java.util.Comparator.comparingInt(v->{
                        for(int i=1;i<=5;i++)if(v.getTags().contains("wing"+i))return i;
                        return 0;
                    }));
                    if(CAST){
                        cast.clear();cast.addAll(group);
                        String[] names={"Roxy","Ezra","Mara","Cole","Nico","Jules"};
                        int[] spots={2,0,1,3,4,5};
                        for(int j=0;j<group.size();j++){
                            var v=group.get(j);
                            v.setCustomName(net.minecraft.network.chat.Component.literal(names[j]));
                            if(j>0)dev.afterfall.RoxyWardrobe.identify(v,dev.afterfall.SurvivorLook.valueOf(names[j].toUpperCase(java.util.Locale.ROOT)));
                            v.setNoAi(true);
                            v.moveTo(.5+(spots[j]-2.5)*1.42,-60,-5.5,180,0);
                            v.setYHeadRot(180);v.setYBodyRot(180);
                        }
                        return;
                    }
                    if(BOARD_DEMO){
                        var box=(net.minecraft.world.Container)server.overworld().getBlockEntity(base);
                        var roxy=group.getFirst();
                        var rifle=roxy.getOffhandItem();
                        var ammo=((mod.pbj.item.GunItem)rifle.getItem()).getCompatibleAmmo().stream()
                                .filter(a->!a.getName().equals("ammocreative")).findFirst().orElseThrow();
                        var spare=group.getLast().getOffhandItem().copy();
                        roxy.setItemInHand(InteractionHand.OFF_HAND,spare);
                        box.setItem(0,rifle);
                        box.setItem(1,new net.minecraft.world.item.ItemStack(ammo,32));
                        box.setItem(2,roxy.getInventory().getItem(1).copyWithCount(2));
                        roxy.getInventory().setItem(2,net.minecraft.world.item.ItemStack.EMPTY);
                        String[] names={"Roxy","Ezra","Mara","Cole","Nico","Jules"};
                        for(int j=0;j<group.size();j++){
                            var guard=group.get(j);
                            guard.setCustomName(net.minecraft.network.chat.Component.literal(names[j]));
                            if(j>0)dev.afterfall.RoxyWardrobe.identify(guard,dev.afterfall.SurvivorLook.valueOf(names[j].toUpperCase(java.util.Locale.ROOT)));
                            guard.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(.0001);
                        }
                        return;
                    }
                    boolean enabled=dev.afterfall.SupplyRuns.stage(server.overworld(),base,
                            group.subList(0,3),group.subList(3,6),5,2,0);
                    System.out.println("[district] watch "+enabled);
                }else if(building){
                    group.sort(java.util.Comparator.comparingInt(v->v.getTags().contains("afterfall.roxy_preview")?0:v.getTags().contains("wing1")?1:v.getTags().contains("wing3")?3:2));
                    int size=haul?dev.afterfall.BuildingSweep.search(server.overworld(),group,new BlockPos(0,-60,2),new BlockPos(0,-60,-8))
                            :large || camera.equals("depot")?dev.afterfall.BuildingSweep.search(server.overworld(),group,new BlockPos(0,-60,2))
                            :dev.afterfall.BuildingSweep.start(server.overworld(),group,new net.minecraft.core.BlockPos(3,-55,28));
                    System.out.println("[building] ordered "+size);
                }
            });
        }
        if(moving && (t==1 || t==58 || t==122 || t==188 || t==235)){
            for(int x:new int[]{0,-3,3,-1,2,4}){
                send("summon zombie "+(x+.5)+" -60 "+(t==1?14+Math.abs(x):13+Math.abs(x))+" {IsBaby:0b,PersistenceRequired:1b}");
            }
        }
        if(!moving && !building && (t==1 || t==62 || t==130)){
            for(int x:new int[]{0,-3,3,-1,2}){
                send("summon zombie "+(x+.5)+" -60 "+(t==1?10+Math.abs(x):15+Math.abs(x))+" {IsBaby:0b,PersistenceRequired:1b}");
            }
        }
        if(t%5==0){
            for(var e:mc.level.entitiesForRendering()){
                if(!(e instanceof net.minecraft.world.entity.npc.Villager v))continue;
                var held=dev.afterfall.ArmedSurvivors.weapon(v);
                if(!(held.getItem() instanceof mod.pbj.item.GunItem gun))continue;
                var mode=mod.pbj.item.GunItem.getFireModeInstance(held);
                if(mode!=null)System.out.println("[squad] "+camera+" "+t+" "+gun.getName()+" "+mod.pbj.item.GunItem.getAmmo(held,mode)+" "+dev.afterfall.ArmedSurvivors.pose(v)+" x="+v.getX()+" z="+v.getZ()+" low="+v.isShiftKeyDown());
            }
        }
    }

    private void drill(String gun){
        home(0);
        send("tp @s 0.5 -60 -9 0 0","effect clear @s","effect give @s night_vision infinite 0 true",
             "fill -2 -59 16 2 -58 16 target",
             "summon zombie 0.5 -60 14 {NoAI:1b,Silent:1b,PersistenceRequired:1b}");
    }

    private void drillStep(int t){
        var p=mc.player;
        var item=p.getMainHandItem();
        if(!(item.getItem() instanceof mod.pbj.item.GunItem gun))return;
        var state=mod.pbj.client.GunClientState.getMainHeldState();
        mc.options.keyUp.setDown(t<62 || t>=77 && t<90);
        mc.options.keySprint.setDown(t>=32 && t<64);
        if(t==64)p.setSprinting(false);
        if(state==null)return;
        if(t==73 || t==105 || t==205 || t==234)state.setAiming(t==73 || t==205);
        if(t==20 || t==53 || t==84 || t==101 || t==221)
            System.out.println("[drill] "+t+" trigger="+gun.tryFire(p,item,null)+" sprint="+p.isSprinting());
        if(t==22 || t==55 || t==86 || t==103 || t==223)gun.setTriggerOff(p,item);
        if(t==120 || t==133 && !state.isReloading())
            System.out.println("[drill] "+t+" reload="+gun.tryReload(p,item));
        if(t%4==0 || t==239)
            System.out.printf("[drill] %s t=%d z=%.2f sprint=%s aim=%s state=%s phase=%s iter=%d ammo=%d%n",
                    gun.getName(),t,p.getZ(),p.isSprinting(),state.isAiming(),state.getFireState(),state.getReloadPhase(),
                    state.getReloadIterationIndex(),mod.pbj.item.GunItem.getAmmo(item,mod.pbj.item.GunItem.getFireModeInstance(item)));
    }

    private void range(String gun,boolean npc){
        home(0);
        send("effect clear @s","effect give @s night_vision infinite 0 true",
                "fill -6 -60 17 6 -55 17 polished_andesite","fill -1 -59 16 1 -58 16 target");
        if(npc)send("tp @s 3.9 -60 2.4 119 10",
                "summon villager 0.5 -60 0.5 {CustomName:'{\"text\":\"Roxy\"}',Tags:[\"afterfall.roxy_preview\",\"afterfall.alley\"],Silent:1b}",
                "attribute @e[type=villager,limit=1] minecraft:generic.movement_speed base set 0");

        send("summon zombie 0.5 -60 12 {NoAI:1b,Silent:1b,Health:100f,attributes:[{id:'minecraft:generic.max_health',base:100.0d}]}");
    }
    private void loadRange(){
        var server=mc.getSingleplayerServer();
        var id=mc.player.getUUID();
        var clip=scenes.get(scene).name;
        boolean npc=clip.startsWith("npc_") || clip.startsWith("civilian_");
        String weapon=clip.substring(clip.indexOf('_')+1);
        server.execute(()->{
            for(var e:server.overworld().getAllEntities()){
                if(!(e instanceof net.minecraft.world.entity.LivingEntity l) || !l.isAlive() || !(npc?e.getTags().contains("afterfall.roxy_preview"):e.getUUID().equals(id)))continue;
                var item=new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("pointblank",weapon)));
                if(item.getItem() instanceof mod.pbj.item.GunItem gun){
                    gun.inventoryTick(item,l.level(),l,0,true);
                    var mode=mod.pbj.item.GunItem.getFireModeInstance(item);
                    int rounds=gun.getMaxAmmoCapacity(item,mode);
                    mod.pbj.item.GunItem.setAmmo(item,mode,rounds);
                    if(clip.startsWith("move") && l instanceof net.minecraft.world.entity.player.Player p){
                        var ammo=gun.getCompatibleAmmo().stream().filter(a->!a.getName().equals("ammocreative")).findFirst().orElseThrow();
                        p.getInventory().setItem(31,new net.minecraft.world.item.ItemStack(ammo,48));

                    }
                    if(clip.startsWith("civilian_"))l.setCustomName(null);
                    l.setItemInHand(npc?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND,item);
                    System.out.println("[range] "+l.getName().getString()+" "+gun.getName()+" loaded "+rounds);
                }
            }
        });
    }
    private void fire(int t){
        var p=mc.player;
        var stack=p.getMainHandItem();
        if(!(stack.getItem() instanceof mod.pbj.item.GunItem gun))return;
        if(mc.options.getCameraType()==CameraType.FIRST_PERSON && (t==36 || t==69)){
            var state=mod.pbj.client.GunClientState.getMainHeldState();
            if(state!=null)state.setAiming(t==36);
        }
        if(t%18==12){
            boolean fired=gun.tryFire(p,stack,null);
            System.out.println("[range] "+gun.getName()+" t="+t+" fire="+fired+" ammo="+mod.pbj.item.GunItem.getAmmo(stack,mod.pbj.item.GunItem.getFireModeInstance(stack)));
        }
        if(t%18==15)gun.setTriggerOff(p,stack);
    }

    private void studio(){
        send("gamerule doMobSpawning false","gamerule doDaylightCycle false","gamerule doWeatherCycle false","gamerule sendCommandFeedback false",
            "gamerule doInsomnia false","time set noon","weather clear","gamerule announceAdvancements false","gamerule doMobLoot false",
            "gamerule doTileDrops false","effect give @s night_vision infinite 0 true","difficulty normal",
            "fill -20 -61 -20 20 -61 60 smooth_stone","fill -20 -49 -20 20 -49 60 smooth_quartz",
            // A solid wall behind the spawn point.
            "fill -4 -60 -11 4 -57 -11 stone_bricks");
        for(int i=0;i<5;i++){
            send("fill 11 "+(-60+i)+" "+(4+i)+" 13 "+(-60+i)+" "+(4+i)+" stone_brick_stairs[facing=south]");
            send("fill 11 "+(-60+i)+" "+(13-i)+" 13 "+(-60+i)+" "+(13-i)+" stone_brick_stairs[facing=north]");
            if(i>0)send("fill 11 -60 "+(4+i)+" 13 "+(-61+i)+" "+(13-i)+" stone_bricks");
        }
        send("fill 15 -60 -4 16 -60 -3 smooth_stone_slab","fill 14 -60 -4 14 -60 -3 air");
        if(scenes.stream().anyMatch(s->s.name.startsWith("move") || s.name.equals("tp_m4a1") || s.name.equals("fp_glock17"))){
            send("fill -16 -60 -15 16 -51 -15 smooth_stone","fill -16 -60 -15 -16 -51 17 smooth_stone",
                "fill 16 -60 -15 16 -51 17 smooth_stone","fill -16 -60 17 16 -51 17 smooth_stone",
                "fill -16 -50 -15 16 -50 17 gray_concrete","fill -15 -61 -14 15 -61 16 polished_deepslate",
                "fill -15 -60 15 -4 -56 15 polished_andesite","fill 4 -60 15 15 -56 15 polished_andesite");
            for(int i=-12;i<=12;i+=6){
                send("fill "+i+" -50 -14 "+i+" -50 16 sea_lantern","fill "+i+" -60 16 "+i+" -51 16 polished_basalt",
                    "fill -15 -60 "+i+" -15 -51 "+i+" polished_basalt","fill 15 -60 "+i+" 15 -51 "+i+" polished_basalt",
                    "fill "+i+" -55 16 "+i+" -55 16 ochre_froglight");
            }
            for(int x:new int[]{-2,3})send("fill "+x+" -61 -10 "+x+" -61 16 yellow_concrete");
            for(int x:new int[]{-10,-6,6,10})send("fill "+x+" -59 14 "+x+" -58 14 target");
            for(int x:new int[]{-16,16})send("fill "+x+" -57 -14 "+x+" -57 16 yellow_concrete",
                    "fill "+x+" -53 -14 "+x+" -53 16 sea_lantern");
        }
        send("afterfall skin roxy");
        wear(0,"alley_jacket","ash_crop_top","strap_cargos","midnight_high_tops");
    }
    private void tick(){
        if(!started){
            if(mc.getOverlay()==null && mc.screen instanceof TitleScreen){
                started=true;
                if(Boolean.getBoolean("afterfall.studioHidden"))
                    org.lwjgl.glfw.GLFW.glfwHideWindow(mc.getWindow().getWindow());
                mc.options.pauseOnLostFocus=false;
                mc.createWorldOpenFlows().createFreshLevel("showcase"+System.currentTimeMillis(),
                    new LevelSettings("showcase",GameType.CREATIVE,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                    new WorldOptions(7,false,false),
                    access->access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),mc.screen);
            }
            return;
        }
        if(mc.level==null || mc.player==null)return;
        if(mc.screen!=null && !(mc.screen instanceof BoardScreen))mc.setScreen(null);
        if(Boolean.getBoolean("afterfall.studioHidden") && mc.mouseHandler.isMouseGrabbed())mc.mouseHandler.releaseMouse();
        warmup++;
        if(warmup==40)studio();
        if(warmup==70)equip(0,1,2,3);
        if(warmup==90)send("tick rate "+Integer.getInteger("afterfall.rate",8));
        if(warmup<110)return;
        if(scene<0 || clock>=SETTLE+scenes.get(scene).ticks){
            if(scene>=0)System.out.printf("[showcase] %s: %d frames, %.1f ms each, %d entities%n",scenes.get(scene).name,drawn,
                    (System.nanoTime()-began)/1e6/Math.max(1,drawn),mc.level.getEntityCount());
            drawn=0;began=System.nanoTime();
            if(scene>=0 && scenes.get(scene).name.equals("fp_left"))mc.options.mainHand().set(originalSide);
            release();
            scene++;clock=0;frame=0;
            if(scene>=scenes.size()){mc.stop();return;}
            var s=scenes.get(scene);
            mc.options.setCameraType(s.first?CameraType.FIRST_PERSON:CameraType.THIRD_PERSON_BACK);
            mc.gui.getChat().clearMessages(false);
            mc.options.hideGui=!(s.name.startsWith("fp_") || s.name.startsWith("movefp_"));
            s.setup.run();
        }
        if(scenes.get(scene).name.matches("(fp|tp|npc|civilian|movefp|movetp)_(m4a1|glock17|mp5|m870)")){
            var s=scenes.get(scene);
            if(clock==11)loadRange();
            mc.options.setCameraType(s.first?CameraType.FIRST_PERSON:CameraType.THIRD_PERSON_BACK);
            if(!s.name.startsWith("npc_") && !s.name.startsWith("civilian_")){
                mc.player.yBodyRot=mc.player.yBodyRotO=mc.player.yHeadRot=mc.player.yHeadRotO=0;
                mc.player.setYRot(0);
                if(!s.first)mc.player.setXRot(0);
            }
        }
        if(clock>=SETTLE){
            mc.gui.getChat().clearMessages(false);
            mc.getToasts().clear();
            if(!scenes.get(scene).first && !scenes.get(scene).name.equals("look_around") && !scenes.get(scene).name.equals("turn_in_place"))mc.player.setXRot(0);
            scenes.get(scene).step.accept(clock-SETTLE);
            shoot=true;
        }
        clock++;
    }
    private void capture(){
        drawn++;
        if(!shoot || scene<0 || scene>=scenes.size())return;
        shoot=false;
        var image=Screenshot.takeScreenshot(mc.getMainRenderTarget());
        var file=new File(output,scenes.get(scene).name+"/"+String.format("%04d.png",frame++));
        file.getParentFile().mkdirs();
        Util.ioPool().execute(()->{
            try(image){image.writeToFile(file);}
            catch(java.io.IOException e){throw new java.io.UncheckedIOException(e);}
        });
    }
}
