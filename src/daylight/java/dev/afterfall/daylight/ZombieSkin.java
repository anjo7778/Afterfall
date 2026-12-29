package dev.afterfall.daylight;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.afterfall.client.OutbreakLook;
import net.minecraft.client.renderer.entity.AbstractZombieRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractZombieRenderer.class)
abstract class ZombieSkin {
    @ModifyReturnValue(method = "getTextureLocation(Lnet/minecraft/world/entity/monster/Zombie;)Lnet/minecraft/resources/ResourceLocation;",
            at = @At("RETURN"), require = 1)
    private ResourceLocation afterfall$look(ResourceLocation original, Zombie zombie) {
        return OutbreakLook.texture(zombie, original);
    }
}
