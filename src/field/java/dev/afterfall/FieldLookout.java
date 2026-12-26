package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Gather dirt, build a lookout and treat a controlled fall with the hospital order. */
final class FieldLookout {
    private enum Step { DIG, LEAVE, BUILD, DROP, CARE }
    private Step step = Step.DIG;
    private int dug;
    private int startY;

    boolean tick(Minecraft mc, LocalPlayer player) {
        int dirt = player.getInventory().countItem(Items.DIRT);
        if (player.tickCount % 120 == 0) {
            LogUtils.getLogger().info("AF_FIELD lookout={} dug={} dirt={} hit={} hand={}", step, dug,
                    dirt, mc.hitResult instanceof BlockHitResult b ? mc.level.getBlockState(b.getBlockPos()) : "none",
                    player.getMainHandItem());
        }
        switch (step) {
            case DIG -> {
                // A three-by-three patch on the west ridge. Mine one layer in a zigzag.
                int row = dug / 3;
                int x = row == 1 ? 36 + dug % 3 : 38 - dug % 3;
                var block = new BlockPos(x, 75, 30 + row);
                if (!mc.level.isEmptyBlock(block)) {
                    player.lookAt(EntityAnchorArgument.Anchor.EYES, block.getCenter());
                    if (mc.hitResult instanceof BlockHitResult hit && (hit.getBlockPos().equals(block)
                            || mc.level.getBlockState(hit.getBlockPos()).is(Blocks.SHORT_GRASS)
                            || mc.level.getBlockState(hit.getBlockPos()).is(Blocks.TALL_GRASS))) {
                        mc.options.keyAttack.setDown(true);
                    }
                } else if (walk(mc, player, x + 0.5, 30.5 + row) && dirt > dug) {
                    if (++dug == 9) {
                        step = Step.LEAVE;
                        LogUtils.getLogger().info("AF_FIELD mined={} at={}", dirt, player.position());
                    }
                }
            }
            case LEAVE -> {
                if (walk(mc, player, 35.5, 32.5) && player.onGround()) {
                    startY = player.getBlockY();
                    step = Step.BUILD;
                }
            }
            case BUILD -> {
                if (dirt == 0 && player.onGround()) {
                    int height = player.getBlockY() - startY;
                    if (height != 9) throw new IllegalStateException("AF_FIELD lookout height " + height);
                    LogUtils.getLogger().info("AF_FIELD built={} at={}", height, player.position());
                    player.getInventory().selected = 0;
                    step = Step.DROP;
                    break;
                }
                for (int i = 0; i < 9; i++) {
                    if (player.getInventory().getItem(i).is(Items.DIRT)) player.getInventory().selected = i;
                }
                player.setXRot(90);
                mc.options.keyJump.setDown(dirt > 0);
                mc.options.keyUse.setDown(dirt > 0);
            }
            case DROP -> {
                walk(mc, player, 35.5, 36.5);
                if (player.getHealth() < player.getMaxHealth()) {
                    LogUtils.getLogger().info("AF_FIELD fall health={}", player.getHealth());
                    step = Step.CARE;
                }
            }
            case CARE -> {
                player.setXRot(-80);
                if (player.getCooldowns().isOnCooldown(Afterfall.BANDAGE.get()) && player.getMainHandItem().isEmpty()) {
                    LogUtils.getLogger().info("AF_FIELD treated health={}", player.getHealth());
                    return true;
                }
                mc.options.keyUse.setDown(true);
            }
        }
        return false;
    }

    private static boolean walk(Minecraft mc, LocalPlayer player, double x, double z) {
        var target = new Vec3(x, player.getEyeY(), z);
        if (player.getEyePosition().distanceToSqr(target) < 0.09) return true;
        player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.horizontalCollision);
        return false;
    }
}
