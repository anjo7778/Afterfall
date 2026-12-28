package dev.afterfall.cityprobe;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.afterfall.CityNoon;
import net.minecraft.world.entity.monster.Monster;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Isolate the daylight score in the hosted position check. Never force a spawn event result. */
@Mixin(Monster.class)
abstract class NoonScoreMixin {
    @ModifyReturnValue(method = "getWalkTargetValue", at = @At("RETURN"), require = 1)
    private float cityProbe$daylightScore(float score) {
        return CityNoon.walkScore((Monster) (Object) this, score);
    }
}
