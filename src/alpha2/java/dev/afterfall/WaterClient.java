package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class WaterClient {
    private static final int PASS = Integer.getInteger("afterfall.waterPass", 0);
    private static boolean requested;
    private static boolean verified;
    private static boolean drew;
    private static boolean drinking;

    private WaterClient() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (event.getMessage().getString().equals("AF_WATER verified " + PASS)) verified = true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (PASS == 0) return;
        var client = Minecraft.getInstance();
        if (client.level == null || client.player == null || client.gameMode == null) return;
        var municipal = new BlockPos(0, -59, 2);
        if (!requested && client.player.tickCount >= 40 && client.player.distanceToSqr(municipal.getCenter()) < 16
                && client.level.getBlockState(municipal).is(ShelterInlet.BLOCK.get())) {
            var hit = new BlockHitResult(municipal.getCenter().add(0, 0, 0.5), Direction.SOUTH, municipal, false);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
            requested = true;
            LogUtils.getLogger().info("AF_WATER requested {}", PASS);
        }
        if (PASS == 2 && requested && !drew && client.player.getMainHandItem().is(Items.GLASS_BOTTLE)) {
            var hit = new BlockHitResult(municipal.getCenter().add(0, 0, 0.5), Direction.SOUTH, municipal, false);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
            drew = true;
        }
        if (drew && client.player.getMainHandItem().is(Items.POTION)) {
            if (!WaterRigGameTest.pureBottle(client.player.getMainHandItem())) {
                throw new IllegalStateException("Unsafe bottle on client");
            }
            client.player.setXRot(-65.0F);
            client.options.keyUse.setDown(true);
            drinking = true;
        } else if (drinking) {
            client.options.keyUse.setDown(false);
            drinking = false;
        }
        if (!verified || !requested) return;
        if (PASS == 2 && (!drew || ThirstApi.thirst(client.player) != 14 || ThirstApi.quenched(client.player) != 4
                || !client.player.getMainHandItem().is(Items.GLASS_BOTTLE))) {
            throw new IllegalStateException("Remote drink not synchronized");
        }
        if (client.isLocalServer()) throw new IllegalStateException("Expected remote world");
        var base = new BlockPos(0, -59, 0);
        String[] expected = {"afterfall:shelter_inlet", "create:mechanical_pump", "thirstwastaken2:sand_filter",
                "create:mechanical_pump", "create:fluid_tank"};
        for (int i = 0; i < expected.length; i++) {
            var block = client.level.getBlockState(base.above(i)).getBlock();
            if (!BuiltInRegistries.BLOCK.getKey(block).toString().equals(expected[i])) {
                throw new IllegalStateException("Wrong client block at " + i);
            }
        }
        LogUtils.getLogger().info("AF_WATER client PASS {}", PASS);
        verified = false;
        client.level.disconnect();
        client.disconnect(new TitleScreen());
        client.stop();
    }
}
