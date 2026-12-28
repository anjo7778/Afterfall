package dev.afterfall.drillmixin;

import com.simibubi.create.content.kinetics.drill.DrillBlockEntity;
import dev.afterfall.LaundrySelective;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DrillBlockEntity.class, remap = false)
abstract class StationaryDrillMixin {
    @Inject(method = "onBlockBroken", at = @At("HEAD"), cancellable = true, require = 1, allow = 1, remap = false)
    private void afterfall$check(BlockState state, CallbackInfo ci) {
        var drill = (BlockEntity)(Object)this;
        boolean refused = LaundrySelective.refuse(drill, state);
        dev.afterfall.LaundryLate.observe(drill, state, refused);
        if (refused) ci.cancel();
    }
}
