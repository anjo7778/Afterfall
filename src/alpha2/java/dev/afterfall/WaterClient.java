package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class WaterClient {
    private static final int PASS = Integer.getInteger("afterfall.waterPass", 0);
    private static boolean verified;

    private WaterClient() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (event.getMessage().getString().equals("AF_WATER verified " + PASS)) verified = true;
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (PASS == 0 || !verified) return;
        var client = Minecraft.getInstance();
        if (client.level == null || client.isLocalServer()) throw new IllegalStateException("Expected remote world");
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
