package dev.afterfall.client;

import dev.afterfall.CommandBoard;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.network.PacketDistributor;

public final class BoardScreen extends Screen {
    private static final int W=546,H=324,INK=0xff10191c, PANEL=0xff1b282b,LINE=0xff39494a,
            FAINT=0xff9bafad,WHITE=0xfff0f0dd,GOLD=0xffffc55f,SEA=0xff72dac0,BLUE=0xff8cc3ef,
            RED=0xffff9078,MUTED=0xff728182;
    private static final String[] PAGES={"Squads","Equipment","Missions","Crew"};
    private static final String[] LABELS={"Food","Bandages","Ammunition"},KEYS={"food","meds","ammo"};
    private static final String[] TEAMS={"Reserve","Alpha","Bravo"};
    private static final int[] COLORS={FAINT,SEA,BLUE};
    private record Hit(int x,int y,int w,int h,Runnable click){
        boolean contains(double a,double b){return a>=x && b>=y && a<x+w && b<y+h;}
    }
    private final ArrayList<Hit> hits=new ArrayList<>();
    private final BlockPos base;
    private final int[] goal=new int[3],counts=new int[3];
    private CompoundTag data,selected;
    private ListTag rows,guns;
    private String guard="",notice="";
    private int page,scroll,gun,age,lastReply,until,left,top,mx,my;
    private boolean dirty;
    private float scale;
    private GuiGraphics g;

