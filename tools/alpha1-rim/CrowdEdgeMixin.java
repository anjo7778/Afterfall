package dev.afterfall.rimprobe;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.afterfall.CrowdEdge;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

/** Keep the original bilateral push, including the other actor's independent separation. */
@Mixin(Entity.class)
abstract class CrowdEdgeMixin {
    @WrapMethod(method = "push(Lnet/minecraft/world/entity/Entity;)V", require = 1)
    private void afterfall$crowdEdge(Entity other, Operation<Void> original) {
        var self = (Entity) (Object) this;
        if (!CrowdEdge.active(self, other)) {
            original.call(other);
            return;
        }
        var first = self.getDeltaMovement();
        var second = other.getDeltaMovement();
        original.call(other);
        CrowdEdge.filter(self, first);
        CrowdEdge.filter(other, second);
    }
}
