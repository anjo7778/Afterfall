package dev.afterfall.cityprobe;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.afterfall.CityStreet;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Only the enrolled natural spawn is a test subject. No change to placement, fire timers or damage. */
@Mixin(Zombie.class)
abstract class StreetSunMixin {
    @ModifyReturnValue(method = "isSunSensitive", at = @At("RETURN"), require = 1)
    private boolean cityProbe$subject(boolean sensitive) {
        return sensitive && !CityStreet.protect((Zombie) (Object) this);
    }
}
