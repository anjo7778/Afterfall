package dev.afterfall;

import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FieldView {
    private static int motion;
    private static CustomData lastData;
    private static CompoundTag displayData;
    private static final int MINT = 0xff71efc9;
    private static final int AMBER = 0xffffba60;

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        var command = Commands.literal("fieldcam");
        String[] names = {"off", "subtle", "cinematic"};
        for (int i=0; i<names.length; i++) {
            int setting = i;
            command.then(Commands.literal(names[i]).executes(context -> {
                motion = setting;
                context.getSource().sendSuccess(() -> Component.literal("Field camera / " + names[setting]), false);
                return 1;
            }));
        }
        event.getDispatcher().register(command);
    }

    static float roll(float time, float speed, float strafe, float hurt, boolean low, int mode) {
        float strength = mode == 2 ? 1F : mode == 1 ? .42F : 0;
        float gait = Mth.sin(time * .71F) * Math.min(1, speed * 4) * .64F;
        float breath = Mth.sin(time * .15F) * (low ? .38F : .08F);
        return Mth.clamp((gait + breath - strafe * .8F + hurt * .18F) * strength, -2.5F, 2.5F);
    }

    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles event) {
        var client = Minecraft.getInstance();
        var p = client.player;
        if (motion == 0 || p == null || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || !client.options.getCameraType().isFirstPerson() || event.getCamera().getEntity() != p
                || p.isPassenger() || p.isSleeping() || p.isSpectator() || !p.isAlive() || p.isScoping()) return;
        event.setRoll(event.getRoll() + roll(p.tickCount + (float)event.getPartialTick(),
                (float)p.getDeltaMovement().horizontalDistance(), p.xxa, p.hurtTime,
                p.getHealth() < p.getMaxHealth() * .4F, motion));
    }

    @SubscribeEvent
    public static void display(RenderGuiEvent.Post event) {
        var client = Minecraft.getInstance();
        var player = client.player;
        if (player == null || client.options.hideGui || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;
        var stack = player.getMainHandItem();
        if (!stack.is(Afterfall.TERMINAL.get())) stack = player.getOffhandItem();
        if (!stack.is(Afterfall.TERMINAL.get())) return;
        // Terminal actions replace the component. Age, position and dimension still update every frame.
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY);
        if (data!=lastData) {
            displayData=data.copyTag();
            lastData=data;
        }
        var tag=displayData;
        int mode = FieldTerminal.mode(tag), power = FieldTerminal.power(tag);
        var g = event.getGuiGraphics();
        int x = 12, y = 12;
        g.fill(x,y,x+105,y+103,0xe608181b);
        g.fill(x,y,x+105,y+1,MINT);
        g.drawString(client.font, FieldTerminal.MODES[mode],x+6,y+6,MINT,false);
        g.drawString(client.font, power + "/24",x+68,y+6,power <= 4 ? AMBER : MINT,false);
        int cx=x+52, cy=y+53;
        g.fill(cx-32,cy-32,cx+33,cy+33,0xff113432);
        for (int i=-32; i<=32; i+=16) {
            g.fill(cx+i,cy-32,cx+i+1,cy+33,0xff26504b);
            g.fill(cx-32,cy+i,cx+33,cy+i+1,0xff26504b);
        }
        g.drawString(client.font, "N",x+7,y+21,MINT,false);
        var marker = FieldTerminal.marker(tag, player.level());
        String footer = "Use to scan";
        if (marker != null) {
            double dx = marker.getX()-player.getBlockX(), dz = marker.getZ()-player.getBlockZ();
            double distance=Math.hypot(dx,dz);
            double scale = 1.3 / Math.max(1, distance/23);
            int mx = cx+(int)(dx*scale), mz = cy+(int)(dz*scale);
            g.fill(mx-2,mz-2,mx+3,mz+3,AMBER);
            footer = "Mark  " + Math.round(distance) + " m";
        } else if (mode != 0) footer = switch (mode) {
            case 1 -> "Use to mark";
            case 2 -> "Use for roster";
            default -> "Use for report";
        };
        if (mode>=FieldOps.WATCH) footer = FieldOps.active(tag,player.level()) ? "LIVE / use exit" : FieldOps.LABELS[mode];
        if (mode==FieldOps.RECON) footer="Archive "+Integer.bitCount(tag.getInt("AFResearch"))+"/16";
        if (tag.getInt("AFLamp")!=0) g.drawString(client.font,tag.getInt("AFLamp")==FieldOps.LIGHT?"L":"V",x+7,y+73,AMBER,false);
        long age = player.level().getGameTime()-tag.getLong("AFTime");
        if (mode == 0 && age >= 0 && age < 80 &&
                player.level().dimension().location().toString().equals(tag.getString("AFScanDim"))) {
            var hits = tag.getLongArray("AFBlips");
            for (int i=0; i<Math.min(hits.length,32); i++) {
                int bx=(int)((BlockPos.getX(hits[i])-player.getBlockX())*1.3), bz=(int)((BlockPos.getZ(hits[i])-player.getBlockZ())*1.3);
                if (Math.abs(bx)<=31 && Math.abs(bz)<=31)
                    g.fill(cx+bx-1,cy+bz-1,cx+bx+2,cy+bz+2,0xffff745c);
            }
            footer = hits.length + " returns / " + (4-age/20) + "s";
        }
        if (mode==FieldOps.RECON && ReconPhoto.ready)
            g.blit(ReconPhoto.ID,cx-32,cy-32,64,64,0F,0F,192,192,192,192);
        var facing = player.getLookAngle();
        for (int i=1;i<=6;i++) {
            int fx=cx+(int)(facing.x*i), fz=cy+(int)(facing.z*i);
            g.fill(fx,fz,fx+1,fz+1,MINT);
        }
        g.fill(cx-1,cy-1,cx+2,cy+2,0xffffffff);
        g.drawString(client.font,footer,x+6,y+90,0xffb9d5ca,false);
    }
}
