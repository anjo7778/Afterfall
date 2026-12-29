package dev.afterfall;

import com.google.common.collect.MapMaker;
import java.util.Locale;
import java.util.concurrent.ConcurrentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.*;
import net.minecraft.world.level.GameRules;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;

final class ArmorRig {
    private static final String KEY = "afterfall:plates_v1";
    private ArmorRig() {}

    // Weak identity keys follow the lifetime of the saved gear, including reloads and player clones.
    // Values contain only public plate numbers. Never hold the key, actor, inventory or level here.
    private static final ConcurrentMap<CompoundTag,Summary> summaries=new MapMaker().weakKeys().makeMap();
    private static final Summary EMPTY=new Summary(0,new int[PlateSync.ZONES.length]);
    private record Summary(int weight,int[] slots) {}

    private static CompoundTag data(LivingEntity wearer, boolean create) {
        var root=wearer.getPersistentData();
        if (wearer instanceof Player) {
            if (!(root.get(Player.PERSISTED_NBT_TAG) instanceof CompoundTag)) {
                if (!create) return null;
                root.put(Player.PERSISTED_NBT_TAG,new CompoundTag());
            }
            root=root.getCompound(Player.PERSISTED_NBT_TAG);
        }
        if (root.get(KEY) instanceof CompoundTag gear) return gear;
        if (!create) return null;
        var gear=new CompoundTag();
        root.put(KEY,gear);
        return gear;
    }

    static boolean hasGear(LivingEntity wearer) {
        var gear=data(wearer,false);
        return gear!=null && !gear.isEmpty();
    }

    static ItemStack get(LivingEntity wearer, ArmorZone zone) {
        return read(wearer,data(wearer,false),zone);
    }

    private static ItemStack read(LivingEntity wearer, CompoundTag gear, ArmorZone zone) {
        if (gear==null || !(gear.get(zone.name()) instanceof CompoundTag entry)) return ItemStack.EMPTY;
        var stack=ItemStack.parseOptional(wearer.registryAccess(),entry);
        return stack.getItem() instanceof PlateItem ? stack : ItemStack.EMPTY;
    }

    private static int packed(ItemStack stack) {
        return stack.getItem() instanceof PlateItem plate
                ? (plate.rating.level()<<8) | (stack.getMaxDamage()-stack.getDamageValue()) : 0;
    }

    private static int weight(int value) {
        var rating=PlateSync.rating(value);
        return rating==null?0:rating.weight;
    }

    private static Summary summary(LivingEntity wearer) {
        var gear=data(wearer,false);
        if (gear==null || gear.isEmpty()) return EMPTY;
        var saved=summaries.get(gear);
        if (saved!=null) return saved;
        int[] slots=new int[PlateSync.ZONES.length];
        int load=0;
        for (var zone:PlateSync.ZONES) {
            int value=packed(read(wearer,gear,zone));
            slots[zone.ordinal()]=value;
            load+=weight(value);
        }
        var result=new Summary(load,slots);
        summaries.put(gear,result);
        return result;
    }

    static int load(LivingEntity actor) { return summary(actor).weight; }
    static int[] appearance(LivingEntity actor) { return summary(actor).slots.clone(); }

    static void set(LivingEntity wearer, ArmorZone zone, ItemStack stack) {
        if (!stack.isEmpty() && !(stack.getItem() instanceof PlateItem)) return;
        var gear=data(wearer,!stack.isEmpty());
        if (gear==null) return;
        var previous=gear.isEmpty()?EMPTY:summaries.get(gear);
        int value=0;
        if (stack.isEmpty()) {
            if (!gear.contains(zone.name())) return;
            gear.remove(zone.name());
        } else {
            var one=stack.copyWithCount(1);
            PlateItem.select(one,zone);
            gear.put(zone.name(),one.save(wearer.registryAccess()));
            value=packed(one);
        }
        if (gear.isEmpty()) summaries.remove(gear);
        else if (previous!=null) {
            int i=zone.ordinal();
            var slots=previous.slots.clone();
            int total=previous.weight-weight(slots[i])+weight(value);
            slots[i]=value;
            summaries.put(gear,new Summary(total,slots));
        }
        PlateSync.changed(wearer);
    }

    static void transfer(Survivor from, Infected to) {
        var gear=data(from,false);
        if (gear!=null && !gear.isEmpty()) {
            from.getPersistentData().remove(KEY);
            to.getPersistentData().put(KEY,gear);
            PlateSync.changed(from);
            PlateSync.changed(to);
        }
    }

    static boolean authorized(Player player, LivingEntity wearer) {
        return AfterfallConfig.ALPHA1_OUTBREAK.get() && !player.isSpectator() && player.isAlive()
                && wearer.isAlive() && player.level()==wearer.level() && (player==wearer
                || wearer instanceof Survivor npc && npc.squad.belongs(player)
                && player.distanceToSqr(npc)<=36 && player.hasLineOfSight(npc));
    }

    static boolean fit(Player p, LivingEntity wearer, ArmorZone zone, ItemStack held) {
        if (!authorized(p,wearer)) return notice(p,"Only your own nearby squad members can be fitted.");
        if (!(held.getItem() instanceof PlateItem plate)) return notice(p,"Hold a plate to fit it.");
        var old = get(wearer,zone);
        set(wearer,zone,held);
        if (!p.isCreative()) held.shrink(1);
        give(p,old);
        p.displayClientMessage(Component.literal(zone.label+" • Level "+plate.rating.level()+" fitted"),true);
        return true;
    }

