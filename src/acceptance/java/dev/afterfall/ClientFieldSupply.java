package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;

/** Let vanilla smelt the charcoal and handle both ingredient consumption and recipe output. */
final class ClientFieldSupply {
    private enum Step { SMELTING, OPEN, GRID, RESULT, FINISHED }
    private static final List<Item> INGREDIENTS = List.of(Items.PAPER, Items.SUGAR, Items.CHARCOAL);
    private final BlockPos furnace;
    private volatile Step step = Step.SMELTING;
    private int deadline;

    ClientFieldSupply(ServerPlayer player) {
        var level = player.serverLevel();
        furnace = player.blockPosition().offset(-2, 0, 2);
        level.setBlockAndUpdate(furnace, Blocks.FURNACE.defaultBlockState());
        var kiln = (FurnaceBlockEntity) level.getBlockEntity(furnace);
        kiln.setItem(0, new ItemStack(Items.OAK_LOG));
        kiln.setItem(1, new ItemStack(Items.OAK_PLANKS));
        kiln.setChanged();
    }

    void start(ServerPlayer player) {
        var level = player.serverLevel();
        var kiln = (FurnaceBlockEntity) level.getBlockEntity(furnace);
        require(kiln.getItem(0).isEmpty() && kiln.getItem(2).is(Items.CHARCOAL)
                && kiln.getItem(2).getCount() == 1, "charcoal did not smelt");
        for (var item : List.of(Items.PAPER, Items.SUGAR)) {
            require(level.addFreshEntity(new ItemEntity(level, player.getX(), player.getY(), player.getZ(),
                    new ItemStack(item), 0, 0, 0)), "field materials");
        }
        deadline = player.tickCount + 240;
        step = Step.OPEN;
    }

    void input(Minecraft client) {
        var player = client.player;
        if (player == null || client.gameMode == null) return;
        switch (step) {
            case OPEN -> {
                if (player.containerMenu instanceof FurnaceMenu menu) {
                    client.options.keyUse.setDown(false);
                    if (!menu.getSlot(2).getItem().is(Items.CHARCOAL)) return;
                    client.gameMode.handleInventoryMouseClick(menu.containerId, 2, 0, ClickType.QUICK_MOVE, player);
                    player.closeContainer();
                    step = Step.GRID;
                } else if (client.screen == null) {
                    player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(furnace));
                    client.options.keyUse.setDown(true);
                }
            }
            case GRID -> {
                if (client.screen != null || INGREDIENTS.stream().anyMatch(i -> player.getInventory().countItem(i) != 1)) return;
                client.setScreen(new InventoryScreen(player));
                var menu = player.inventoryMenu;
                int input = 1;
                for (var item : INGREDIENTS) {
                    // Player menu slots 9–44 are the main inventory and hotbar, 1–4 are the grid.
                    int source = 9;
                    while (source < 45 && !menu.getSlot(source).getItem().is(item)) source++;
                    require(source < 45, "missing ingredient " + item);
                    client.gameMode.handleInventoryMouseClick(menu.containerId, source, 0, ClickType.PICKUP, player);
                    client.gameMode.handleInventoryMouseClick(menu.containerId, input++, 0, ClickType.PICKUP, player);
                }
                step = Step.RESULT;
            }
            case RESULT -> {
                var menu = player.inventoryMenu;
                if (!menu.getSlot(0).getItem().is(Afterfall.SUPPRESSANT.get())) return;
                int selected = 36 + player.getInventory().selected;
                require(menu.getCarried().isEmpty() && !menu.getSlot(selected).hasItem(), "output slot occupied");
                client.gameMode.handleInventoryMouseClick(menu.containerId, 0, 0, ClickType.PICKUP, player);
                client.gameMode.handleInventoryMouseClick(menu.containerId, selected, 0, ClickType.PICKUP, player);
                player.closeContainer();
                step = Step.FINISHED;
            }
            default -> {}
        }
    }

    boolean completed(ServerPlayer player) {
        require(player.isAlive() && player.tickCount < deadline, "timeout or death at " + step);
        if (step != Step.FINISHED || !player.getMainHandItem().is(Afterfall.SUPPRESSANT.get())) return false;
        verify(player);
        LogUtils.getLogger().info("AF_CRAFT furnace empty, paper=0 sugar=0 charcoal=0 suppressant=1");
        return true;
    }

    void verify(ServerPlayer player) {
        require(player.serverLevel().getBlockEntity(furnace) instanceof FurnaceBlockEntity kiln && kiln.isEmpty(),
                "furnace restocked");
        var inventory = player.getInventory();
        require(inventory.countItem(Afterfall.SUPPRESSANT.get()) == 1
                && INGREDIENTS.stream().allMatch(i -> inventory.countItem(i) == 0)
                && player.inventoryMenu.getCarried().isEmpty(), "recipe did not consume one set");
        for (int i = 0; i <= 4; i++) require(!player.inventoryMenu.getSlot(i).hasItem(), "uncleared grid");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_CRAFT " + message);
    }
}
