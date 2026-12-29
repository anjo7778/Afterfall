package dev.afreach.mixin;

import net.minecraft.world.entity.monster.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Observer only. Call the live predicate without replacing the method or changing its result. */
@Mixin(Zombie.class)
public interface SunQuery {
    @Invoker("isSunSensitive")
    boolean invokeIsSunSensitive();
}
