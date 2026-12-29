package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/** Draw the tracked client entity via the game's inventory renderer. Never create a preview entity or save pixels. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class DayFrame {
    private record Request(String label, UUID uuid) {}
    private static volatile Request pending;
    private static volatile String completed;
    private static Zombie drawing, original;
    private static ResourceLocation firstTexture;
    private static int posts;
    private static long expected;
    private static final java.util.Set<Zombie> inWorld = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    static void request(String label, UUID uuid) {
        DayCity.check(!DayCity.WORLD_ONLY && pending == null, "overlapping previews");
        pending = new Request(label, uuid);
    }

    static boolean complete(String label) {
        return label.equals(completed);
    }

    @SubscribeEvent
    public static void rendered(RenderLivingEvent.Post<?, ?> event) {
        if (event.getEntity().getType() != EntityType.ZOMBIE) return;
        if (event.getEntity() == drawing) posts++;
        else if (drawing == null && event.getEntity() instanceof Zombie z) {
            inWorld.add(z);
        }
    }

    static long hash(net.minecraft.client.renderer.texture.AbstractTexture texture) {
        var image = ((net.minecraft.client.renderer.texture.DynamicTexture) texture).getPixels();
        DayCity.check(image != null && image.getWidth() == 64 && image.getHeight() == 64, "palette missing");
        long fingerprint = 1;
        for (int y = 0; y < 32; y++) for (int x = 0; x < 64; x++) {
            fingerprint = 31 * fingerprint + image.getPixelRGBA(x, y);
        }
        return fingerprint;
    }

    private static ByteBuffer pixels(int side) {
        var window = Minecraft.getInstance().getWindow();
        var data = BufferUtils.createByteBuffer(side * side * 4);
        GL11.glReadPixels((window.getWidth() - side) / 2, (window.getHeight() - side) / 2,
                side, side, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, data);
        return data.order(java.nio.ByteOrder.BIG_ENDIAN);
    }

    @SubscribeEvent
    public static void draw(RenderGuiEvent.Post event) {
        var request = pending;
        var mc = Minecraft.getInstance();
        if (request == null || mc.level == null || mc.getOverlay() != null || mc.screen != null) return;
        Zombie subject = null;
        for (var entity : mc.level.entitiesForRendering()) {
            if (entity.getType() == EntityType.ZOMBIE && entity.getUUID().equals(request.uuid())) {
                DayCity.check(subject == null, "duplicate tracked entity");
                subject = (Zombie) entity;
            }
        }
        if (subject == null || subject.tickCount < 2) return;
        DayCity.check(subject.isAlive() && subject.level() == mc.level && !subject.isInvisible(), "hidden entity");
        var renderer = mc.getEntityRenderDispatcher().getRenderer(subject);
        var key = renderer.getTextureLocation(subject);
        DayCity.check(key.getNamespace().equals("afterfall") && key.getPath().startsWith("runtime/outbreak/"),
                "wrong skin " + key);
        var manager = mc.getTextureManager();
        var prior = manager.getTexture(key, null);
        DayCity.check(prior instanceof net.minecraft.client.renderer.texture.DynamicTexture, "not a live texture");
        if ("FIRST".equals(request.label())) {
            // Simulate a released GPU asset. The same UUID must get back its own colour map immediately.
            expected = hash(prior);
            manager.release(key);
            DayCity.check(renderer.getTextureLocation(subject).equals(key)
                    && manager.getTexture(key, null) != prior, "stale texture cache");
        }
        var gui = event.getGuiGraphics();
        int x = gui.guiWidth() / 2, y = gui.guiHeight() / 2;
        gui.fill(x - 58, y - 58, x + 58, y + 58, 0xff142436);
        gui.flush();
        int side = (int) (100 * mc.getWindow().getGuiScale());
        var before = pixels(side);
        posts = 0;
        drawing = subject;
        try {
            InventoryScreen.renderEntityInInventory(gui, x, y + 39, 40, new Vector3f(),
                    new Quaternionf().rotationZ((float) Math.PI), null, subject);
            gui.flush();
        } finally {
            drawing = null;
        }
        var after = pixels(side);
        int changed = 0;
        var colors = new HashSet<Integer>();
        for (int p = 0; p < after.capacity(); p += 4) {
            int rgb = after.getInt(p) & 0xffffff00;
            if ((before.getInt(p) & 0xffffff00) != rgb) {
                changed++;
                if (colors.size() < 256) colors.add(rgb);
            }
        }
        var resident = manager.getTexture(key, null);
        LogUtils.getLogger().info("AF_LOOK DRAW phase={} uuid={} renderer={} texture={} palette={} posts={} pixels={} colors={} worldSeen={}",
                request.label(), request.uuid(), renderer.getClass().getSimpleName(), key, hash(resident),
                posts, changed, colors.size(), inWorld.contains(subject));
        DayCity.check(posts == 1 && changed > 120 && colors.size() >= 6 && resident != null
                && resident != manager.getTexture(MissingTextureAtlasSprite.getLocation())
                && GL11.glIsTexture(resident.getId()) && hash(resident) == expected, "missing texture, render event or silhouette");
        if ("FIRST".equals(request.label())) {
            original = subject;
            firstTexture = key;
        } else if ("REJOIN".equals(request.label())) {
            DayCity.check(subject != original && original.getUUID().equals(subject.getUUID())
                    && original.level() != subject.level() && key.equals(firstTexture), "changed texture or same client world");
        }
        pending = null;
        completed = request.label();
    }
}
