package dev.afterfall.client;

import dev.afterfall.ClothingAction;
import dev.afterfall.Garment;
import dev.afterfall.RoxyWardrobe.Slot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.client.event.ContainerScreenEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;

public final class InventoryClothes {
    private static final Slot[] SLOTS=Slot.values();
    private static final int X=97,Y=61;
    private static final String[][] ICONS={
        {"..##..##..",".###..###.","####..####","####..####","##.#..#.##","##.#..#.##","##.#..#.##","##.#..#.##","...#..#...","..##..##.."},
        {"..##..##..",".###..###.","##########","##########","##.####.##","...####...","...####...","...####...","...####...","...####..."},
        {".########.",".########.",".########.",".###..###.",".###..###.",".###..###.",".###..###.",".###..###.",".###..###.",".###..###."},
        {"..........","..........","###...###.","###...###.","###...###.","####..####","####..####","####..####","..........",".........."},
        {"..........","..#....#..","..#....#..",".###..###.",".########.",".########.",".########.",".########.","..........",".........."},
        {"..........","..........","##########","##########",".########.","..######..","...####...","....##....","..........",".........."}
    };
    static void register(){
        var events=NeoForge.EVENT_BUS;
        events.addListener(InventoryClothes::layout);
        events.addListener(InventoryClothes::draw);
        events.addListener(InventoryClothes::hover);
        events.addListener(InventoryClothes::click);
        events.addListener(InventoryClothes::confirm);
    }
    private static boolean visible(InventoryScreen screen){
        return screen.width>=379 || !screen.getRecipeBookComponent().isVisible();
    }
    private static void layout(ScreenEvent.Render.Pre e){
        if(!(e.getScreen() instanceof InventoryScreen s))return;
        // Vanilla repositions this button whenever the book toggles.
        for(var child:s.children())if(child instanceof ImageButton b && b.getX()==s.getGuiLeft()+104 &&
                b.getY()==s.height/2-22 && b.getWidth()==20 && b.getHeight()==18){
            b.setPosition(s.getGuiLeft()+152,s.getGuiTop()+5);
        }
    }
    private static int hit(InventoryScreen s,double mouseX,double mouseY){
        double x=mouseX-s.getGuiLeft()-X,y=mouseY-s.getGuiTop()-Y;
        if(x>=-20 && x< -2 && y>=-37 && y< -1)return 4+(int)(y+37)/18;
        return x>=0 && x<72 && y>=0 && y<18?(int)x/18:-1;
    }
    private static void draw(ContainerScreenEvent.Render.Foreground e){
        if(!(e.getContainerScreen() instanceof InventoryScreen s) || !visible(s))return;
        var p=Minecraft.getInstance().player;
        var g=e.getGuiGraphics();
        boolean fitted=dev.afterfall.RoxyWardrobe.contoured(p);
        boolean active=overFit(s,e.getMouseX(),e.getMouseY());
        g.fill(77,7,94,21,active?0xff696b86:0xff38393f);
        g.drawString(Minecraft.getInstance().font,"Fit",79,10,fitted?0xff8debd9:0xffeeeeee,false);
        boolean roxy=dev.afterfall.RoxyWardrobe.roxy(p);
        boolean focus=overModel(s,e.getMouseX(),e.getMouseY());
        // Small selectable portrait inside the preview, clear of armor and crafting slots.
        g.pose().pushPose();
        g.pose().translate(0,0,210);
        g.fill(27,9,40,22,focus?0xfffaf2dc:roxy?0xff84ead8:0xff696671);
        g.fill(28,10,39,21,0xff28242f);
        g.fill(30,13,37,20,0xffeab8a3);
        g.fill(29,11,38,15,0xff4b4151);
        g.fill(33,13,34,17,0xff4b4151);
        g.fill(31,16,32,18,0xff392e3e);
        g.fill(35,16,36,18,0xff392e3e);
        g.fill(36,12,38,13,0xffeae5ec);
        g.fill(36,14,38,15,0xffeae5ec);
        g.pose().popPose();
        var reading=dev.afterfall.Comfort.read(p);
        int color=reading.tint();
        g.fill(137,46,169,59,0xff38393f);
        g.fill(142,48,144,55,color);
        g.fill(141,53,145,57,color);
        String heat=""+reading.warmth();
        var font=Minecraft.getInstance().font;
        g.drawString(font,heat,156-font.width(heat)/2,49,color,false);
        int over=hit(s,e.getMouseX(),e.getMouseY());
        for(int i=0;i<SLOTS.length;i++){
            int x=i<4?X+18*i:77,y=i<4?Y:24+(i-4)*18;
            var item=SLOTS[i].get(p);
            g.fill(x,y,x+18,y+18,0xffffffff);
            g.fill(x,y,x+17,y+17,0xff373737);
            g.fill(x+1,y+1,x+17,y+17,0xff8b8b8b);
            if(item.isEmpty())icon(g,x+4,y+4,i);
            else{
                g.renderItem(item,x+1,y+1);
                int dirt=Garment.dirt(item);
                if(dirt>0){
                    g.pose().pushPose();
                    g.pose().translate(0,0,190);
                    g.fill(x+1,y+15,x+1+(int)Math.ceil(dirt*.16),y+17,0xffeea449);
                    g.pose().popPose();
                }
            }
            if(i==over)net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.renderSlotHighlight(g,x+1,y+1,195);
        }
    }
    private static void icon(GuiGraphics g,int x,int y,int i){
        for(int row=0;row<10;row++)for(int col=0;col<10;col++)
            if(ICONS[i][row].charAt(col)=='#')g.fill(x+col,y+row,x+col+1,y+row+1,0xffc7c7c7);
    }
    private static boolean overModel(InventoryScreen s,double mx,double my){
        double x=mx-s.getGuiLeft(),y=my-s.getGuiTop();
        return x>=27 && x<40 && y>=9 && y<22;
    }
    private static boolean overFit(InventoryScreen s,double mx,double my){
        double x=mx-s.getGuiLeft(),y=my-s.getGuiTop();
        return x>=77 && x<94 && y>=7 && y<21;
    }
    private static void hover(ScreenEvent.Render.Post e){
        if(!(e.getScreen() instanceof InventoryScreen s) || !visible(s) || !s.getMenu().getCarried().isEmpty())return;
        int i=hit(s,e.getMouseX(),e.getMouseY());
        int mx=e.getMouseX()-s.getGuiLeft(),my=e.getMouseY()-s.getGuiTop();
        if(overModel(s,e.getMouseX(),e.getMouseY())){
            var mc=Minecraft.getInstance();
            boolean roxy=dev.afterfall.RoxyWardrobe.roxy(mc.player);
            e.getGuiGraphics().renderTooltip(mc.font,java.util.List.of(
                Component.literal(roxy?"Roxy":"Your skin").withColor(0x93ead9),
                Component.literal(roxy?"Click to restore your skin":"Click to play as Roxy"),
                Component.literal("Keeps your equipped clothes").withColor(0xb3aeba)),
                java.util.Optional.empty(),e.getMouseX(),e.getMouseY());
            return;
        }
        if(mx>=137&&mx<169&&my>=46&&my<59){
            var mc=Minecraft.getInstance();
            var r=dev.afterfall.Comfort.read(mc.player);
            e.getGuiGraphics().renderTooltip(mc.font,java.util.List.of(
                Component.literal(r.label()+"  •  "+r.score()+" pts").withColor(r.tint()),
                Component.literal("Climate "+r.climate()+"   Insulation +"+r.warmth()),
                Component.literal((r.wet()?"Wet":"Dry")+(r.active()?"   Sprinting":"")+"   •   Comfort 16–28")),java.util.Optional.empty(),e.getMouseX(),e.getMouseY());
            return;
        }
        if(overFit(s,e.getMouseX(),e.getMouseY())){
            var mc=Minecraft.getInstance();
            String current=dev.afterfall.RoxyWardrobe.contoured(mc.player)?"Contoured":"Straight";
            e.getGuiGraphics().renderTooltip(mc.font,Component.literal(current+" fit • Click to switch"),e.getMouseX(),e.getMouseY());
            return;
        }
        if(i<0)return;
        var mc=Minecraft.getInstance();
        var stack=SLOTS[i].get(mc.player);
        if(stack.isEmpty())e.getGuiGraphics().renderTooltip(mc.font,Component.translatable("afterfall.clothes."+SLOTS[i].key),e.getMouseX(),e.getMouseY());
        else e.getGuiGraphics().renderTooltip(mc.font,stack,e.getMouseX(),e.getMouseY());
    }
    private static void click(ScreenEvent.MouseButtonPressed.Pre e){
        if(!(e.getScreen() instanceof InventoryScreen s) || !visible(s) || e.getButton()>1)return;
        int i=hit(s,e.getMouseX(),e.getMouseY());
        if(overModel(s,e.getMouseX(),e.getMouseY()) && s.getMenu().getCarried().isEmpty()){
            boolean roxy=dev.afterfall.RoxyWardrobe.roxy(Minecraft.getInstance().player);
            PacketDistributor.sendToServer(new ClothingAction(ClothingAction.MODEL,roxy?0:1));
            e.setCanceled(true);
            return;
        }
        if(overFit(s,e.getMouseX(),e.getMouseY()) && s.getMenu().getCarried().isEmpty()){
            boolean fit=dev.afterfall.RoxyWardrobe.contoured(Minecraft.getInstance().player);
            PacketDistributor.sendToServer(new ClothingAction(ClothingAction.FIT,fit?0:1));
            e.setCanceled(true);
            return;
        }
        if(i>=0){
            int mode=Screen.hasShiftDown() && s.getMenu().getCarried().isEmpty()?ClothingAction.STORE:ClothingAction.CURSOR;
            if(i==0 && e.getButton()==1 && !Screen.hasShiftDown() && s.getMenu().getCarried().isEmpty()
                    && Garment.hooded(Slot.COAT.get(Minecraft.getInstance().player)))mode=ClothingAction.HOOD;
            PacketDistributor.sendToServer(new ClothingAction(mode,i));
            e.setCanceled(true);
        }else if(Screen.hasShiftDown() && s.getMenu().getCarried().isEmpty()){
            int x=(int)e.getMouseX()-s.getGuiLeft(),y=(int)e.getMouseY()-s.getGuiTop();
            for(var slot:s.getMenu().slots)if(slot.index>=9 && slot.index<=44 && slot.getItem().getItem() instanceof Garment &&
                    x>=slot.x-1 && x<slot.x+17 && y>=slot.y-1 && y<slot.y+17){
                PacketDistributor.sendToServer(new ClothingAction(ClothingAction.EQUIP,slot.index));
                e.setCanceled(true);
                return;
            }
        }
    }
    private static void confirm(PlayerInteractEvent.EntityInteract e){
        var p=e.getEntity();
        if(!p.level().isClientSide || !p.isShiftKeyDown() || p.isSpectator() || !p.mayBuild() ||
                e.getHand()!=InteractionHand.MAIN_HAND || !(e.getTarget() instanceof Villager v) || v.isBaby())return;
        var item=p.getMainHandItem().copy();
        if(!(item.getItem() instanceof Garment))return;
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        var mc=Minecraft.getInstance();
        boolean sell=v.getVillagerData().getProfession()==VillagerProfession.SHEPHERD && !p.isCreative()
                && Garment.dirt(item)==0 && Garment.wear(item)==0;
        var prompt=new ConfirmScreen(ok->{
            mc.setScreen(null);
            if(ok && p==mc.player && net.minecraft.world.item.ItemStack.matches(item,p.getMainHandItem()))
                PacketDistributor.sendToServer(new ClothingAction.Offer(v.getId(),sell,Item.getId(item.getItem())));
        },Component.literal(sell?"Sell ":"Give ").append(item.getHoverName()).append(" to ").append(v.getName()).append("?"),
        Component.literal(sell?"The shepherd pays one emerald if they accept.":"This is a gift. They decide when to wear it."),
        Component.literal(sell?"Sell":"Give"),Component.literal("Cancel"));
        mc.setScreen(prompt);
        prompt.setDelay(6);
    }
}
