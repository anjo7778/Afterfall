package dev.afterfall;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_readout")
public final class ReadoutCheck {
    // Keep vanilla menu handling. Only intercept the server's outgoing action-bar call.
    private static final class Reader extends ServerPlayer {
        int messages;
        String last;

        Reader(ServerLevel level) {
            super(level.getServer(), level, new GameProfile(UUID.randomUUID(), "FridgeReader"),
                    ClientInformation.createDefault());
            connection = new ServerGamePacketListenerImpl(level.getServer(), new Connection(PacketFlow.SERVERBOUND),
                    this, CommonListenerCookie.createInitial(getGameProfile(), false));
        }

        @Override
        public void displayClientMessage(Component text, boolean actionBar) {
            if (actionBar) {
                messages++;
                last = text.getString();
            }
        }
    }

    private static void interact(GameTestHelper h, BarrelBlockEntity store, String expected) {
        var level = h.getLevel();
        var player = new Reader(level);
        var pos = store.getBlockPos();
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 1.5);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.SOUTH, pos, false);
        var result = level.getBlockState(pos).useWithoutItem(level, player, hit);
        h.assertTrue(result.consumesAction() && player.containerMenu instanceof ChestMenu menu
                && menu.getContainer() == store && menu.stillValid(player)
                && menu.getSlot(0).getItem() == store.getItem(0) && player.messages == 0, "Barrel use changed");
        if (expected != null) {
            var slot = player.containerMenu.getSlot(3);
            var taken = slot.remove(1);
            h.assertTrue(taken.is(Items.BEEF) && store.getItem(3).getCount() == 3, "Menu transfer failed");
            player.closeContainer();
            h.assertTrue(player.messages == 1 && expected.equals(player.last), "Wrong close message " + player.last);
            store.setItem(3, new ItemStack(Items.BEEF, 4));
        } else {
            player.closeContainer();
            h.assertTrue(player.messages == 0, "Ordinary barrel received a fridge message");
        }
        h.assertTrue(player.containerMenu == player.inventoryMenu, "Menu remained open");
        com.mojang.logging.LogUtils.getLogger().info("AF_MENU close messages={} text={}", player.messages, player.last);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 40)
    public static void readout(GameTestHelper h) {
        var level = h.getLevel();
        var pos = h.absolutePos(BlockPos.ZERO);
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        var store = (BarrelBlockEntity) level.getBlockEntity(pos);
        h.assertTrue(FridgeReadout.summary(store) == null, "Ordinary barrel should be silent");
        h.runAtTickTime(4, () -> {
            interact(h, store, null);
            long now = level.getGameTime();
            new FridgeAging.Sensor(now, 40).save(store);
            expect(h, store, "Fridge 4.0 \u00b0C \u00b7 Cold | Empty");
            new FridgeAging.Sensor(now, 46).save(store);
            var fresh = new ItemStack(Items.BEEF, 3);
            FridgeAging.enroll(fresh, 40, now);
            store.setItem(0, fresh);
            var expired = new ItemStack(Items.BEEF, 2);
            FridgeAging.enroll(expired, 500, now);
            store.setItem(1, expired);
            var unknown = new ItemStack(Items.BEEF);
            new FridgeAging.Lot(498, new ColdStorageExposure(now - 1, now, 0, 1)).write(unknown);
            store.setItem(2, unknown);
            store.setItem(3, new ItemStack(Items.BEEF, 4));
            interact(h, store, "Fridge 4.6 \u00b0C \u00b7 Warm | 2 expired | 1 uncertain | 3 within limit | 3 untracked");
            var before = store.saveWithFullMetadata(level.registryAccess());
            for (int attempt = 0; attempt < 2; attempt++)
                expect(h, store, "Fridge 4.6 \u00b0C \u00b7 Warm | 2 expired | 1 uncertain | 3 within limit | 4 untracked");
            h.assertTrue(before.equals(store.saveWithFullMetadata(level.registryAccess())), "Readout mutated storage");
        });
        h.runAtTickTime(6, () -> {
            expect(h, store, "Last reading 4.6 \u00b0C \u00b7 Warm | 2 expired | 1 uncertain | 3 within limit | 4 untracked");
            new FridgeAging.Sensor(level.getGameTime(), 20).save(store);
            expect(h, store, "Fridge 2.0 \u00b0C \u00b7 Cold | 6 uncertain | 4 untracked");
            new FridgeAging.Sensor(level.getGameTime(), 999).save(store);
            expect(h, store, "Fridge reading unavailable");
            h.succeed();
        });
    }

    private static void expect(GameTestHelper h, BarrelBlockEntity store, String expected) {
        String actual = FridgeReadout.summary(store).getString();
        h.assertTrue(expected.equals(actual), "Unexpected readout " + actual);
        com.mojang.logging.LogUtils.getLogger().info("AF_READOUT {}", actual);
    }
}
