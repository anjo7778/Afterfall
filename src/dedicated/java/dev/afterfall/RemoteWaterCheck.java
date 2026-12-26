package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class RemoteWaterCheck {
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);
    private static boolean holding;
    private static boolean drawn;
    private static int lastFrame;
    private static int water;
    private static int reserve;

    private RemoteWaterCheck() {}

    @SubscribeEvent
    public static void frame(RenderFrameEvent.Pre event) {
        drawn = false;
    }

    @SubscribeEvent
    public static void layer(RenderGuiLayerEvent.Post event) {
        var player = Minecraft.getInstance().player;
        if (PASS == 0 || player == null || !event.getName().toString().equals("thirstwastaken2:thirst_bar")) return;
        if (drawn) throw new IllegalStateException("AF_DEDICATED double water HUD");
        drawn = true;
        lastFrame = RemoteSurvivalCheck.elapsed();
        water = ThirstApi.thirst(player);
        reserve = ThirstApi.quenched(player);
    }

    @SubscribeEvent
    public static void input(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        var player = client.player;
        if (PASS == 0 || player == null || client.level == null) return;
        if (PASS == 1 && player.getMainHandItem().is(Items.POTION) && client.screen == null) {
            if (!holding) LogUtils.getLogger().info("AF_DEDICATED client Use at tick {}", player.tickCount);
            player.setXRot(-65.0F);
            client.options.keyUse.setDown(true);
            holding = true;
        } else if (holding) {
            client.options.keyUse.setDown(false);
            holding = false;
        }
        if (RemoteSurvivalCheck.elapsed() == 180) {
            var bag = player.getInventory();
            if (bag.countItem(Items.GLASS_BOTTLE) != 1 || !bag.getItem(9).is(Items.GLASS_BOTTLE)
                    || bag.countItem(Afterfall.BANDAGE.get()) != 1 || !player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
                throw new IllegalStateException("AF_DEDICATED client inventory mismatch " + PASS);
            }
            if (lastFrame < 160 || water != 14 || reserve != 4) {
                throw new IllegalStateException("AF_DEDICATED HUD frame " + lastFrame + " water=" + water + " reserve=" + reserve);
            }
            LogUtils.getLogger().info("AF_DEDICATED HUD PASS {} water={} reserve={} glass=1 bandage=1", PASS, water, reserve);
        }
    }
}
