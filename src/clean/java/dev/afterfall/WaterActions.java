package dev.afterfall;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Only client input and menu clicks. Never sets blocks, player position or item counts. */
final class WaterActions {
    final Minecraft mc;
    final LocalPlayer player;

    WaterActions(Minecraft mc) {
        this.mc = mc;
        this.player = mc.player;
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyAttack.setDown(false);
        mc.options.keyUse.setDown(false);
        mc.options.keySprint.setDown(false);
    }

    boolean walk(double x, double z) {
        var point = new Vec3(x, player.getEyeY(), z);
        if (player.getEyePosition().distanceToSqr(point) < 0.075) return true;
        look(point);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.horizontalCollision);
        return false;
    }

    void collectSalvage() {
        // A drop can bounce out of pickup range, including sideways into a cleared column.
        var drops = mc.level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(5),
                drop -> drop.getItem().is(Items.OAK_LOG) || drop.getItem().is(Items.COBBLESTONE));
        if (drops.isEmpty()) return;
        var target = drops.getFirst();
        walk(target.getX(), target.getZ());
        if (target.getY() > player.getY() + 1.5) mc.options.keyJump.setDown(true);
    }

    void collectSand() {
        // Drops can surface or drift away from the bottom of the hole.
        var drops = mc.level.getEntitiesOfClass(ItemEntity.class, player.getBoundingBox().inflate(5),
                drop -> drop.getItem().is(Items.SAND));
        if (!drops.isEmpty()) {
            var target = drops.getFirst();
            // Stand over the middle of the excavated block to reach drops trapped at its edges.
            boolean above = player.getY() > target.getY() + 0.7;
            if (above) {
                var center = target.blockPosition().getCenter();
                var dest = new Vec3(center.x, player.getEyeY(), center.z);
                look(dest);
                mc.options.keyUp.setDown(player.getEyePosition().distanceToSqr(dest) > 0.01);
            } else {
                walk(target.getX(), target.getZ());
            }
            mc.options.keyJump.setDown(player.getAirSupply() < 100 || (!above && player.horizontalCollision));
        } else {
            walk(37.65, -6.2);
            mc.options.keyJump.setDown(true);
        }
    }

    void look(Vec3 pos) {
        player.lookAt(EntityAnchorArgument.Anchor.EYES, pos);
    }

    int count(Item item) {
        return player.getInventory().countItem(item);
    }

    boolean select(Item item) {
        if (player.getMainHandItem().is(item)) return true;
        var inventory = player.getInventory();
        for (int i = 0; i < 9; i++) {
            if (inventory.getItem(i).is(item)) {
                inventory.selected = i;
                return false;
            }
        }
        if (player.containerMenu == player.inventoryMenu && player.tickCount % 5 == 0) {
            int source = find(item);
            if (source >= 0) mc.gameMode.handleInventoryMouseClick(0, source, 0, ClickType.SWAP, player);
        }
        return false;
    }

    boolean mine(BlockPos block) {
        if (mc.level.isEmptyBlock(block)) return true;
        look(block.getCenter());
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            var state = mc.level.getBlockState(hit.getBlockPos());
            if (hit.getBlockPos().equals(block) || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)) {
                mc.options.keyAttack.setDown(true);
            }
        }
        return false;
    }

    void interact(BlockPos block) {
        var shape = mc.level.getBlockState(block).getShape(mc.level, block);
        if (shape.isEmpty()) return;
        look(shape.bounds().getCenter().add(Vec3.atLowerCornerOf(block)));
        if (player.tickCount % 8 == 0 && player.pick(4.4, 1, false) instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(block)) {
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        }
    }

    boolean place(Item item, BlockPos target) {
        if (mc.level.getBlockState(target).getBlock().asItem() == item) return true;
        if (mc.level.getBlockState(target).is(Blocks.SHORT_GRASS)) {
            mine(target);
            return false;
        }
        if (select(item) && player.tickCount % 8 == 0) {
            // Aim just inside the top face so a neighboring block cannot obscure the support's center.
            look(target.getCenter().add(0, -0.501, 0));
            if (player.pick(4.4, 1, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                    && hit.getBlockPos().equals(target.below()) && hit.getDirection() == Direction.UP) {
                mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
            }
        }
        return false;
    }

    private int find(Item item) {
        var menu = player.containerMenu;
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot.container == player.getInventory() && slot.getItem().is(item)) return i;
        }
        return -1;
    }

    private void click(int slot, int button, ClickType type) {
        mc.gameMode.handleInventoryMouseClick(player.containerMenu.containerId, slot, button, type, player);
    }

    private void distribute(Item item, int... slots) {
        int source = find(item);
        if (source < 0) throw new IllegalStateException("AF_CLEAN missing " + item);
        click(source, 0, ClickType.PICKUP);
        for (int slot : slots) click(slot, 1, ClickType.PICKUP);
        if (!player.containerMenu.getCarried().isEmpty()) click(source, 0, ClickType.PICKUP);
    }

    boolean craft(BlockPos table, Item result, int goal, Item input, int... pattern) {
        if (count(result) >= goal) return true;
        if (table != null && !(player.containerMenu instanceof CraftingMenu)) {
            interact(table);
            return false;
        }
        if (player.tickCount % 6 != 0) return false;
        AbstractContainerMenu menu = player.containerMenu;
        if (menu.getSlot(0).getItem().is(result)) {
            click(0, 0, ClickType.QUICK_MOVE);
        } else if (menu.getSlot(pattern[0]).getItem().isEmpty()) {
            distribute(input, pattern);
            if (result == Items.WOODEN_PICKAXE) distribute(Items.STICK, 5, 8);
        }
        return false;
    }

    void close() {
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
    }

    boolean smelt(BlockPos kiln, Item input, Item output, int number, int fuel) {
        if (!(player.containerMenu instanceof FurnaceMenu menu)) {
            interact(kiln);
            return false;
        }
        if (player.tickCount % 5 != 0) return false;
        if (menu.getSlot(2).getItem().is(output) && menu.getSlot(2).getItem().getCount() == number) {
            click(2, 0, ClickType.QUICK_MOVE);
            close();
            return true;
        }
        if (!menu.getSlot(0).hasItem() && !menu.getSlot(2).hasItem() && find(input) >= 0) {
            for (int i = 0; i < number; i++) distribute(input, 0);
            for (int i = 0; i < fuel; i++) distribute(Items.OAK_PLANKS, 1);
        }
        return false;
    }
}
