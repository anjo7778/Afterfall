package dev.afterfall;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.registries.DeferredRegister;
import dev.afterfall.Ballistics.Round;

final class Firearm extends Item {
    enum Type {
        SCOUT("scout",Round.LIGHT,10,8,40),
        SIDEARM("sidearm",Round.SERVICE,8,7,32),
        CARBINE("carbine",Round.RIFLE,12,10,64);

        final String id;
        final Round standard;
        final int capacity,delay,range;
        Supplier<Firearm> item;
        Type(String id,Round standard,int capacity,int delay,int range) {
            this.id=id; this.standard=standard; this.capacity=capacity; this.delay=delay; this.range=range;
        }
        boolean accepts(Round r) { return r!=null && (r==standard || r.id.equals(standard.id+"_ap")); }
    }
    final Type type;
    private Firearm(Type type) { super(new Properties().stacksTo(1)); this.type=type; }

    static void register(DeferredRegister.Items items) {
        for (var round:Round.values()) round.item=items.register("ammo_"+round.id,()->new Item(new Properties()));
        for (var type:Type.values()) type.item=items.register(type.id,()->new Firearm(type));
    }

    record Magazine(Round round,int count) {}
    Magazine read(ItemStack stack) {
        var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        int count=Math.clamp(data.getInt("Rounds"),0,type.capacity);
        if (count>0) for (var r:Round.values())
            if (type.accepts(r) && r.id.equals(data.getString("Ammo"))) return new Magazine(r,count);
        return new Magazine(null,0);
    }

    private void write(ItemStack stack,Round r,int count) {
        CustomData.update(DataComponents.CUSTOM_DATA,stack,tag->{
            tag.putInt("Rounds",count);
            tag.putString("Ammo",count==0?"":r.id);
        });
    }

    String status(ItemStack stack) {
        var mag=read(stack);
        return (mag.count==0?type.standard.label:mag.round.label)+"   "+mag.count+" / "+type.capacity;
    }

    @Override public void appendHoverText(ItemStack stack,TooltipContext context,List<Component> lines,TooltipFlag flag) {
        lines.add(Component.literal(status(stack)));
        lines.add(Component.literal("Use to fire • Hold sneak + use to reload"));
        lines.add(Component.literal("Offhand selects standard or AP"));
    }

    private ItemStack supply(Player p,Magazine mag) {
        var hand=p.getOffhandItem();
        if (type.accepts(Round.of(hand))) return hand;
        for (var stack:p.getInventory().items) {
            var r=Round.of(stack);
            if (type.accepts(r) && (mag.count==0 || r==mag.round)) return stack;
        }
        return ItemStack.EMPTY;
    }

    @Override public UseAnim getUseAnimation(ItemStack stack) { return UseAnim.CROSSBOW; }
    @Override public int getUseDuration(ItemStack stack,LivingEntity actor) { return 24; }

    @Override public InteractionResultHolder<ItemStack> use(Level level,Player p,InteractionHand hand) {
        var gun=p.getItemInHand(hand);
        if (hand!=InteractionHand.MAIN_HAND || !AfterfallConfig.ALPHA1_OUTBREAK.get() || p.isSpectator()
                || p.getCooldowns().isOnCooldown(this)) return InteractionResultHolder.pass(gun);
        var mag=read(gun);
        if (mag.count==0 || p.isShiftKeyDown()) {
            var ammo=supply(p,mag);
            if (ammo.isEmpty() || mag.count==type.capacity && Round.of(ammo)==mag.round) {
                if (!level.isClientSide) p.displayClientMessage(Component.literal(ammo.isEmpty()
                        ?"Need "+type.standard.label+" ammo • select AP in offhand":"Magazine full"),true);
                return InteractionResultHolder.fail(gun);
            }
            p.startUsingItem(hand);
            return InteractionResultHolder.consume(gun);
        }
        if (level instanceof ServerLevel server) {
            write(gun,mag.round,mag.count-1);
            p.getCooldowns().addCooldown(this,type.delay);
            fire(server,p,mag.round);
        }
        return InteractionResultHolder.sidedSuccess(gun,level.isClientSide);
    }

    @Override public ItemStack finishUsingItem(ItemStack gun,Level level,LivingEntity actor) {
        if (!(actor instanceof Player p) || level.isClientSide || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return gun;
        var mag=read(gun);
        var ammo=supply(p,mag);
        var r=Round.of(ammo);
        if (!type.accepts(r)) return gun;
        int retained=mag.round==r?mag.count:0;
        int loaded=Math.min(type.capacity-retained,ammo.getCount());
        if (loaded==0) return gun;
        ammo.shrink(loaded);
        write(gun,r,retained+loaded);
        if (retained==0 && mag.count>0) p.getInventory().placeItemBackInInventory(new ItemStack(mag.round.item.get(),mag.count));
        p.getCooldowns().addCooldown(this,6);
        level.playSound(null,p.blockPosition(),SoundEvents.IRON_TRAPDOOR_CLOSE,SoundSource.PLAYERS,.55F,1.4F);
        return gun;
    }

    void fire(ServerLevel level,Player p,Round round) {
        var start=p.getEyePosition();
        var end=start.add(p.getLookAngle().scale(type.range));
        var wall=level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        end=wall.getLocation();
        var hit=ProjectileUtil.getEntityHitResult(level,p,start,end,new AABB(start,end).inflate(.5),
                e->e instanceof LivingEntity && e.isPickable() && !e.isSpectator() && e.isAlive(),0F);
        // A lunging jaw or taut tongue can extend beyond the rooted body. Keep the
        // nearest block or actor in front of it, without enlarging the collision box.
        double near=start.distanceTo(hit==null?end:hit.getLocation());
        var direction=end.subtract(start).normalize();
        for (var g:level.getEntitiesOfClass(Gutmaw.class,new AABB(start,end).inflate(Gutmaw.RANGE),
                m->m.isAlive() && m.isPickable() && m.mode()!=Gutmaw.IDLE)) {
            var ray=GutmawAnatomy.ray(g,start,direction);
            if (ray.part>=0 && ray.part<=GutmawAnatomy.TONGUE && ray.best<near) {
                near=ray.best;
                hit=new net.minecraft.world.phys.EntityHitResult(g,start.add(direction.scale(near)));
            }
        }
        level.playSound(null,p.blockPosition(),SoundEvents.FIREWORK_ROCKET_BLAST,SoundSource.PLAYERS,1.6F,.72F);
        p.gameEvent(GameEvent.PROJECTILE_SHOOT);
        if (hit!=null && hit.getEntity() instanceof LivingEntity target) {
            if (target instanceof Player other && !p.canHarmPlayer(other)) return;
            var path=end.subtract(start);
            var impact=new Ballistics.Impact(p,round,start,path);
            target.hurt(level.damageSources().arrow(impact,p),round.damage);
            end=hit.getLocation();
        }
        level.sendParticles(ParticleTypes.SMOKE,end.x,end.y,end.z,4,.08,.08,.08,.01);
    }
}