    public static void receive(CompoundTag t){
        var mc=Minecraft.getInstance();
        if(t.getBoolean("open"))mc.setScreen(new BoardScreen(t));
        else if(mc.screen instanceof BoardScreen board && board.base.asLong()==t.getLong("base"))board.update(t);
    }
    private BoardScreen(CompoundTag tag){
        super(Component.literal("Base command board"));
        base=BlockPos.of(tag.getLong("base"));
        update(tag);
    }
    private void update(CompoundTag tag){
        data=tag;
        lastReply=age;
        if(!tag.getString("result").isEmpty()){
            notice=tag.getString("result");
            until=age+65;
        }
        rows=tag.getList("rows",Tag.TAG_COMPOUND);
        guns=tag.getList("armory",Tag.TAG_COMPOUND);
        gun=Math.min(gun,Math.max(0,guns.size()-1));
        scroll=Math.min(scroll,Math.max(0,rows.size()-6));
        selected=null;
        for(int i=0;i<3;i++){
            counts[i]=0;
            if(!dirty)goal[i]=tag.getInt(KEYS[i]+"Goal");
        }
        for(int i=0;i<rows.size();i++){
            var r=rows.getCompound(i);
            counts[r.getInt("team")]++;
            if(guard.equals(r.getString("id")))selected=r;
        }
        if(selected==null && !rows.isEmpty())choose(rows.getCompound(0));
    }
    private void choose(CompoundTag r){guard=r.getString("id");selected=r;}
    private void send(String op){send(op,0,0,0);}
    private void send(String op,int a,int b,int c){
        PacketDistributor.sendToServer(new CommandBoard.Action(base,op,guard,a,b,c));
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void tick(){
        age++;
        if(minecraft.player==null || !base.closerToCenterThan(minecraft.player.position(),8) || age-lastReply>65){
            onClose();return;
        }
        if(age%20==0)send("refresh");
    }
    @Override protected void init(){
        float available=Math.min((width-12f)/W,(height-12f)/H);
        double gui=minecraft.getWindow().getGuiScale();
        scale=(float)(Math.max(1,Math.floor(available*gui))/gui);
        if(scale>available)scale=available;
        left=Math.round((width-W*scale)/2);
        top=Math.round((height-H*scale)/2);
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(button!=0)return false;
        for(var hit:hits)if(hit.contains((x-left)/scale,(y-top)/scale)){
            hit.click.run();return true;
        }
        return false;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if((x-left)/scale>190)return false;
        scroll=Math.clamp(scroll-(int)Math.signum(dy),0,Math.max(0,rows.size()-6));
        return true;
    }
    private void rect(int x,int y,int w,int h,int color){g.fill(x,y,x+w,y+h,color);}
    private void text(String s,int x,int y,int color){g.drawString(font,s,x,y,color,false);}
    private void end(String s,int x,int y,int color){text(s,x-font.width(s),y,color);}
    private void center(String s,int x,int y,int color){text(s,x-font.width(s)/2,y,color);}
    private String crop(String s,int w){return font.width(s)<=w?s:font.plainSubstrByWidth(s,w-9)+"..";}
    private void title(String s,int x,int y,float size,int color){
        g.pose().pushPose();g.pose().translate(x,y,0);g.pose().scale(size,size,1);
        text(s,0,0,color);g.pose().popPose();
    }
    private boolean hit(int x,int y,int w,int h,Runnable click){
        var hit=new Hit(x,y,w,h,click);
        hits.add(hit);
        return hit.contains(mx,my);
    }
    private void button(int x,int y,int w,String label,boolean enabled,int color,Runnable click){
        boolean hot=enabled && hit(x,y,w,20,click);
        rect(x,y,w,20,hot?WHITE:enabled?color:0xff293537);
        center(label,x+w/2,y+6,enabled?INK:MUTED);
    }
    private void bar(int x,int y,int w,int value,int max,int color){
        rect(x,y,w,4,LINE);
        if(max>0 && value>0)rect(x,y,Math.min(w,Math.max(1,w*value/max)),4,color);
    }
    private boolean active(){return data.getBoolean("active");}

    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float partial){
        g=graphics;
        g.fill(0,0,width,height,0x9903090c);
        mx=(int)((mouseX-left)/scale);my=(int)((mouseY-top)/scale);
        hits.clear();
        g.pose().pushPose();g.pose().translate(left,top,0);g.pose().scale(scale,scale,1);
        rect(-3,-3,W+6,H+6,0x99020709);
        rect(-1,-1,W+2,H+2,LINE);
        rect(0,0,W,H,INK);
        rect(0,0,W,36,PANEL);
        for(int i=0;i<3;i++){
            rect(12+i*6,11+(2-i)*4,4,8+i*4,GOLD);
        }
        title("AFTERFALL",39,11,1.5f,WHITE);
        text("BASE COMMAND",147,14,GOLD);
        end(base.toShortString(),426,14,FAINT);
        int lamp=active()?BLUE:data.getBoolean("auto")?SEA:GOLD;
        rect(441,15,5,5,lamp);
        text(active()?"ON RUN":data.getBoolean("auto")?"AUTO":"PAUSED",452,14,lamp);
        button(515,8,21,"x",true,FAINT,this::onClose);
        for(int i=0;i<PAGES.length;i++){
            int x=10+i*132,j=i;
            boolean hot=hit(x,40,130,23,()->page=j);
            rect(x,40,130,23,i==page?0xff37413b:hot?LINE:PANEL);
            if(i==page)rect(x,61,130,2,GOLD);
            text("0"+(i+1),x+8,48,i==page?GOLD:FAINT);
            center(PAGES[i].toUpperCase(java.util.Locale.ROOT),x+70,48,i==page?GOLD:WHITE);
        }
        roster();
        rect(195,72,341,219,PANEL);
        if(page==2)missions();
        else if(selected==null){
            center("Bring survivors within 16 blocks of base",365,171,FAINT);
            center("Use Equipment to arm a recruit",365,187,GOLD);
        }else if(page==0)squad();
        else if(page==3)crew();
        else equipment();
        rect(0,299,W,25,0xff213034);
        String message=age<until?notice:active() || data.getBoolean("auto")?data.getString("status"):
                dirty?"Unsaved minimums. Approve to apply.":"Select a survivor or review mission orders";
        text(crop(message,418),12,308,age<until?GOLD:WHITE);
        end("ESC   Close",533,308,FAINT);
        g.pose().popPose();
        g=null;
    }

