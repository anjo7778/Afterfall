package dev.afterfall;

import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.phys.*;

final class FieldOps {
    static final int WATCH=4, LIGHT=5, NV=6, RECON=7, DRONE=8, SHARE=9;
    static final String[] LABELS = {"Scan", "Set marker", "Roster", "Report", "View camera",
            "Toggle lamp", "Night vision", "Survey", "Launch drone", "Share mark"};

    static String dim(Level level) { return level.dimension().location().toString(); }

    static boolean clear(Level level, Vec3 from, Vec3 to, Entity viewer) {
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,viewer))
                .getType() == HitResult.Type.MISS;
    }

    static void tell(Player p,String text) { p.displayClientMessage(Component.literal(text),true); }

    static InteractionResult bind(UseOnContext ctx) {
        var p=ctx.getPlayer();
        var level=ctx.getLevel();
        var stack=ctx.getItemInHand();
        var tag=FieldTerminal.data(stack);
        if (p==null || p.isSpectator() || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || FieldTerminal.mode(tag)!=WATCH || !level.getBlockState(ctx.getClickedPos()).is(Blocks.OBSERVER))
            return InteractionResult.PASS;
        if (!level.isClientSide) {
            if (tag.getInt("AFWear")>=3) {
                var copper=p.getItemInHand(ctx.getHand()==net.minecraft.world.InteractionHand.MAIN_HAND?
                        net.minecraft.world.InteractionHand.OFF_HAND:net.minecraft.world.InteractionHand.MAIN_HAND);
                if (!copper.is(Items.COPPER_INGOT)) { tell(p,"Damaged link • copper ingot in other hand"); return InteractionResult.CONSUME; }
                if (!p.isCreative()) copper.shrink(1);
                tag.putInt("AFWear",0);
            }
            tag.putLong("AFWatch",ctx.getClickedPos().asLong());
            tag.putString("AFWatchDim",dim(level));
            tag.remove("AFView");
            stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
            tell(p,"Camera paired • observer face points outward");
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    static BlockPos camera(Level level, Player p, CompoundTag tag) {
        if (tag.getInt("AFWear")>=3 || !tag.contains("AFWatch") || !dim(level).equals(tag.getString("AFWatchDim"))) return null;
        var pos=BlockPos.of(tag.getLong("AFWatch"));
        if (!p.blockPosition().closerThan(pos,48) || !level.hasChunkAt(pos)
                || !level.getBlockState(pos).is(Blocks.OBSERVER)) return null;
        var lens=pos.relative(level.getBlockState(pos).getValue(ObserverBlock.FACING));
        return level.hasChunkAt(lens) && level.getBlockState(lens).getCollisionShape(level,lens).isEmpty() ? pos : null;
    }

    static boolean wired(Level world,Player p,CompoundTag tag) {
        if (FieldTerminal.mode(tag)!=WATCH) return false;
        var pos=camera(world,p,tag);
        return pos!=null && world.hasNeighborSignal(pos);
    }

    static boolean mounted(Player p, ItemStack stack) {
        if (p.tickCount%5!=0) return false;
        var tag=FieldTerminal.data(stack);
        if (tag.getInt("AFLamp")!=LIGHT) return false;
        return tag.getBoolean("AFHead") && !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                || tag.getBoolean("AFWeapon") && p.getMainHandItem().getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem;
    }

    static boolean active(CompoundTag tag, Level level) {
        long left=tag.getLong("AFView")-level.getGameTime();
        return left>0 && left<=160 && dim(level).equals(tag.getString("AFViewDim"));
    }

    static boolean use(ServerLevel level,Player p,CompoundTag tag) {
        int mode=FieldTerminal.mode(tag);
        if (mode==WATCH || mode==DRONE) {
            if (active(tag,level)) { tag.remove("AFView"); return false; }
            if (mode==WATCH && tag.getInt("AFWear")>=3) { tell(p,"Repair link with copper at an observer"); return false; }
            if (mode==WATCH && camera(level,p,tag)==null) {
                tell(p,"Pair a clear observer within 48 m"); return false;
            }
            if (mode==DRONE) {
                Vec3 start=p.getEyePosition();
                Vec3 lift=start.add(0,8,0);
                if (!clear(level,start,lift,p)) { tell(p,"Need 8 m of overhead clearance"); return false; }
                Vec3 end=lift.add(Vec3.directionFromRotation(0,p.getYRot()).scale(16));
                if (!level.hasChunkAt(BlockPos.containing(end)) || !clear(level,lift,end,p)) {
                    tell(p,"Drone flight path obstructed"); return false;
                }
                tag.putDouble("AFX",lift.x); tag.putDouble("AFY",lift.y); tag.putDouble("AFZ",lift.z);
                tag.putFloat("AFYaw",p.getYRot());
                ZombieHearing.investigate(level,p.position(),14);
            }
            tag.putLong("AFView",level.getGameTime()+160);
            tag.putString("AFViewDim",dim(level));
            return true;
        }
        if (mode==LIGHT || mode==NV) {
            boolean enable=tag.getInt("AFLamp")!=mode;
            tag.putInt("AFLamp",enable?mode:0);
            tag.putBoolean("AFHead",enable && !p.getItemBySlot(EquipmentSlot.HEAD).isEmpty());
            tag.putBoolean("AFWeapon",enable && p.getMainHandItem().getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem);
            tag.putLong("AFDrain",level.getGameTime()+200);
            tell(p,enable ? FieldTerminal.MODES[mode]+" on" : "Optics off");
            return enable;
        }
        if (mode==RECON) return survey(level,p,tag);
        var mark=FieldTerminal.marker(tag,level);
        if (mark==null) { tell(p,"Set a marker first"); return false; }
        var msg=Component.literal("Field mark / "+p.getName().getString()+" / "+mark.toShortString()
                +" / strains logged "+Integer.bitCount(tag.getInt("AFResearch")));
        for (Player ally:level.players())
            if (ally==p || p.isAlliedTo(ally) && p.distanceToSqr(ally)<=96*96) ally.sendSystemMessage(msg);
        var allies=new ArrayList<Survivor>();
        level.getEntities(Population.HUMAN.get(),p.getBoundingBox().inflate(32),
                s -> s.squad.belongs(p) && s.squad.order()==Squad.Order.HOLD,allies,16);
        int routed=0;
        for (var s:allies) if (s.squad.route(mark)) routed++;
        tell(p,"Patrol routes sent / "+routed);
        return true;
    }

    static boolean survey(ServerLevel level,Player p,CompoundTag tag) {
        var origin=p.getEyePosition();
        var hit=p.pick(64,1,false);
        var finish=hit.getLocation();
        var target=ProjectileUtil.getEntityHitResult(level,p,origin,finish,new AABB(origin,finish).inflate(1),
                e -> e instanceof Infected && e.isAlive(),.1F);
        if (target!=null && target.getEntity() instanceof Infected mob) {
            finish=target.getLocation();
            int records=tag.getInt("AFResearch") | (1<<mob.strain().ordinal());
            tag.putInt("AFResearch",records);
            tag.putString("AFLast",mob.strain().key());
            p.sendSystemMessage(mob.getDisplayName().copy().append(" / skull "+mob.shell()+" / torso "+mob.plate()
                    +" / helmet "+(!mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty()?"yes":"no")
                    +ArmorMenu.summary(mob)+" / archive "+Integer.bitCount(records)+"/16"));
        } else if (hit.getType()==HitResult.Type.MISS) {
            tell(p,"Out of range • 64 m"); return false;
        }
        BlockPos mark=BlockPos.containing(finish);
        tag.putLong("AFPoint",mark.asLong());
        tag.putString("AFDim",dim(level));
        tell(p,"Marked "+mark.toShortString()+" / "+Math.round(origin.distanceTo(finish))+" m");
        return true;
    }

    static void tick(ItemStack stack,ServerLevel level,Player p) {
        if (p.isSpectator() || !p.isAlive() || p.tickCount%5!=0) return;
        var tag=FieldTerminal.data(stack);
        int lamp=tag.getInt("AFLamp");
        int power=FieldTerminal.power(tag);
        boolean dirty=false;
        if (lamp==LIGHT || lamp==NV) {
            long now=level.getGameTime(), due=tag.getLong("AFDrain");
            if (due<=now || due>now+200) {
                if (power==0) { tag.putInt("AFLamp",0); stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag)); return; }
                if (!p.isCreative()) tag.putInt("AFPower",--power);
                tag.putLong("AFDrain",now+200);

                dirty=true;
            }
            if (lamp==LIGHT) Beam.cast(level,p,power);
            if (lamp==NV && p.tickCount%20==0)
                p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION,240,0,true,false,false));
        }
        if (FieldTerminal.mode(tag)==WATCH && p.tickCount%20==0 && (stack==p.getMainHandItem() || stack==p.getOffhandItem())) {
            var pos=camera(level,p,tag);
            if (pos!=null && (power>0 || level.hasNeighborSignal(pos))) {
                var dir=level.getBlockState(pos).getValue(ObserverBlock.FACING);
                Vec3 eye=pos.relative(dir).getCenter();
                var threats=new ArrayList<Infected>();
                level.getEntities(Population.ZOMBIE.get(),new AABB(eye,eye).inflate(12),
                        z -> z.isAlive() && z.distanceToSqr(eye)<144 && z.position().subtract(eye)
                        .dot(Vec3.atLowerCornerOf(dir.getNormal()))>0 && clear(level,eye,z.getEyePosition(),p),threats,8);
                if (!threats.isEmpty() && level.getGameTime()>=tag.getLong("AFNextAlarm")) {
                    tag.putLong("AFNextAlarm",level.getGameTime()+120);
                    level.playSound(null,pos,SoundEvents.BELL_BLOCK,SoundSource.BLOCKS,1,.85F);
                    ZombieHearing.investigate(level,eye,20);
                    if (threats.stream().anyMatch(z -> z.distanceToSqr(eye)<4)) tag.putInt("AFWear",tag.getInt("AFWear")+1);
                    tell(p,tag.getInt("AFWear")>=3 ? "Camera link broken • repair with copper" : "Perimeter breach / "+pos.toShortString());
                    if (!p.isCreative() && !level.hasNeighborSignal(pos)) tag.putInt("AFPower",Math.max(0,power-1));
                    dirty=true;
                }
            }
        }
        if (dirty) stack.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
    }
}
