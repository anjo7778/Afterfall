package dev.afterfall;

import java.util.Locale;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class PlateScreen extends Screen {
    private static final KeyMapping KEY=new KeyMapping("key.afterfall.armor",InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_J,"key.categories.inventory");
    private static final ArmorZone[] ORDER={ArmorZone.HELMET,ArmorZone.FRONT,ArmorZone.LEFT_SHOULDER,
            ArmorZone.LEFT,ArmorZone.LEFT_LEG,ArmorZone.FACE,ArmorZone.BACK,ArmorZone.RIGHT_SHOULDER,
            ArmorZone.RIGHT,ArmorZone.RIGHT_LEG};
    private static final int MINT=0xff78edd0,WHITE=0xfff3f5ed,MUTED=0xffabc1bc,AMBER=0xffffbc65;
    private final LivingEntity target;
    private ArmorZone selected=ArmorZone.FRONT;
    private int x,y;
    private Button fit,repair,remove;
    private int lastWeight=-1,lastPreview=-1,lastHover=-1,lastValue=-1;
    private String loadText,preview;
    private java.util.List<Component> tooltip;

    PlateScreen(LivingEntity target) {
        super(Component.literal("Armor equipment"));
        this.target=target;
    }
    @SubscribeEvent public static void register(RegisterKeyMappingsEvent event) { event.register(KEY); }

    @SubscribeEvent public static void client(ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if (p==null || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        while (KEY.consumeClick()) {
            if (mc.screen==null && !p.isSpectator())
                p.connection.sendCommand(p.isShiftKeyDown()?"afterfall armor squad":"afterfall armor");
        }
        var tag=p.getPersistentData();
        if (tag.contains(PlateSync.OPEN)) {
            var actor=p.level().getEntity(tag.getInt(PlateSync.OPEN));
            tag.remove(PlateSync.OPEN);
            if (actor instanceof LivingEntity living) mc.setScreen(new PlateScreen(living));
        }
    }

    @Override protected void init() {
        x=(width-312)/2;
        y=(height-224)/2;
        fit=button("Fit",8);
        repair=button("Repair",84);
        remove=button("Remove",160);
        addRenderableWidget(Button.builder(Component.literal("Done"),b->onClose()).bounds(x+236,y+198,68,18).build());
        update();
    }

    private Button button(String action,int offset) {
        return addRenderableWidget(Button.builder(Component.literal(action),b->{
            minecraft.player.connection.sendCommand("afterfall armor "+action.toLowerCase(Locale.ROOT)+" "
                    +selected.name().toLowerCase(Locale.ROOT)+(target instanceof Survivor?" "+target.getStringUUID():""));
        }).bounds(x+offset,y+198,68,18).build());
    }

    private int slot(ArmorZone zone) {
        var slots=PlateSync.view(target);
        return slots.length==ORDER.length?slots[zone.ordinal()]:0;
    }

    private void update() {
        int value=slot(selected);
        var rating=PlateSync.rating(value);
        var p=minecraft.player;
        fit.active=p.getMainHandItem().getItem() instanceof PlateItem;
        remove.active=rating!=null;
        repair.active=rating!=null && (value&255)<rating.durability && (p.isCreative() || p.getMainHandItem().is(rating.repair));
    }

    @Override public void tick() {
        if (target.isRemoved() || !target.isAlive() || !minecraft.player.isAlive()
                || minecraft.player.distanceToSqr(target)>36) { onClose(); return; }
        update();
    }
    @Override public boolean isPauseScreen() { return false; }

    private int hit(double mx,double my) {
        int row=(int)(my-y-28)/23;
        if (my<y+28 || row>=5 || (my-y-28)%23>=21) return -1;
        if (mx>=x+7 && mx<x+111) return row;
        return mx>=x+201 && mx<x+305?row+5:-1;
    }

    @Override public boolean mouseClicked(double mx,double my,int button) {
        int i=hit(mx,my);
        if (button==0 && i>=0) {
            selected=ORDER[i];
            update();
            return true;
        }
        return super.mouseClicked(mx,my,button);
    }

    private void label(GuiGraphics g,String s,int dx,int dy,int color) {
        g.drawString(font,s,x+dx,y+dy,color,false);
    }

    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial) {
        g.fill(0,0,width,height,0x9903090b);
        g.fill(x,y,x+312,y+224,0xff101b20);
        g.fill(x,y,x+312,y+2,MINT);
        g.fill(x,y+2,x+312,y+23,0xff1d3034);
        label(g,"ARMOR",8,9,MINT);
        label(g,font.plainSubstrByWidth(target.getName().getString(),155),61,9,WHITE);
        var slots=PlateSync.view(target);
        int weight=0,hover=hit(mx,my);
        for (int i=0;i<ORDER.length;i++) {
            var z=ORDER[i];
            int dx=i<5?7:201,dy=28+(i%5)*23;
            int v=slots.length==ORDER.length?slots[z.ordinal()]:0,hp=v&255;
            var r=PlateSync.rating(v);
            boolean active=z==selected;
            g.fill(x+dx,y+dy,x+dx+104,y+dy+21,active?0xff29504c:hover==i?0xff304349:0xff1c2c32);
            if (active) g.fill(x+dx,y+dy,x+dx+2,y+dy+21,MINT);
            label(g,z.label,dx+5,dy+4,r==null?MUTED:WHITE);
            label(g,r==null?"-":"L"+r.level(),dx+87,dy+4,r==null?MUTED:MINT);
            g.fill(x+dx+5,y+dy+16,x+dx+99,y+dy+18,0xff0a1318);
            if (r!=null) {
                weight+=r.weight;
                int tint=hp*3<=r.durability?0xffff7166:hp*3<=2*r.durability?AMBER:MINT;
                g.fill(x+dx+5,y+dy+16,x+dx+5+94*hp/r.durability,y+dy+18,tint);
            }
        }
        if (weight!=lastWeight) {
            lastWeight=weight;
            loadText=String.format(Locale.ROOT,"Load %d  -%.1f%%",weight,weight*.2);
        }
        label(g,loadText,223,9,AMBER);
        InventoryScreen.renderEntityInInventoryFollowsMouse(g,x+112,y+26,x+200,y+141,49,.0625F,mx,my,target);
        g.fill(x+7,y+146,x+305,y+193,0xff19292f);
        int v=slot(selected),hp=v&255;
        var r=PlateSync.rating(v);
        var hand=minecraft.player.getMainHandItem();
        if (r==null) {
            label(g,selected.label+"  /  Empty",12,151,MINT);
            label(g,"Hold a plate, choose a slot and press Fit.",12,165,WHITE);
        } else {
            label(g,selected.label+"  /  L"+r.level()+"  "+hp+"/"+r.durability+"  "+Protection.stage(hp,r.durability),12,151,MINT);
            label(g,"Hover for ammo",223,151,AMBER);
            if (lastPreview!=v) {
                lastPreview=v;
                preview=String.format(Locale.ROOT,"10 HP hit  /  Normal %.1f   Heavy %.1f   Pierce %.1f",
                        through(r,hp,false,false),through(r,hp,false,true),through(r,hp,true,false));
            }
            label(g,preview,12,165,WHITE);
        }
        String held=hand.isEmpty()?"Empty":hand.getHoverName().getString();
        label(g,font.plainSubstrByWidth("Hand  "+held,r==null?280:139),12,179,MUTED);
        if (r!=null) label(g,font.plainSubstrByWidth("Repair  "+r.repair.getDescription().getString(),142),158,179,AMBER);
    }

    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        super.render(g,mx,my,partial);
        int i=hit(mx,my);
        if (i<0) return;
        int v=slot(ORDER[i]),hp=v&255;
        var r=PlateSync.rating(v);
        if (r==null) return;
        if (i!=lastHover || v!=lastValue) {
            lastHover=i;
            lastValue=v;
            tooltip=ammoTooltip(ORDER[i],r,hp);
        }
        g.renderComponentTooltip(font,tooltip,mx,my);
    }

    private static java.util.List<Component> ammoTooltip(ArmorZone zone,PlateItem.Rating r,int hp) {
        var lines=new java.util.ArrayList<Component>();
        lines.add(Component.literal(zone.label+"  /  L"+r.level()+"   "+hp+"/"+r.durability));
        lines.add(Component.literal("Usually stops (75%+): "+Ballistics.stops(r,hp)));
        lines.add(Component.literal("Round   /   Penetration   /   HP if stopped"));
        for (var round:Ballistics.Round.values()) {
            int odds=Ballistics.chance(round,r,hp);
            String blunt=odds==100?"–":String.format(Locale.ROOT,"%.1f",Ballistics.resolve(round,r,hp,round.damage,99).hit().damage());
            lines.add(Component.literal(round.label+"   /   "+odds+"%   /   "+blunt));
        }
        lines.add(Component.literal("Standard body hit before other defenses"));
        return lines;
    }

    static float through(PlateItem.Rating r,int hp,boolean pierce,boolean heavy) {
        return Protection.rated(10,hp,r.durability,r,pierce,heavy).damage();
    }
}
