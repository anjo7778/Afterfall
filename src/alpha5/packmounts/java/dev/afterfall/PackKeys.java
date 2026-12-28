package dev.afterfall;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * New mappings on the number pad, which vanilla leaves free. No existing mapping is read, moved or shared, and all of these can be
 * changed in the ordinary controls screen.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class PackKeys {
    private static final Map<KeyMapping, PackNet.Request> KEYS = new LinkedHashMap<>();

    private PackKeys() {}

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        for (var each : KEYS.entrySet()) {
            boolean pressed = false;
            // Every waiting press, so that none is left over for later. One request is enough.
            while (each.getKey().consumeClick()) pressed = true;
            if (pressed && mc.player != null && mc.screen == null) PacketDistributor.sendToServer(each.getValue());
        }
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void register(RegisterKeyMappingsEvent event) {
            add(event, "stow", GLFW.GLFW_KEY_KP_7, PackNet.request(PackActions.Action.STOW, 0));
            add(event, "draw_1", GLFW.GLFW_KEY_KP_8, PackNet.request(PackActions.Action.DRAW, 0));
            add(event, "draw_2", GLFW.GLFW_KEY_KP_9, PackNet.request(PackActions.Action.DRAW, 1));
            add(event, "refill_held", GLFW.GLFW_KEY_KP_4, PackNet.request(PackActions.Action.REFILL_HELD, 0));
            add(event, "refill_all", GLFW.GLFW_KEY_KP_5, PackNet.request(PackActions.Action.REFILL_ALL, 0));
            add(event, "stop", GLFW.GLFW_KEY_KP_6, PackNet.request(PackActions.Action.STOP, 0));
        }

        private static void add(RegisterKeyMappingsEvent event, String name, int key, PackNet.Request request) {
            var mapping = new KeyMapping("key.afterfall.pack." + name, KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, key,
                    "key.categories.afterfall.pack");
            event.register(mapping);
            KEYS.put(mapping, request);
        }
    }
}
