package dev.afterfall.gridmixin;

import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import com.mrh0.createaddition.energy.InternalEnergyStorage;
import dev.afterfall.AuditAccumulatorStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ModularAccumulatorBlockEntity.class, remap = false)
abstract class AccumulatorStorageMixin {
    @Redirect(method = "createEnergyStorage", require = 1, allow = 1, remap = false,
            at = @At(value = "NEW", target = "(III)Lcom/mrh0/createaddition/energy/InternalEnergyStorage;",
                    remap = false))
    private InternalEnergyStorage afterfall$storage(int capacity, int input, int output) {
        return new AuditAccumulatorStorage((ModularAccumulatorBlockEntity)(Object)this, capacity, input, output);
    }
}
