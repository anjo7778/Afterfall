package dev.afterfall.drillmixin;

import java.util.function.Consumer;
import com.simibubi.create.foundation.utility.BlockHelper;
import dev.afterfall.LaundryLate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BlockHelper.class, remap = false)
abstract class DrillDropMixin {
    @Inject(method = "destroyBlockAs", cancellable = true, require = 1, allow = 1, remap = false,
            at = @At(value = "INVOKE", target = "Ljava/util/function/Consumer;accept(Ljava/lang/Object;)V", remap = false))
    private static void afterfall$drop(Level world, BlockPos pos, Player player, ItemStack tool, float chance,
            Consumer<ItemStack> drops, CallbackInfo ci) {
        if (player == null && LaundryLate.refuse(world, pos, true)) ci.cancel();
    }

    @Inject(method = "destroyBlockAs", cancellable = true, require = 1, allow = 1, remap = false,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z", remap = false))
    private static void afterfall$remove(Level world, BlockPos pos, Player player, ItemStack tool, float chance,
            Consumer<ItemStack> drops, CallbackInfo ci) {
        if (player == null && LaundryLate.refuse(world, pos, false)) ci.cancel();
    }
}
