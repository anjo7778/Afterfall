package dev.afterfall.cityprobe;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.afterfall.AfterfallConfig;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Hosted registration control. Never change the result for an entity in the world. */
@Mixin(Zombie.class)
abstract class SunControlMixin {
    @ModifyReturnValue(method = "isSunSensitive", at = @At("RETURN"), require = 1)
    private boolean cityProbe$override(boolean original) {
        Zombie subject = (Zombie) (Object) this;
        if (subject.isAddedToLevel() || !subject.getTags().contains("afterfall.ci.unspawned")) return original;
        return original && !AfterfallConfig.ALPHA1_OUTBREAK.get();
    }
}
