package dev.afterfall.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.afterfall.AfterfallConfig;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;

/** Zombie-only palette from Afterfall's character models on the standard biped UV layout. */
public final class OutbreakLook {
    private static final int[] SKIN = {0x77736a, 0x8b8375, 0xa39781, 0x716962};
    private static final int[] COAT = {
        0x9b3e34, 0xc5a068, 0x445b74, 0x556959, 0x575f40, 0x484f5d, 0x7b7650, 0x676643,
        0x267e7e, 0xe0e2dc, 0x4986aa, 0x713e59, 0x243657, 0x364767, 0x354865, 0x425465,
        0xe36b29, 0xb72c27, 0xd0a84e, 0xe9773e, 0x6e4249, 0x31333d, 0x55525b, 0x607481,
        0x556d7c, 0x483d36, 0x57705c, 0x86522f, 0x917942, 0x723b39, 0x30616b, 0x50515d
    };
    private static final int[] HAIR = {
        0x201d23, 0x3e2921, 0x6a3b2a, 0x9c5634, 0xcfa364, 0x85766a, 0x332d30, 0xc6b5a4,
        0x252028, 0x623e31, 0x36211e, 0x3c3432, 0x8b5538, 0xa7532b, 0x472826, 0x302326,
        0x4b3731, 0x493137, 0x735445, 0x9b7955
    };
    private static final int[] DENIM = {0x31333d, 0x383b40, 0x464b51, 0x323846};
    private static final ResourceLocation[] KEYS = new ResourceLocation[128];
    static {
        for (int i = 0; i < KEYS.length; i++) KEYS[i] = ResourceLocation.fromNamespaceAndPath(
                "afterfall", "runtime/outbreak/" + i);
    }

    private OutbreakLook() {}
    record Style(int slot, int hair, int cut) {}

    private static final java.util.LinkedHashMap<java.util.UUID, Style> LOOKS = new java.util.LinkedHashMap<>();

    static Style style(Zombie zombie) {
        var key = zombie.getUUID();
        var cached = LOOKS.get(key);
        if (cached != null) return cached;
        if (LOOKS.size() >= 96) LOOKS.pollFirstEntry();
        int id = 12 + Math.floorMod(key.hashCode(), 1 << 20);
        var rng = new Random(934871L * id + 181L);
        rng.nextBoolean(); // Body build in the original wardrobe.
        int tone = rng.nextInt(16) % 4;
        int job = rng.nextInt(12);
        int role = job < 9 ? switch (job % 4) {
            case 0 -> 0;
            case 1 -> 5;
            case 2 -> 6;
            default -> 7;
        } : 1 + rng.nextInt(4);
        int outfit = 4 * role + rng.nextInt(4);
        int cut = rng.nextInt(40);
        var style = new Style(tone * 32 + outfit, HAIR[rng.nextInt(HAIR.length)], cut);
        LOOKS.put(key, style);
        return style;
    }

    static boolean active(Zombie zombie) {
        var mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        return zombie.getType() == EntityType.ZOMBIE && !zombie.isBaby() && !zombie.isInvisible()
                && server != null && !server.isPublished() && mc.level == zombie.level()
                && zombie.level().dimension() == net.minecraft.world.level.Level.OVERWORLD
                && AfterfallConfig.ALPHA1_OUTBREAK.get();
    }

    public static ResourceLocation texture(Zombie mob, ResourceLocation fallback) {
        if (!active(mob)) return fallback;
        var style = style(mob);
        return resolve(style) ? KEYS[style.slot()] : fallback;
    }

    static ResourceLocation key(Style style) {
        return KEYS[style.slot()];
    }

    // A resource reload may evict a generated texture. A cached key alone does not prove residency.
    static boolean resolve(Style style) {
        var manager = Minecraft.getInstance().getTextureManager();
        var key = key(style);
        if (manager.getTexture(key, null) instanceof DynamicTexture d && d.getPixels() != null
                && d.getPixels().getWidth() == 64 && d.getPixels().getHeight() == 64) return true;
        var texture = new DynamicTexture(paint(style.slot()));
        manager.register(key, texture);
        return manager.getTexture(key, null) == texture;
    }

    private static int shade(int rgb, int percent) {
        return (rgb >> 16) * percent / 100 << 16 | (rgb >> 8 & 255) * percent / 100 << 8
                | (rgb & 255) * percent / 100;
    }

    private static void fill(NativeImage image, int x, int y, int w, int h, int rgb) {
        int abgr = 0xff000000 | (rgb & 255) << 16 | rgb & 0xff00 | rgb >> 16;
        for (int j = y; j < y + h; j++) for (int i = x; i < x + w; i++) image.setPixelRGBA(i, j, abgr);
    }

    private static NativeImage paint(int slot) {
        var image = new NativeImage(64, 64, true);
        int tone = slot / 32, skin = SKIN[tone], coat = shade(COAT[slot % 32], 73), pants = DENIM[tone];
        int seam = shade(coat, 63);
        fill(image, 0, 0, 32, 16, skin);
        fill(image, 0, 0, 32, 3, 0x392f30);
        fill(image, 0, 8, 32, 1, 0x392f30);
        for (int x : new int[]{9, 13}) {
            fill(image, x, 10, 2, 2, 0x514343);
            fill(image, x, 11, 2, 1, 0xb6b2a6);
            fill(image, x, 12, 1, 1, 0x59444a);
        }
        fill(image, 11, 13, 2, 2, 0x301e22);
        fill(image, 11, 13, 1, 1, 0xc6b39b);
        fill(image, 14, 14, 1, 2, 0x652421);
        fill(image, 0, 16, 64, 16, coat);
        fill(image, 0, 16, 16, 16, pants);
        fill(image, 0, 29, 16, 3, 0x29262a);
        fill(image, 16, 29, 24, 2, 0x302b2a);
        fill(image, 23, 29, 2, 1, 0xad9e87);
        fill(image, 23, 20, 1, 9, seam);
        for (int x : new int[]{20, 25}) {
            fill(image, x, 25, 3, 3, seam);
            fill(image, x, 25, 3, 1, coat);
        }
        fill(image, 40, 27, 16, 5, skin);
        fill(image, 40, 26, 16, 1, seam);
        var stain = new Random(7919L * slot);
        for (int i = 0; i < 10; i++) fill(image, 20 + stain.nextInt(5), 21 + stain.nextInt(6),
                1, 1, i % 3 == 0 ? 0x67342e : 0x4e2828);
        // Lower half is a neutral swatch for the coloured 3D detail layer.
        fill(image, 0, 32, 64, 32, 0xffffff);
        return image;
    }
}
