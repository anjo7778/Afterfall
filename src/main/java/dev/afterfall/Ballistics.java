package dev.afterfall;

import java.util.StringJoiner;
import java.util.function.Supplier;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Fictional balance values for Afterfall's ammunition. */
final class Ballistics {
    enum Round {
        LIGHT("light",".22",6,1,false), LIGHT_AP("light_ap",".22 AP",5,3,true),
        SERVICE("service","9mm",9,2,false), SERVICE_AP("service_ap","9mm AP",8,4,true),
        RIFLE("rifle","5.56",13,4,false), RIFLE_AP("rifle_ap","5.56 AP",12,6,true);

        private static final Round[] ALL=values();
        final String id,label;
        final int damage,power;
        final boolean ap;
        Supplier<Item> item;
        Round(String id,String label,int damage,int power,boolean ap) {
            this.id=id; this.label=label; this.damage=damage; this.power=power; this.ap=ap;
        }
        static Round of(ItemStack stack) {
            for (var round:ALL) if (stack.is(round.item.get())) return round;
            return null;
        }
    }

    // A server-only impact carrier reuses projectile damage, shield checks and infected head detection.
    // It is never added to the level and cannot be recovered as an arrow.
    static final class Impact extends Arrow {
        final Round round;
        @Override public byte getPierceLevel() { return (byte)(round!=null && round.ap?1:0); }
        Impact(Player shooter,Round round,Vec3 origin,Vec3 path) {
            super(EntityType.ARROW,shooter.level());
            this.round=round;
            setOwner(shooter);
            setPos(origin);
            setDeltaMovement(path);
        }
    }

    record Result(Protection.Hit hit,boolean penetrated) {}

    static int chance(Round round,PlateItem.Rating plate,int hp) {
        if (hp<=round.power+2) return 100;
        int wear=55*(plate.durability-hp)/plate.durability;
        int gap=round.power-plate.level();
        return Math.clamp(20+gap*38+wear,2,98);
    }

    static String stops(PlateItem.Rating plate,int hp) {
        var list=new StringJoiner(", ");
        for (var round:Round.values()) if (chance(round,plate,hp)<=25) list.add(round.label);
        return list.length()==0?"None":list.toString();
    }

    static Result resolve(Round round,PlateItem.Rating rating,int hp,float damage,int roll) {
        boolean through=roll<chance(round,rating,hp);
        float fraction=through ? .86F : .38F-.0035F*rating.blunt;
        float wear=through?1.15F:1.6F;
        float blocked=Math.min(damage*(1-fraction),hp/wear);
        int spent=(int)Math.ceil(Math.max(blocked*wear,Math.min(damage,round.power+2)));
        return new Result(new Protection.Hit(damage-blocked,Math.max(0,hp-spent)),through);
    }

    private Ballistics() {}
}