    private void roster(){
        text("PERSONNEL",12,78,FAINT);
        end(counts[1]+counts[2]+" / 12",139,78,WHITE);
        button(145,70,20,"^",scroll>0,FAINT,()->scroll--);
        button(167,70,20,"v",scroll+6<rows.size(),FAINT,()->scroll++);
        for(int i=0;i<6;i++){
            int y=95+i*33;
            if(scroll+i>=rows.size()){rect(10,y,177,30,0xff152024);continue;}
            var row=rows.getCompound(scroll+i);
            boolean hot=hit(10,y,177,30,()->choose(row));
            boolean on=row==selected;
            int team=row.getInt("team"),col=COLORS[team];
            rect(10,y,177,30,on?0xff364341:hot?LINE:PANEL);
            if(on)rect(10,y,3,30,GOLD);
            rect(18,y+5,21,20,INK);
            center(team==0?"-":team==1?"A":"B",28,y+11,col);
            if(row.getBoolean("lead"))rect(21,y+4,15,2,GOLD);
            text(crop(row.getString("name"),83),46,y+5,WHITE);
            end(row.getString("gun"),180,y+5,FAINT);
            int hp=row.getInt("hp"),max=row.getInt("max");
            bar(46,y+20,54,hp,max,2*hp<=max?RED:col);
            String state=row.getString("state");
            end(state,180,y+17,state.equals("Ready")?SEA:active()?BLUE:GOLD);
        }
    }
    private void portrait(int x,int y,int w,int h){
        rect(x,y,w,h,0xff101b1f);
        for(int i=8;i<w;i+=13)rect(x+i,y,1,h,0xff1d2d30);
        for(int i=8;i<h;i+=13)rect(x,y+i,w,1,0xff1d2d30);
        for(int a:new int[]{x,x+w-8})for(int b:new int[]{y,y+h-1})rect(a,b,8,1,FAINT);
        for(int a:new int[]{x,x+w-1})for(int b:new int[]{y,y+h-8})rect(a,b,1,8,FAINT);
        if(minecraft.level.getEntity(selected.getInt("entity")) instanceof Villager v){
            // This MC version clips entity previews in absolute GUI space.
            g.pose().popPose();
            InventoryScreen.renderEntityInInventoryFollowsMouse(g,
                    left+Math.round((x+2)*scale),top+Math.round((y+2)*scale),
                    left+Math.round((x+w-2)*scale),top+Math.round((y+h-2)*scale),Math.round(h*.44f*scale),
                    .04f,left+(x+w*.3f)*scale,top+(y+h*.45f)*scale,v);
            g.pose().pushPose();g.pose().translate(left,top,0);g.pose().scale(scale,scale,1);
        }else center("OFF SITE",x+w/2,y+h/2,FAINT);
    }
    private void squad(){
        portrait(205,82,128,169);
        int team=selected.getInt("team");
        int hp=selected.getInt("hp"),max=selected.getInt("max");
        title(crop(selected.getString("name"),118),345,84,1.5f,WHITE);
        text(TEAMS[team]+(selected.getBoolean("lead")?"  /  Leader":team==0?"":"  /  Member"),345,105,COLORS[team]);
        text("Health",345,126,FAINT);
        end(hp+" / "+max+" HP",523,126,WHITE);
        bar(345,139,178,hp,max,2*hp<=max?RED:SEA);
        text("Weapon",345,154,FAINT);
        end(selected.getString("gun").isEmpty()?"None":selected.getString("gun"),523,154,WHITE);
        text("Loaded / spare",345,170,FAINT);
        end(selected.getInt("loaded")+" / "+selected.getInt("reserve"),523,170,WHITE);
        text("Bandages",345,186,FAINT);
        end(""+selected.getInt("aid"),523,186,WHITE);
        boolean edit=!active(),armed=edit && !selected.getString("gun").isEmpty();
        button(345,207,87,"Alpha  "+counts[1],armed && team!=1,SEA,()->send("alpha"));
        button(436,207,87,"Bravo  "+counts[2],armed && team!=2,BLUE,()->send("bravo"));
        button(345,231,87,"Make lead",edit && team>0 && !selected.getBoolean("lead"),GOLD,()->send("lead"));
        button(436,231,87,"Reserve",edit && team>0,FAINT,()->send("reserve"));
        text("3+ per team  /  Bravo optional",205,268,FAINT);
        button(414,261,109,"Review orders >",true,GOLD,()->page=2);
    }
    private void crew(){
        var r=selected;
        boolean edit=!active() && r.contains("entity");
        title(crop(r.getString("name"),98),205,85,1.5f,WHITE);
        end(r.getInt("age")+" yrs   /   "+r.getString("condition"),524,89,GOLD);
        text("Courage "+r.getInt("courage")+"    Loyalty "+r.getInt("loyalty")+"    XP "+r.getInt("xp"),206,110,WHITE);
        text("Stress",206,130,FAINT);bar(252,132,94,r.getInt("stress"),100,RED);
        text("Fatigue",367,130,FAINT);bar(418,132,106,r.getInt("fatigue"),100,GOLD);
        text(crop("Closest friend   "+(r.getString("friend").isEmpty()?"None yet":r.getString("friend")),315),206,148,SEA);
        text(crop(r.getString("memory"),315),206,164,FAINT);
        button(205,185,155,"Role   /   "+r.getString("role"),edit,SEA,()->send("role"));
        button(368,185,156,"Duty   /   "+r.getString("duty"),edit,BLUE,()->send("duty"));
        button(205,211,155,r.getBoolean("night")?"Night shift":"Day shift",edit,FAINT,()->send("shift"));
        button(368,211,156,r.getBoolean("bed")?"Release bed":"Assign nearby bed",edit,FAINT,()->send("bed"));
        button(205,238,155,"Check for bites",edit,GOLD,()->send("examine"));
        text("Locker / named barrel",372,244,FAINT);
        text("Select a duty or role to cycle through jobs.",206,271,FAINT);
    }
    private void equipment(){
        portrait(205,82,112,144);
        title(crop(selected.getString("name"),130),329,84,1.5f,WHITE);
        text(selected.getString("gun").isEmpty()?"Unarmed":selected.getString("gun")+"   /   "+selected.getInt("loaded")+" loaded",329,104,SEA);
        rect(329,119,196,1,LINE);
        boolean edit=!active() && !selected.getString("state").equals("Away");
        text("BASE ARMORY",329,130,FAINT);
        end(guns.isEmpty()?"Empty":(gun+1)+" / "+guns.size(),524,130,GOLD);
        button(329,145,21,"<",gun>0,FAINT,()->gun--);
        button(503,145,21,">",gun+1<guns.size(),FAINT,()->gun++);
        if(!guns.isEmpty()){
            var item=guns.getCompound(gun);
            center(item.getString("gun")+"  /  "+item.getInt("loaded")+" loaded",426,151,WHITE);
            button(329,171,195,"Equip from storage",edit,GOLD,
                    ()->send("weapon",item.getInt("slot"),item.getInt("item"),0));
        }else center("Store a gun at base",426,151,FAINT);
        text("Spare rounds   "+selected.getInt("reserve"),329,202,WHITE);
        end("Base  "+data.getInt("ammo"),524,202,FAINT);
        button(329,215,95,"Store 16",edit,FAINT,()->send("storeRounds"));
        button(429,215,95,"Issue 16",edit,SEA,()->send("rounds"));
        text("Bandages   "+selected.getInt("aid"),329,245,WHITE);
        end("Base  "+data.getInt("meds"),524,245,FAINT);
        button(329,258,95,"Store 1",edit,FAINT,()->send("storeAid"));
        button(429,258,95,"Issue 1",edit,SEA,()->send("bandage"));
        int other=selected.getInt("packed")-selected.getInt("reserve");
        if(other>0){
            text("Other ammo",206,239,GOLD);
            text(other+" rounds",206,253,WHITE);
            text("Store by stack",206,267,FAINT);
        }else{
            text("Weapon swaps",206,239,GOLD);
            text("return the old",206,253,FAINT);
            text("gun to storage.",206,267,FAINT);
        }
    }
    private void adjust(int i,int delta){
        goal[i]=Math.clamp(goal[i]+delta,0,1728);
        dirty=true;
    }
    private void missions(){
        title("Supply runs",206,84,1.5f,WHITE);
        end("Alpha "+counts[1]+"    Bravo "+counts[2],523,87,data.getBoolean("valid")?SEA:GOLD);
        text("STOCK",207,109,FAINT);
        end("AT BASE",390,109,FAINT);
        center("MINIMUM",469,109,FAINT);
        for(int i=0;i<3;i++){
            int y=126+30*i,j=i,n=data.getInt(KEYS[i]);
            int color=goal[i]==0?FAINT:n<goal[i]?GOLD:SEA;
            rect(205,y-3,320,26,INK);
            text(LABELS[i],211,y+6,WHITE);
            bar(284,y+8,61,n,goal[i],color);
            end(""+n,389,y+6,color);
            button(414,y,24,"-",!active() && goal[i]>0,FAINT,()->adjust(j,hasShiftDown()?-10:-1));
            center(goal[i]==0?"Off":""+goal[i],469,y+6,color);
            button(500,y,24,"+",!active() && goal[i]<1728,FAINT,()->adjust(j,hasShiftDown()?10:1));
        }
        text("Shift = 10    /    Zero disables a minimum",207,218,FAINT);
        text(active()?"Recall brings the team and loot home":data.getBoolean("valid")?
                "Search loaded buildings within 48 blocks":"Assign 3+ to Alpha and 0 or 3+ to Bravo",207,240,WHITE);
        boolean valid=data.getBoolean("valid") && !active();
        button(205,260,121,dirty?"Apply + auto":"Approve auto",valid && (goal[0]+goal[1]+goal[2])>0,GOLD,()->{
            send("approve",goal[0],goal[1],goal[2]);dirty=false;
        });
        button(330,260,86,"Pause",data.getBoolean("auto"),FAINT,()->send("pause"));
        if(active())button(420,260,105,"Recall",true,RED,()->send("recall"));
        else button(420,260,105,"Send once",valid,SEA,()->send("once"));
    }
}
