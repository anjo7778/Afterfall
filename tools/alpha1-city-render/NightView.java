package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL11;

/** Ordinary level render passes only. Publish immutable observations to the integrated server. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class NightView {
    private record Observed(ClientLevel level, Zombie object, int id, ResourceLocation texture, int passes) {}
    private static final HashMap<UUID, BlockPos> births = new HashMap<>();
    private static final HashMap<UUID, Zombie> frame = new HashMap<>();
    private static final ConcurrentHashMap<UUID, Observed> drawn = new ConcurrentHashMap<>();
    private static Observed before;

    static void born(Zombie z) {
        births.put(z.getUUID(), z.blockPosition().immutable());
    }

    static void rendered(Zombie z) {
        frame.put(z.getUUID(), z);
    }

    @SubscribeEvent
    public static void stage(RenderLevelStageEvent event) {
        if (!CitySkin.WORLD_ONLY) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_SKY) frame.clear();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null || mc.getOverlay() != null) return;
        for (var z : frame.values()) {
            if (z.level() != mc.level || !z.isAlive() || z.isInvisible() || mc.level.getEntity(z.getId()) != z) continue;
            var texture = mc.getEntityRenderDispatcher().getRenderer(z).getTextureLocation(z);
            var manager = mc.getTextureManager();
            var resident = manager.getTexture(texture, null);
            if (resident == null || !GL11.glIsTexture(resident.getId())) continue;
            CitySkin.check(resident != manager.getTexture(MissingTextureAtlasSprite.getLocation())
                    && mc.getResourceManager().getResource(texture).isPresent(), "missing world texture");
            var last = drawn.get(z.getUUID());
            int count = last != null && last.level() == mc.level && last.object() == z
                    && last.texture().equals(texture) ? last.passes() + 1 : 1;
            drawn.put(z.getUUID(), new Observed(mc.level, z, z.getId(), texture, count));
        }
        frame.clear();
    }

    static Zombie select(ServerLevel level) {
        for (var key : births.keySet()) {
            var record = drawn.get(key);
            if (record == null || record.passes() < 3 || !(level.getEntity(key) instanceof Zombie z)
                    || z.getId() != record.id() || !z.isAlive() || !z.onGround() || z.isPassenger()
                    || !level.canSeeSky(z.blockPosition()) || !level.hasChunkAt(z.blockPosition())) continue;
            before = record;
            LogUtils.getLogger().info("AF_WORLD FIRST uuid={} birth={} engine=true unassisted=true texture={} passes={}",
                    key, births.get(key), record.texture(), record.passes());
            return z;
        }
        return null;
    }

    static boolean returned(Zombie z) {
        var after = drawn.get(z.getUUID());
        if (after == null || after.level() == before.level() || after.object() == before.object()
                || after.passes() < 3 || after.id() != z.getId()) return false;
        CitySkin.check(after.texture().equals(before.texture()), "world texture changed");
        LogUtils.getLogger().info("AF_WORLD REJOIN uuid={} differentClientLevel=true differentEntity=true texture={} passes={}",
                z.getUUID(), after.texture(), after.passes());
        return true;
    }

    static void progress(int ticks) {
        LogUtils.getLogger().info("AF_WORLD_WAIT ticks={} outdoor={} worldDraws={}", ticks, births.size(), drawn.size());
    }
}
