package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.Vec3;

/** Client drives the controls. Only the integrated server can accept the results. */
final class ClientFirstAid {
    private enum Step { OPEN, TRANSFER, INTERRUPT, RELEASE, RETRY, DONE }
    private final BlockPos cache;
    private final int deadline;
    private volatile Step step = Step.OPEN;
    private float injuredHealth;
    private int retryTicks;

    ClientFirstAid(ServerPlayer player, BlockPos cache) {
        this.cache = cache;
        deadline = player.tickCount + 300;
        var level = player.serverLevel();
        level.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, level.getServer());
        level.setBlockAndUpdate(cache, Blocks.CHEST.defaultBlockState());
        var chest = (ChestBlockEntity) level.getBlockEntity(cache);
        for (long seed = 1; seed <= 32; seed++) {
            chest.clearContent();
            chest.setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, seed);
            chest.unpackLootTable(player);
            if (chest.countItem(Afterfall.BANDAGE.get()) == 1) break;
        }
        // Leave a single real loot roll to collect. No server transfer or cleanup after the click.
        for (int slot = 0; slot < chest.getContainerSize(); slot++) {
            if (!chest.getItem(slot).is(Afterfall.BANDAGE.get())) chest.removeItemNoUpdate(slot);
        }
        chest.setChanged();
        require(chest.countItem(Afterfall.BANDAGE.get()) == 1 && player.getMainHandItem().isEmpty(),
                "expected one bandage in chest and empty hand");
    }

    void input(Minecraft client) {
        var player = client.player;
        if (player == null || client.gameMode == null) return;
        var use = client.options.keyUse;
        switch (step) {
            case OPEN -> {
                if (player.containerMenu instanceof ChestMenu menu) {
                    use.setDown(false);
                    for (int i = 0; i < menu.getRowCount() * 9; i++) {
                        if (!menu.getSlot(i).getItem().is(Afterfall.BANDAGE.get())) continue;
                        client.gameMode.handleInventoryMouseClick(menu.containerId, i, player.getInventory().selected,
                                ClickType.SWAP, player);
                        player.closeContainer();
                        player.setXRot(-65.0F); // Use the item in air, away from the chest.
                        step = Step.TRANSFER;
                        break;
                    }
                } else if (client.screen == null && player.level().getBlockState(cache).is(Blocks.CHEST)) {
                    player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(cache));
                    use.setDown(true);
                }
            }
            case INTERRUPT, RETRY -> use.setDown(true);
            default -> use.setDown(false);
        }
    }

    boolean check(ServerPlayer player) {
        var level = player.serverLevel();
        var item = Afterfall.BANDAGE.get();
        var hand = player.getMainHandItem();
        require(player.tickCount < deadline && player.isAlive(), "timeout or death at " + step);
        switch (step) {
            case TRANSFER -> {
                if (player.containerMenu != player.inventoryMenu || !hand.is(item)) return false;
                require(hand.getCount() == 1 && level.getBlockEntity(cache) instanceof ChestBlockEntity chest
                        && chest.isEmpty(), "chest transfer");
                bite(player);
                injuredHealth = player.getHealth();
                step = Step.INTERRUPT;
            }
            case INTERRUPT -> {
                if (player.isUsingItem() && player.getUseItemRemainingTicks() <= 30) step = Step.RELEASE;
            }
            case RELEASE -> {
                if (player.isUsingItem()) return false;
                require(Wounds.remaining(player) > 0 && player.getHealth() == injuredHealth
                        && hand.is(item) && hand.getCount() == 1 && !player.getCooldowns().isOnCooldown(item),
                        "interrupted use charged or treated the player");
                LogUtils.getLogger().info("AF_FIRST_AID chest emptied via menu, interrupted use kept bandage and wound");
                step = Step.RETRY;
            }
            case RETRY -> {
                if (player.isUsingItem()) retryTicks++;
                if (Wounds.remaining(player) > 0) return false;
                // Depending on packet arrival the first use tick can precede the first server sample.
                require(retryTicks >= 39 && hand.isEmpty() && player.getCooldowns().isOnCooldown(item)
                        && player.getHealth() == injuredHealth + 2 && Infection.remaining(player) > 0
                        && Infection.reserve(player) == 0, "completed use, observed ticks " + retryTicks);
                level.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(true, level.getServer());
                LogUtils.getLogger().info("AF_FIRST_AID retryTicks={} health={} -> {} consumed=1 cooldown=true",
                        retryTicks, injuredHealth, player.getHealth());
                step = Step.DONE;
                return true;
            }
            default -> {}
        }
        return false;
    }

    static void bite(ServerPlayer player) {
        var level = player.serverLevel();
        var zombie = EntityType.ZOMBIE.create(level);
        zombie.moveTo(player.getX(), player.getY(), player.getZ() + 1);
        zombie.setNoAi(true);
        require(level.addFreshEntity(zombie), "zombie spawn");
        Infection.grab(player, zombie, level.getGameTime());
        player.hurt(level.damageSources().mobAttack(zombie), 4);
        zombie.discard();
        require(Wounds.remaining(player) > 0 && Infection.remaining(player) > 0, "exposure");
    }

    private static void require(boolean result, String check) {
        if (!result) throw new IllegalStateException("AF_FIRST_AID failed " + check);
    }
}
