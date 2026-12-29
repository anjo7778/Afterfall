package dev.afterfall.daylight;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.afterfall.DaylightCycle;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Zombie.class)
abstract class SunSensitivity {
    @ModifyReturnValue(method = "isSunSensitive", at = @At("RETURN"), require = 1)
    private boolean afterfall$daylight(boolean original) {
        Zombie mob = (Zombie) (Object) this;
        if (original && (mob.getType() == EntityType.ZOMBIE || mob.getType() == EntityType.ZOMBIE_VILLAGER)
                && mob.level() instanceof ServerLevel world && DaylightCycle.enabled(world)) return false;
        return original;
    }
}
