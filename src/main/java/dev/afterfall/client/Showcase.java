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
    private final List<Scene> scenes=new ArrayList<>();
    private final File output=new File("showcase");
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
            if(scene<0 || scene>=scenes.size() || scenes.get(scene).first || mc.player==null)return;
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
        send("gamemode creative","kill @e[type=!player]","tp @s 0.5 -60 0.5 "+yaw+" 0");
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
        IntConsumer walk=t->o.keyUp.setDown(true);
        IntConsumer sprint=t->{o.keyUp.setDown(true);o.keySprint.setDown(true);};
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
        add("wall_third",50,115,6,()->{home(0);send("tp @s 0.5 -60 -9.75 180 0");},none);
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
        view("fp_switch",50,()->{home(0);send("item replace entity @s hotbar.0 with iron_sword","item replace entity @s hotbar.1 with iron_axe","item replace entity @s hotbar.2 with air");},
            t->mc.player.getInventory().selected=t<14?0:t<30?1:2);
        view("fp_wall",50,()->{home(0);mc.player.getInventory().selected=0;send("tp @s 0.5 -60 -5.5 180 0");hold("iron_sword","air");},walk);
        add("hood_up",60,150,8,()->{home(0);act(ClothingAction.HOOD,0);},t->o.keyUp.setDown(t>30));
        add("hood_up_front",30,180,4,()->home(0),none);
        add("hood_down",30,20,8,()->{home(0);act(ClothingAction.HOOD,0);},none);
        add("no_jacket_run",50,125,6,()->{home(0);act(ClothingAction.STORE,0);},sprint);
        view("fp_no_jacket",40,()->{home(0);hold("iron_sword","air");},t->swing(t,14));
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

    private void studio(){
        send("gamerule doMobSpawning false","gamerule doDaylightCycle false","gamerule doWeatherCycle false","gamerule sendCommandFeedback false",
            "gamerule doInsomnia false","time set 2500","kill @e[type=!player]","difficulty normal",
            "fill -20 -61 -20 20 -61 60 smooth_stone","fill -20 -49 -20 20 -49 60 ice",
            // A solid wall behind the spawn point.
            "fill -4 -60 -11 4 -57 -11 stone_bricks");
        for(int i=0;i<5;i++){
            send("fill 11 "+(-60+i)+" "+(4+i)+" 13 "+(-60+i)+" "+(4+i)+" stone_brick_stairs[facing=south]");
            send("fill 11 "+(-60+i)+" "+(13-i)+" 13 "+(-60+i)+" "+(13-i)+" stone_brick_stairs[facing=north]");
            if(i>0)send("fill 11 -60 "+(4+i)+" 13 "+(-61+i)+" "+(13-i)+" stone_bricks");
        }
        send("fill 15 -60 -4 16 -60 -3 smooth_stone_slab","fill 14 -60 -4 14 -60 -3 air");
        send("afterfall skin roxy");
        wear(0,"alley_jacket","ash_crop_top","strap_cargos","midnight_high_tops");
    }
    private void tick(){
        if(!started){
            if(mc.getOverlay()==null && mc.screen instanceof TitleScreen){
                started=true;
                mc.createWorldOpenFlows().createFreshLevel("showcase"+System.currentTimeMillis(),
                    new LevelSettings("showcase",GameType.CREATIVE,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                    new WorldOptions(7,false,false),
                    access->access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),mc.screen);
            }
            return;
        }
        if(mc.level==null || mc.player==null)return;
        if(mc.screen!=null)mc.setScreen(null);
        warmup++;
        if(warmup==40)studio();
        if(warmup==70)equip(0,1,2,3);
        if(warmup==90)send("tick rate 8");
        if(warmup<110)return;
        if(scene<0 || clock>=SETTLE+scenes.get(scene).ticks){
            if(scene>=0)System.out.printf("[showcase] %s: %d frames, %.1f ms each, %d entities%n",scenes.get(scene).name,drawn,
                    (System.nanoTime()-began)/1e6/Math.max(1,drawn),mc.level.getEntityCount());
            drawn=0;began=System.nanoTime();
            release();
            scene++;clock=0;frame=0;
            if(scene>=scenes.size()){mc.stop();return;}
            var s=scenes.get(scene);
            mc.options.setCameraType(s.first?CameraType.FIRST_PERSON:CameraType.THIRD_PERSON_BACK);
            mc.gui.getChat().clearMessages(false);
            mc.options.hideGui=!s.name.startsWith("fp_");
            s.setup.run();
        }
        if(clock>=SETTLE){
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
