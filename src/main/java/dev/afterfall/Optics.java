package dev.afterfall;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

@EventBusSubscriber(modid=Afterfall.MOD_ID,value=Dist.CLIENT)
public final class Optics {
    private static ArmorStand lens;

    static ItemStack held(Minecraft mc) {
        if (mc.player==null) return ItemStack.EMPTY;
        if (mc.player.getMainHandItem().is(Afterfall.TERMINAL.get())) return mc.player.getMainHandItem();
        if (mc.player.getOffhandItem().is(Afterfall.TERMINAL.get())) return mc.player.getOffhandItem();
        return ItemStack.EMPTY;
    }

    @SubscribeEvent public static void zoom(ViewportEvent.ComputeFov e) {
        var mc=Minecraft.getInstance();
        var held=held(mc);
        if (!held.isEmpty() && mc.options.getCameraType().isFirstPerson() && mc.player.isShiftKeyDown()
                && AfterfallConfig.ALPHA1_OUTBREAK.get() && !mc.player.isScoping()
                && FieldTerminal.mode(FieldTerminal.data(held))==FieldOps.RECON) e.setFOV(e.getFOV()*.38);
    }

    @SubscribeEvent public static void update(ClientTickEvent.Post e) {
        var mc=Minecraft.getInstance();
        var held=held(mc);
        if (mc.level!=null && !held.isEmpty() && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.options.getCameraType().isFirstPerson() && AfterfallConfig.ALPHA1_OUTBREAK.get()
                && (mc.getCameraEntity()==mc.player || mc.getCameraEntity()==lens)
                && view(mc,FieldTerminal.data(held))) return;
        if (lens!=null && mc.getCameraEntity()==lens && mc.player!=null) mc.setCameraEntity(mc.player);
        lens=null;
    }

    private static boolean view(Minecraft mc,CompoundTag tag) {
        if (!FieldOps.active(tag,mc.level)) return false;
        Vec3 eye;
        float yaw,pitch;
        if (FieldTerminal.mode(tag)==FieldOps.WATCH) {
            var pos=FieldOps.camera(mc.level,mc.player,tag);
            if (pos==null) return false;
            var dir=mc.level.getBlockState(pos).getValue(ObserverBlock.FACING);
            eye=pos.relative(dir).getCenter();
            yaw=dir.getAxis().isVertical()?0:dir.toYRot();
            pitch=dir==Direction.UP?-90:dir==Direction.DOWN?90:12;
        } else if (FieldTerminal.mode(tag)==FieldOps.DRONE) {
            yaw=tag.getFloat("AFYaw");
            pitch=42;
            double t=(tag.getLong("AFView")-mc.level.getGameTime())/160.0;
            Vec3 start=new Vec3(tag.getDouble("AFX"),tag.getDouble("AFY"),tag.getDouble("AFZ"));
            eye=start.add(Vec3.directionFromRotation(0,yaw).scale(16*Math.sin(t*Math.PI)));
            if (mc.player.distanceToSqr(eye)>32*32 || !mc.level.hasChunkAt(BlockPos.containing(eye))
                    || !FieldOps.clear(mc.level,start,eye,mc.player)) return false;
        } else return false;
        if (lens==null || lens.level()!=mc.level) lens=new ArmorStand(mc.level,eye.x,eye.y,eye.z);
        lens.moveTo(eye.x,eye.y-lens.getEyeHeight(),eye.z,yaw,pitch);
        lens.setOldPosAndRot();
        if (mc.getCameraEntity()!=lens) mc.setCameraEntity(lens);
        return true;
    }
}
