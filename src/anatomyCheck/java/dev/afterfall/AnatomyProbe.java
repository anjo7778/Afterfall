package dev.afterfall;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import com.mojang.logging.LogUtils;

@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class AnatomyProbe {
 static final String WORLD="Lab-"+UUID.randomUUID();
 static volatile String stage="title", shot="";

 static volatile int tick;
 static int y;
 static boolean gore;
 static final List<Mob> mobs=new ArrayList<>();
 static Infected a,b;
 static Survivor medic;
 static Remains dragged;
 static ServerLevel level;
 static UUID zId;

 static void log(String s){LogUtils.getLogger().info("ANATOMY "+s);}
 @SubscribeEvent public static void camera(net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles event) {
   GutmawProbe.camera(event);
 }
 @SubscribeEvent public static void client(ClientTickEvent.Post event) {
  var c=Minecraft.getInstance();

  if(c.getOverlay()!=null)return;
  if(stage.equals("play") && c.player!=null && tick>=830){
    int t=tick;
    c.options.hideGui=t>=1425 && !BloomProbe.hud && !GutmawProbe.showHud;
    if (t>=2075) {
      int fov=GutmawProbe.sideCamera?57:PallbearerProbe.wide?72:48;
      if (c.options.fov().get()!=fov)c.options.fov().set(fov);
    }
    if(t<850)c.getToasts().clear();
    if(t==899 || t==990)log("crosshair t="+t+" target="+c.crosshairPickEntity+" eye="+c.player.getEyePosition());
    c.options.keyShift.setDown(GutmawProbe.sneak || t>=890 && t<962 || t>=1240 && t<1318 || t>=1610 && t<1698);
    var view= GutmawProbe.sideCamera || t>=916 && t<959 || t>=1092 && t<1131 || t>=1262 && t<1316 || t>=1635 && t<1696 ?
        net.minecraft.client.CameraType.THIRD_PERSON_BACK : net.minecraft.client.CameraType.FIRST_PERSON;
    if(c.options.getCameraType()!=view){
      c.options.setCameraType(view);
      c.options.fov().set(view==net.minecraft.client.CameraType.FIRST_PERSON?70:t>=1635?58:49);
    }
    c.options.keyDown.setDown(t>=912 && t<952 || t>=1262 && t<1309 || t>=1635 && t<1688);
    c.options.keyUse.setDown(t>=901 && t<907 || t>=992 && t<1042 || t>=1250 && t<1257 || t>=1620 && t<1627);
  }
  if(stage.equals("title") && c.screen instanceof TitleScreen title){
    if ("1".equals(System.getenv("AF_HORROR")))
      org.lwjgl.glfw.GLFW.glfwSetWindowSize(c.getWindow().getWindow(),800,1000);
    stage="play"; gore=ModList.get().isLoaded("activeragdoll");
    log("START gore="+gore+" world="+WORLD);
    c.options.hideGui=true;
    var settings=new LevelSettings(WORLD,GameType.CREATIVE,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT);
    c.createWorldOpenFlows().createFreshLevel(WORLD,settings,new WorldOptions(7211L,false,false),
       regs->regs.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(),title);
  } else if(stage.equals("leave")||stage.equals("end")){
    boolean done=stage.equals("end"); stage=done?"done":"reopen";
    c.level.disconnect(); c.disconnect(new TitleScreen()); c.setScreen(new TitleScreen());
    if(done){log("DONE");c.stop();}
  } else if(stage.equals("reopen") && c.screen instanceof TitleScreen && c.getSingleplayerServer()==null){
    stage="load"; c.createWorldOpenFlows().openWorld(WORLD,()->{throw new IllegalStateException("reopen");});
  } else if(!shot.isEmpty() && c.level!=null){
    String name=shot;shot="";
    if(name.equals("11-downed")){
       require(c.crosshairPickEntity instanceof Survivor npc && FieldRescue.down(npc),"client targeting and down sync");
       log("confirmed downed survivor under crosshair");
    }
    if(name.equals("12-drag") || name.equals("15-medic") || name.equals("16-corpse")) verifyDrag(name);
    if(name.equals("09-rest") || name.equals("10-clear")) verifyBodies(name);
    if(name.equals("110-husk")) GutmawProbe.verify();
    if(name.equals("94-remains")) ColonyProbe.verify();
    if(name.equals("76-husk")) BloomGoreProbe.verifyHusk();
    if(name.equals("47-pack") || name.equals("51-pull") || name.equals("54-rest")) HoundProbe.verify(name);
    if(name.equals("37-haul") || name.equals("43-fallen")) PallbearerProbe.verify(name);
    if(name.equals("22-rest") || name.equals("23-haul") || name.equals("24-blood")) KnellbackProbe.verify(name);
    Screenshot.grab(c.gameDirectory,name+".png",c.getMainRenderTarget(),m->log("shot "+m.getString()));
  }
 }
 static Object read(Object target,String field) throws ReflectiveOperationException {
    var f=(target==null?AfterfallRagdoll.class:target.getClass()).getDeclaredField(field);
    f.setAccessible(true);
    return f.get(target);
 }
 static void verifyDrag(String name) {
    try {
      var bodies=(Map<?,?>)read(null,"bodies");
      for(var e:bodies.entrySet()){
        var mob=(LivingEntity)e.getKey();
        var body=e.getValue();
        if(name.equals("12-drag") && !(mob instanceof Survivor)
             || name.equals("15-medic") && mob!=Minecraft.getInstance().player
             || name.equals("16-corpse") && !(mob instanceof Infected))continue;
        float lift=(float)read(body,"lift");
        require(lift>.6F,"rescuer grip not animated "+name+" lift="+lift);
        var neck=(net.minecraft.world.phys.Vec3)read(read(body,"neck"),"pos");
        var hip=(net.minecraft.world.phys.Vec3)read(read(body,"pelvis"),"pos");
        require(Math.abs(neck.distanceTo(hip)-12)<1.15 && neck.y<hip.y-2,"lifted torso length");
        var arms=(Object[])read(body,"elbows");
        var legs=(Object[])read(body,"knees");
        require(arms[0]!=null && (arms[1]==null)==(mob instanceof Infected)
             && legs[0]!=null && legs[1]!=null,"joint count or severed arm");
        if (mob instanceof Infected) require(read(body,"trail")!=null,"no trail");
        log("ARTICULATION "+name+" lift="+lift+" torso="+neck.distanceTo(hip)+" elbow="+read(arms[0],"pos")+" knee="+read(legs[1],"pos"));
        return;
      }
      require(false,"missing rig "+name);
    } catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
 }
 static void verifyBodies(String name) {
    try {
      var bodies=(Map<?,?>)read(null,"bodies");
      if(name.equals("10-clear")){
        require(bodies.isEmpty(),"expired ragdolls");
        log("cleanup OK");
        return;
      }
      boolean human=false, infected=false;
      for(var entry:bodies.entrySet()){
        var mob=(LivingEntity)entry.getKey();
        var body=entry.getValue();
        var neck=(net.minecraft.world.phys.Vec3)read(read(body,"neck"),"pos");
        var hip=(net.minecraft.world.phys.Vec3)read(read(body,"pelvis"),"pos");
        float floor=(float)read(body,"floor");
        log("ragdoll "+mob.getType()+" removed="+mob.isRemoved()+" neck="+neck+" hip="+hip+" floor="+floor);
        var r=(Remains)read(body,"remains");
        require(r!=null && mob.level().getEntity(r.look().getInt("id"))==null && neck.y>floor-8 && neck.y<floor && hip.y>floor-8 && hip.y<floor
             && Math.abs(neck.distanceTo(hip)-12)<1.0,"ragdoll ground or torso constraint");
        var feet=(Object[])read(body,"feet");
        for(int i=0;i<feet.length;i++){
          var ankle=(net.minecraft.world.phys.Vec3)read(feet[i],"pos");
          var leg=ankle.subtract(hip).add(i==0?2:-2,0,0);
          double cosine=leg.normalize().dot(hip.subtract(neck).normalize());
          log("hip alignment "+mob.getType()+" side="+i+" cosine="+cosine);
          require(cosine>.2,"torso folded over leg");
        }
        var hands=(Object[])read(body,"hands");
        require(hands[0]!=null && (hands[1]==null)==(mob instanceof Infected),"severed arm reappeared");
        human|=mob instanceof Survivor;
        infected|=mob instanceof Infected;
      }
      require(human && infected,"missing death body");
    } catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
 }
 static <T extends Mob> T spawn(T m,double x,double z,boolean ai){
  m.setNoAi(!ai);m.setPersistenceRequired();m.moveTo(x,y,z,180,0);m.setYHeadRot(180);m.setYBodyRot(180);
  if(!level.addFreshEntity(m))throw new IllegalStateException("spawn "+m);
  mobs.add(m);return m;
 }
 static Infected zombie(Strain type,double x,double z,boolean ai){
  var m=Population.ZOMBIE.get().create(level);m.configure(type);
  if(type==Strain.RIOT_INFECTED){m.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.DIAMOND_HELMET));m.setItemSlot(EquipmentSlot.CHEST,new ItemStack(Items.IRON_CHESTPLATE));}
  return spawn(m,x,z,ai);
 }
 static Survivor npc(int role,double x,double z,boolean ai){
  var m=Population.HUMAN.get().create(level);m.setRole(role);return spawn(m,x,z,ai);
 }
 static void clear(){for(var m:mobs)if(!m.isRemoved())m.discard();mobs.clear();}

 static void require(boolean ok,String problem) {
    if (!ok) throw new IllegalStateException("Anatomy check failed "+problem);
 }
 // Test-only reflection. No external mod classes or copied implementation in the Afterfall artifact.
 static void inspect(Mob mob) {
    if(!gore) return;
    try {
       var manager=Class.forName("dev.bibble.activeragdoll.mob.VoxelMobManager");
       Object vm=manager.getMethod("get",Entity.class).invoke(null,mob);
       if(mob instanceof Infected){
          require(vm==null,"two damage owners for infected");
          log("confirmed native infected model");
          return;
       }
       require(vm!=null,"untracked survivor");
       Object body=vm.getClass().getField("body").get(vm);
       Object plan=vm.getClass().getField("plan").get(vm);
       var organ=Class.forName("dev.bibble.activeragdoll.voxel.OrganPhysiology$Organ");
       StringBuilder result=new StringBuilder();
       for(String key:List.of("HEART","LUNGS","SPINE","GUT","LUNG_LEFT","LUNG_RIGHT")) {
          Object which=organ.getField(key).get(null);
          int initial=(int)body.getClass().getMethod("initialOrganCount",organ).invoke(body,which);
          int left=(int)body.getClass().getMethod("remainingOrganCount",organ).invoke(body,which);
          result.append(" ").append(key).append("=").append(left).append("/").append(initial);
       }
       int total=(int)plan.getClass().getMethod("partCount").invoke(plan);
       result.append(" parts=").append(total).append(" detached=");
       for(int i=0;i<total;i++)if((boolean)body.getClass().getMethod("isDismembered",int.class).invoke(body,i))
           result.append(plan.getClass().getMethod("name",int.class).invoke(plan,i)).append(",");
       log("survivor"+result+" hp="+mob.getHealth());
    } catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
 }
 static void hit(Infected mob,double dx,double height,float damage) {
    var arrow=EntityType.ARROW.create(level);
    arrow.setPos(mob.position().add(dx,height,-2));
    arrow.setDeltaMovement(0,0,3);
    mob.invulnerableTime=0;
    mob.hurt(level.damageSources().arrow(arrow,null),damage);
    log("impact "+mob.strain()+" state="+mob.injuries()+" height="+mob.getBbHeight()+" hp="+mob.getHealth());
 }
 static void shoot(ServerPlayer p,Mob mob,double height,double dx){
    var aim=mob.position().add(dx,height,0).subtract(p.getEyePosition());
    p.setYRot((float)-Math.toDegrees(Math.atan2(aim.x,aim.z)));
    p.setXRot((float)-Math.toDegrees(Math.atan2(aim.y,aim.horizontalDistance())));
    var firearm=Firearm.Type.CARBINE.item.get();
    p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(firearm));
    firearm.fire(level,p,Ballistics.Round.RIFLE);
    p.setXRot(5);
    p.setYRot(0);
 }

 @SubscribeEvent public static void server(ServerTickEvent.Post event){
   var s=event.getServer();
   if(s.isDedicatedServer()||s.getPlayerList().getPlayers().isEmpty())return;
   var p=s.getPlayerList().getPlayers().getFirst();
   if(p.tickCount<50)return;
   level=p.serverLevel();
   if(stage.equals("load")){
     if(p.tickCount<90)return;
     var reloaded=(Infected)level.getEntity(zId);
     require(reloaded!=null && reloaded.strain()==Strain.WALKER && reloaded.crawling()
          && reloaded.getBbHeight()<1 && InfectedAnatomy.Part.LEFT_LEG.destroyed(reloaded.injuries()),"save/rejoin");
     KnellbackProbe.reload();
     PallbearerProbe.reload();
     HoundProbe.reload();
     BloomProbe.reload();
     ColonyProbe.reload();
     GutmawProbe.reload();
     log("reloaded walker "+reloaded.injuries()+" h="+reloaded.getBbHeight());
     stage="end";return;
   }
   if(!stage.equals("play"))return;
   int t=++tick;
   if ("1".equals(System.getenv("AF_HORROR"))) {
     HorrorProbe.frame(t,p,s);
     return;
   }
   if(t==1){
     require(InfectedAnatomy.enabled(),"config");
     level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,s);
     level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false,s);
     level.setDayTime(6000);y=-59;
     for(int x=-14;x<=14;x++)for(int z=-6;z<=22;z++)level.setBlockAndUpdate(new BlockPos(x,y-1,z),Blocks.SMOOTH_STONE.defaultBlockState());
     p.connection.teleport(0,y,0,0,5);
   }
   if(t==22){
     a=zombie(Strain.WALKER,3,5,false);
     b=zombie(Strain.SCREAMER,1.5,5,false);
     zombie(Strain.BRUTE,0,5,false);
     zombie(Strain.RIOT_INFECTED,-1.5,5,false);
     zombie(Strain.ELDER,-3,5,false);
   }
   if(t==70){shot="01-before";inspect(a);}
   if(t==90){
     hit(a,-.23,1.31,10);
     hit(b,-.11,1.27,9);
     hit((Infected)mobs.get(2),-.18,.55,11);
     hit((Infected)mobs.get(3),.21,1.3,15);
     hit((Infected)mobs.get(4),0,1.93,5);
   }
   if(t==119){
     require(InfectedAnatomy.Part.LEFT_ARM.destroyed(a.injuries()),"walker arm");
     require(!InfectedAnatomy.canScream(b.injuries()),"screamer");
     require(((Infected)mobs.get(2)).crawling(),"brute pose");
     shot="02-after";
   }
   if(t==150){
     clear();
     a=zombie(Strain.FRESH,1.1,2.8,false);
     b=zombie(Strain.WALKER,0,2.8,false);
     zombie(Strain.LISTENER,-1.1,2.8,false);
   }
   if(t==180){
     hit(a,0,1.17,8);
     hit(a,.18,.94,6);
     hit(b,-.12,1.30,7);
     hit(b,.22,1.31,9);
     hit((Infected)mobs.get(2),0,1.76,3);
     hit((Infected)mobs.get(2),0,1.5,3.5F);
   }
   if(t==185)shot="03-rupture";
   if(t==196){
      hit(a,.18,.94,3.6F);
      require(a.isAlive() && InfectedAnatomy.Part.GUT.destroyed(a.injuries()),"repeated gut hit");
   }
   if(t==211)shot="03-organs";
   if(t==233){clear();a=zombie(Strain.WALKER,0,4,false);medic=npc(1,-1.6,4,false);
     medic.setCustomName(net.minecraft.network.chat.Component.literal("Mara"));}
   if(t==282){inspect(a);inspect(medic);shoot(p,medic,1.19,0);}
   if(t==290)inspect(medic);
   if(t==307){shoot(p,a,.36,-.18);zId=a.getUUID();log("carbine "+a.injuries()+" height="+a.getBbHeight());}
   if(t==337){require(a.crawling() && a.strain()==Strain.WALKER,"leg shot");shot="04-pair";}
   if(t==360){medic.discard();a.setNoAi(false);a.hear();log("pre-pursuit z="+a.getZ());}
   if(t==361){medic=npc(1,0,11,false);a.setTarget(medic);}
   if(t==431){
     log("pursuit z="+a.getZ()+" target="+(a.getTarget()==medic));
     require(a.getZ()>5.25 && a.getTarget()==medic,"immobile crawler");
     a.setNoAi(true);
     medic.discard();
   }
   if(t==445){
     a.moveTo(10,y,1);
     b=zombie(Strain.BRUTE,0,5,false);
     zombie(Strain.FRESH,2,5,false);
     zombie(Strain.RIOT_INFECTED,-2,5,false);
   }
   if(t==480)level.explode(null,0,y+.2,5,2.7F,Level.ExplosionInteraction.NONE);
   if(t==485){
     log("blast hp="+b.getHealth()+" state="+b.injuries());
     require(b.injuries()!=0,"no blast injury");
     shot="05-blast";
   }
   if(t==515)shot="06-ground";
   if(t==530){
     for(var mob:mobs) if(mob!=a && !mob.isRemoved())mob.discard();
     mobs.clear();
     p.connection.teleport(0,y,10,0,8);
     String[] names={"Ezra","Nico","Roxy","Mara","Jules"};
     for(int i=0;i<names.length;i++){
       var npc=npc(i%3,2.6-i*1.3,14,false);
       npc.setCustomName(net.minecraft.network.chat.Component.literal(names[i]));
     }
   }
   if(t==575)shot="07-squad";
   if(t==598){
     clear(); p.connection.teleport(0,y,10,0,15);
     medic=npc(1,-.95,13.4,false);
     medic.setCustomName(net.minecraft.network.chat.Component.literal("Roxy"));
     b=zombie(Strain.WALKER,.95,13.4,false);
   }
   if(t==625)hit(b,-.23,1.31,10);
   if(t==642)shot="08-standing";
   if(t==650){
     hit(b,0,1.76,22);
     medic.hurt(level.damageSources().genericKill(),40);
     require(medic.isDeadOrDying() && b.isDeadOrDying(),"lethal hits");
   }
   if(t==658)shot="08-falling";
   if(t==680){
     p.getAbilities().flying=true;
     p.onUpdateAbilities();
     p.connection.teleport(.55,y+2,10.7,9,44);
   }
   if(t==726)shot="09-rest";
   if(t==800)shot="10-clear";
   if(t==825){
     clear();
     require(FieldRescue.enabled(),"fieldRescue config");
     p.getAbilities().flying=false;
     p.setGameMode(GameType.SURVIVAL);
     p.onUpdateAbilities();
     p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
     p.connection.teleport(0,y,12,0,33);
     medic=npc(0,0,14,false);
     medic.setCustomName(net.minecraft.network.chat.Component.literal("Roxy"));
   }
   if(t==853){
     medic.hurt(level.damageSources().generic(),40);
     require(medic.isAlive() && FieldRescue.down(medic),"downed npc");
   }
   if(t==879){
     require(Math.abs(medic.getY()-y)<.01,"prone stance left the floor");
     shot="11-downed";
   }
   if(t==894)p.connection.teleport(0,y,12,0,26);
   if(t==911)log("rescue start drag="+FieldRescue.assisting(p,medic)+" shift="+p.isShiftKeyDown()+" gap="+p.distanceTo(medic));
   if(t==914)p.connection.teleport(0,y,p.getZ(),0,41);
   if(t==929)p.connection.teleport(0,y,p.getZ(),88,35);
   if(t==936)shot="12-drag";
   if(t==941)p.connection.teleport(p.getX(),y,p.getZ(),0,41);
   if(t==957){
     log("drag z="+medic.getZ()+" player="+p.getZ()+" active="+FieldRescue.assisting(p,medic));
     require(medic.getZ()<12.5 && FieldRescue.down(medic) && FieldRescue.assisting(p,medic),"drag distance");
   }
   if(t==974){
     require(!FieldRescue.busy(medic),"release");
     p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,new ItemStack(Afterfall.BANDAGE.get(),2));
     p.connection.teleport(medic.getX(),y,medic.getZ()-2.2,0,31);
   }
   if(t==1016){
     log("bandaging="+FieldRescue.treating(p)+" used="+p.getTicksUsingItem());
     require(FieldRescue.treating(p) && p.isUsingItem(),"bandage hold");
     shot="13-bandage";
   }
   if(t==1050){
     require(!FieldRescue.down(medic) && medic.getHealth()>=6 && p.getMainHandItem().getCount()==1,"revival");
     p.connection.teleport(medic.getX(),y,medic.getZ()-3,0,10);
   }
   if(t==1063)shot="14-revived";
   if(t==1085){
     clear();
     p.connection.teleport(0,y,11,-58,19);
     medic=npc(Survivor.MEDIC,0,12.55,false);
     medic.setCustomName(net.minecraft.network.chat.Component.literal("Mara"));
     medic.squad.command(p,false,null);
     medic.tactics.supply(p,net.minecraft.world.InteractionHand.MAIN_HAND);
     require(medic.tactics.stock()==1,"stock medic");
     p.hurt(level.damageSources().generic(),60);
     require(p.isAlive() && FieldRescue.down(p),"downed player");
   }
   if(t==1089)require(FieldRescue.begin(medic,p,false),"medic could not grip player");
   if(t>=1090 && t<1125){
      medic.move(MoverType.SELF,new net.minecraft.world.phys.Vec3(.022,0,.06));
      require(FieldRescue.pull(medic,p),"medic drag");
   }
   if(t==1110)shot="15-medic";
   if(t==1125){
      log("medic drag z="+p.getZ());
      require(p.getZ()>11.6,"player did not follow medic");
      FieldRescue.stop(medic);
      medic.setNoAi(false);
   }
   if(t==1190){
     log("medic stock="+medic.tactics.stock()+" leader hp="+p.getHealth()+" down="+FieldRescue.down(p));
     require(!FieldRescue.down(p) && p.isAlive() && p.getHealth()>=6 && medic.tactics.stock()==0,"medic rescue");
     log("RESCUE PASS");
     clear();
     p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,ItemStack.EMPTY);
     p.connection.teleport(0,y,15,0,33);
     b=zombie(Strain.WALKER,0,17,false);
   }
   if(t==1202)hit(b,-.23,1.31,10);
   if(t==1210){
     hit(b,0,1.76,22);
     require(!b.isAlive(),"fatal injury");
     dragged=level.getEntitiesOfClass(Remains.class,b.getBoundingBox().inflate(2)).getFirst();
     int mask=dragged.look().getInt("injuries");
     require(InfectedAnatomy.Part.LEFT_ARM.destroyed(mask) && InfectedAnatomy.Part.BRAIN.destroyed(mask),"corpse snapshot");
   }
   if(t==1244)p.connection.teleport(0,y,15,0,26);
   if(t==1260){
     log("corpse grip="+dragged.grip()+" helper="+p.getId());
     require(Remains.holding(p) && dragged.grip()==p.getId(),"corpse interact");
     p.connection.teleport(0,y,15,0,32);
   }
   if(t==1285)p.connection.teleport(0,y,p.getZ(),88,33);
   if(t==1292)shot="16-corpse";
   if(t==1299)p.connection.teleport(p.getX(),y,p.getZ(),0,38);
   if(t==1313){
     log("corpse drag z="+dragged.getZ()+" helper="+p.getZ());
     require(dragged.getZ()<15.5 && Remains.holding(p),"corpse displacement");
   }
   if(t==1328){
     require(!Remains.holding(p) && dragged.grip()==0 && !dragged.isRemoved(),"corpse release");
     p.connection.teleport(dragged.getX()+1.65,y,dragged.getZ()-1.45,45,29);
   }
   if(t==1343)shot="17-trail";
   if(t==1425){
     require(dragged.isRemoved(),"body cleanup");
     log("DRAG PASS");
   }
   if(t>=1425 && t<2075) KnellbackProbe.frame(t,p);
   if(t>=2075) PallbearerProbe.frame(t-2075,p);
 }
}