    static boolean remove(Player p, LivingEntity wearer, ArmorZone zone) {
        if (!authorized(p,wearer)) return false;
        var old = get(wearer,zone);
        if (old.isEmpty()) return false;
        set(wearer,zone,ItemStack.EMPTY);
        give(p,old);
        return true;
    }

    private static void give(Player p, ItemStack item) {
        if (!item.isEmpty() && !p.getInventory().add(item)) p.drop(item,false,true);
    }

    static boolean repair(Player p, LivingEntity wearer, ArmorZone zone) {
        if (!authorized(p,wearer)) return false;
        var stack = get(wearer,zone);
        if (!(stack.getItem() instanceof PlateItem plate) || !stack.isDamaged())
            return notice(p,"No damaged plate here.");
        var hand = p.getMainHandItem();
        if (!p.isCreative() && !hand.is(plate.rating.repair))
            return notice(p,"Hold "+plate.rating.repair.getDescription().getString()+" to repair.");
        if (!p.isCreative()) hand.shrink(1);
        stack.setDamageValue(Math.max(0,stack.getDamageValue()-(stack.getMaxDamage()+3)/4));
        set(wearer,zone,stack);
        return true;
    }

    private static boolean notice(Player p, String text) {
        p.displayClientMessage(Component.literal(text),true);
        return false;
    }

    static void drops(LivingDropsEvent event) {
        var actor = event.getEntity();
        if (!(actor.level() instanceof ServerLevel level)) return;
        if (actor instanceof Player) {
            if (level.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) return;
        } else if (!(actor instanceof Survivor || actor instanceof Infected)
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) return;
        if (!hasGear(actor)) return;
        for (var zone : ArmorZone.values()) {
            var stack = get(actor,zone);
            if (stack.isEmpty()) continue;
            set(actor,zone,ItemStack.EMPTY);
            var drop = new ItemEntity(level,actor.getX(),actor.getY(),actor.getZ(),stack);
            drop.setDefaultPickUpDelay();
            event.getDrops().add(drop);
        }
    }

    static int exposure(LivingEntity actor, ArmorZone zone, int risk) {
        var stack=get(actor,zone);
        if (!(stack.getItem() instanceof PlateItem plate)) return risk;
        int max=stack.getMaxDamage();
        return risk - risk*plate.rating.coverage*(max-stack.getDamageValue())/(100*max);
    }

    static void damage(LivingDamageEvent.Pre event) {
        var target=event.getEntity();
        if (!(target instanceof Player || target instanceof Survivor || target instanceof Infected)
                || target.level().isClientSide || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || event.getNewDamage()<=0 || !hasGear(target)) return;
        DamageSource source=event.getSource();
        var actor=source.getDirectEntity();
        if (source.is(DamageTypeTags.BYPASSES_ARMOR) || source.is(DamageTypeTags.IS_EXPLOSION)
                || !(actor instanceof Projectile || actor instanceof LivingEntity) || actor==target) return;
        boolean piercing=actor instanceof AbstractArrow arrow && arrow.getPierceLevel()>0;
        boolean heavy=actor instanceof ThrownTrident || actor instanceof LivingEntity attacker
                && (attacker.getMainHandItem().getItem() instanceof AxeItem || attacker.getMainHandItem().is(Items.MACE));
        event.setNewDamage(absorb(target,ArmorZone.hit(target,source),event.getNewDamage(),piercing,heavy,
                actor instanceof Ballistics.Impact bullet?bullet:null));
    }

    static float absorb(LivingEntity actor, ArmorZone zone, float amount, boolean piercing, boolean heavy) {
        return absorb(actor,zone,amount,piercing,heavy,null);
    }

    private static float absorb(LivingEntity actor,ArmorZone zone,float amount,boolean piercing,boolean heavy,
                                Ballistics.Impact bullet) {
        var stack=get(actor,zone);
        if (!(stack.getItem() instanceof PlateItem plate) || amount<=0) return amount;
        int max=stack.getMaxDamage(), points=max-stack.getDamageValue();
        Protection.Hit hit;
        if (bullet==null) hit=Protection.rated(amount,points,max,plate.rating,piercing,heavy);
        else {
            var result=Ballistics.resolve(bullet.round,plate.rating,points,amount,actor.getRandom().nextInt(100));
            hit=result.hit();
            String info=zone.label+" • "+bullet.round.label+(result.penetrated()?" penetrated":" stopped • blunt impact");
            if (actor instanceof Player wearer) notice(wearer,info);
            if (bullet.getOwner() instanceof Player shooter) notice(shooter,info);
        }
        if (hit.remaining()==0) {
            set(actor,zone,ItemStack.EMPTY);
            actor.playSound(SoundEvents.SHIELD_BREAK,.85F,1);
            if (actor instanceof Player p) notice(p,zone.label+" plate destroyed");
        } else {
            stack.setDamageValue(max-hit.remaining());
            set(actor,zone,stack);
            if (Protection.stage(points,max)!=Protection.stage(hit.remaining(),max)) {
                actor.playSound(SoundEvents.SHIELD_BLOCK,.7F,.8F);
                if (actor instanceof Player p) notice(p, zone.label+" plate "
                        +Protection.stage(hit.remaining(),max).name().toLowerCase(Locale.ROOT));
            }
        }
        return hit.damage();
    }
}
