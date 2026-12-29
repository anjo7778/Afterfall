package dev.afterfall;

import java.util.Locale;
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

    private static CompoundTag data(LivingEntity wearer, boolean create) {
        var root = wearer.getPersistentData();
        if (wearer instanceof Player) {
            if (create && !root.contains(Player.PERSISTED_NBT_TAG))
                root.put(Player.PERSISTED_NBT_TAG, new CompoundTag());
            root = root.getCompound(Player.PERSISTED_NBT_TAG);
        }
        if (create && !root.contains(KEY)) root.put(KEY, new CompoundTag());
        return root.getCompound(KEY);
    }

    static boolean hasGear(LivingEntity wearer) { return !data(wearer,false).isEmpty(); }

    static ItemStack get(LivingEntity wearer, ArmorZone zone) {
        var tag = data(wearer,false);
        if (!tag.contains(zone.name())) return ItemStack.EMPTY;
        var stack = ItemStack.parseOptional(wearer.registryAccess(),tag.getCompound(zone.name()));
        return stack.getItem() instanceof PlateItem ? stack : ItemStack.EMPTY;
    }

    static void set(LivingEntity wearer, ArmorZone zone, ItemStack stack) {
        if (stack.isEmpty()) data(wearer,false).remove(zone.name());
        else if (stack.getItem() instanceof PlateItem) {
            var one = stack.copyWithCount(1);
            PlateItem.select(one,zone);
            data(wearer,true).put(zone.name(),one.save(wearer.registryAccess()));
        }
        PlateSync.changed(wearer);
    }

    static void transfer(Survivor from, Infected to) {
        var gear = data(from,false);
        if (!gear.isEmpty()) {
            to.getPersistentData().put(KEY,gear.copy());
            from.getPersistentData().remove(KEY);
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
        if (data(actor,false).isEmpty()) return;
        for (var zone : ArmorZone.values()) {
            var stack = get(actor,zone);
            if (stack.isEmpty()) continue;
            set(actor,zone,ItemStack.EMPTY);
            var drop = new ItemEntity(level,actor.getX(),actor.getY(),actor.getZ(),stack);
            drop.setDefaultPickUpDelay();
            event.getDrops().add(drop);
        }
    }

    static int load(LivingEntity actor) {
        if (data(actor,false).isEmpty()) return 0;
        int total=0;
        for (var zone : ArmorZone.values())
            if (get(actor,zone).getItem() instanceof PlateItem plate) total+=plate.rating.weight;
        return total;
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
                || event.getNewDamage()<=0 || data(target,false).isEmpty()) return;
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
            bullet.stoppedByPlate = !result.penetrated();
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
