package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.lwjgl.opengl.GL11;

/** Only count a world pass when the model layer and the game's renderer both completed for this exact object. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class DayWorld {
    private record Draw(ClientLevel level, Zombie mob, int id, ResourceLocation texture, long palette, int count) {}
    private static final HashMap<UUID, Zombie> layers = new HashMap<>();
    private static final HashMap<UUID, Zombie> finished = new HashMap<>();
    private static final ConcurrentHashMap<UUID, Draw> worldDraws = new ConcurrentHashMap<>();
    private static Draw before;

    // The runner adds one observation call at the end of the custom detail layer.
    public static void detail(Zombie z) {
        if (DayCity.WORLD_ONLY) layers.put(z.getUUID(), z);
    }

    @SubscribeEvent
    public static void post(RenderLivingEvent.Post<?, ?> event) {
        if (DayCity.WORLD_ONLY && event.getEntity() instanceof Zombie z && layers.remove(z.getUUID()) == z) {
            finished.put(z.getUUID(), z);
        }
    }

    @SubscribeEvent
    public static void world(RenderLevelStageEvent event) {
        if (!DayCity.WORLD_ONLY) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) {
            layers.clear();
            finished.clear();
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null || mc.getOverlay() != null) return;
        for (var z : finished.values()) {
            if (z.level() != mc.level || !z.isAlive() || z.isInvisible() || mc.level.getEntity(z.getId()) != z) continue;
            var key = mc.getEntityRenderDispatcher().getRenderer(z).getTextureLocation(z);
            var texture = mc.getTextureManager().getTexture(key, null);
            DayCity.check(key.getNamespace().equals("afterfall") && key.getPath().startsWith("runtime/outbreak/")
                    && texture instanceof net.minecraft.client.renderer.texture.DynamicTexture
                    && GL11.glIsTexture(texture.getId()), "world skin missing");
            var previous = worldDraws.get(z.getUUID());
            boolean same = previous != null && previous.level() == mc.level && previous.mob() == z;
            if (same && previous.count() >= 5) continue;
            long palette = DayFrame.hash(texture);
            if (same) DayCity.check(previous.texture().equals(key) && previous.palette() == palette, "unstable world skin");
            worldDraws.put(z.getUUID(), new Draw(mc.level, z, z.getId(), key, palette, same ? previous.count() + 1 : 1));
        }
        finished.clear();
    }

    static Zombie choose(ServerLevel level, Set<UUID> admitted) {
        for (var uuid : admitted) {
            var info = worldDraws.get(uuid);
            if (info == null || info.count() < 5 || !(level.getEntity(uuid) instanceof Zombie z)
                    || info.id() != z.getId() || !z.isAlive() || z.isOnFire() || z.isBaby()
                    || z.isPassenger() || !z.onGround() || !level.canSeeSky(z.blockPosition())) continue;
            before = info;
            LogUtils.getLogger().info("AF_MODEL FIRST uuid={} passes={} texture={} palette={} site={}",
                    uuid, info.count(), info.texture(), info.palette(), z.blockPosition());
            return z;
        }
        return null;
    }

    static boolean rejoined(Zombie z) {
        var info = worldDraws.get(z.getUUID());
        if (info == null || info.count() < 5 || info.level() == before.level()
                || info.mob() == before.mob() || info.id() != z.getId()) return false;
        DayCity.check(info.texture().equals(before.texture()) && info.palette() == before.palette(), "changed on disk");
        LogUtils.getLogger().info("AF_MODEL REJOIN uuid={} passes={} texture={} palette={} newWorld=true",
                z.getUUID(), info.count(), info.texture(), info.palette());
        return true;
    }
}
