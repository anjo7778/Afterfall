package dev.afterfall;

import mod.pbj.item.GunItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;

/** Jelly hitscan reports playerAttack, which is also used for melee. Scope
 * these rules to the actual gun damage call, never to the attacker's hand. */
public final class BulletImpact {
    private BulletImpact(){}
    private static final TagKey<Item> STANDARD=tag("headshot_ammo");
    private static final TagKey<Item> PIERCING=tag("helmet_headshot_ammo");
    private static TagKey<Item> tag(String path){
        return TagKey.create(Registries.ITEM,ResourceLocation.fromNamespaceAndPath("afterfall",path));
    }
    private record Hit(Entity victim,DamageSource source,boolean lethal){}
    private static final ThreadLocal<Hit> CURRENT=new ThreadLocal<>();

    static boolean lethal(Entity victim,Vec3 point,GunItem gun){
        if(victim.getType()!=EntityType.ZOMBIE || !(victim instanceof LivingEntity living)
                || victim.getTags().contains("afterfall.special"))return false;
        // Use the collision point, including the reduced height of baby zombies.
        double tolerance=.25*living.getScale();
        if(Math.abs(point.y-living.getEyeY())>tolerance)return false;
        boolean helmet=!living.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        // Jelly's magazine stores a count. For multi-ammo packs take the
        // weakest supported physical round, ignoring creative refills.
        boolean found=false;
        for(var ammo:gun.getCompatibleAmmo()){
            if(ammo.getName().equals("ammocreative"))continue;
            var stack=ammo.getDefaultInstance();
            if(!stack.is(PIERCING) && (helmet || !stack.is(STANDARD)))return false;
            found=true;
        }
        return found;
    }

    public static boolean apply(Entity target,DamageSource source,float damage,Vec3 point,GunItem gun,
                                java.util.function.DoublePredicate hurt){
        if(target.level().isClientSide || damage<=0)return hurt.test(damage);
        var previous=CURRENT.get();
        boolean lethal=lethal(target,point,gun);
        CURRENT.set(new Hit(target,source,lethal));
        try{
            // A lethal hit must also pass the vanilla recent-damage comparison.
            float amount=lethal?Math.max(damage,((LivingEntity)target).getMaxHealth()+64):damage;
            boolean hit=hurt.test(amount);
            if(hit && lethal && !target.isAlive() && Boolean.getBoolean("afterfall.rangeDebug"))
                System.out.println("[headshot] "+gun.getName()+" #"+target.getId());
            return hit;
        }finally{
            if(previous==null)CURRENT.remove();else CURRENT.set(previous);
        }
    }

    static void damage(LivingDamageEvent.Pre event){
        var hit=CURRENT.get();
        if(hit!=null && hit.lethal && event.getEntity()==hit.victim && event.getSource()==hit.source
                && event.getNewDamage()>0)event.setNewDamage(event.getEntity().getHealth());
    }

    static void knockback(LivingKnockBackEvent event){
        var hit=CURRENT.get();
        if(hit!=null && hit.victim==event.getEntity())event.setCanceled(true);
    }
}
