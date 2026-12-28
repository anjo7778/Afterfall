package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import java.util.HashSet;
import net.minecraft.client.Minecraft;

/** Exercise the registered client model without exporting textures, captures or world data. */
final class ModelCheck implements VertexConsumer {
    private int vertices;
    private long signature = 1;

    static void run(Minecraft client) {
        var mob = Population.ZOMBIE.get().create(client.level);
        Object renderer = client.getEntityRenderDispatcher().getRenderer(mob);
        if (!(renderer instanceof InfectedRenderer infected) || !(infected.getModel() instanceof InfectedModel model))
            throw new IllegalStateException("Infected renderer missing");
        var shapes = new HashSet<Long>();
        for (var strain : Strain.values()) {
            mob.configure(strain);
            var intact = draw(model, mob, 1);
            if (!shapes.add(intact.signature)) throw new IllegalStateException("Duplicate silhouette " + strain);
            var moving = draw(model, mob, 3);
            if (moving.signature == intact.signature) throw new IllegalStateException("Frozen pose " + strain);
            if (strain.shell > 0) {
                mob.strikeHead(100, false, false, true);
                if (draw(model, mob, 1).vertices >= intact.vertices)
                    throw new IllegalStateException("Broken armor still rendered " + strain);
            }
        }
        LogUtils.getLogger().info("AF_MODELS PASS {} distinct moving meshes and shell removal", shapes.size());
    }

    private static ModelCheck draw(InfectedModel model, Infected mob, float swing) {
        var sink = new ModelCheck();
        model.setupAnim(mob, swing, .8F, 10, 0, 0);
        model.renderToBuffer(new PoseStack(), sink, 0, 0, -1);
        if (sink.vertices < 200) throw new IllegalStateException("Incomplete mesh " + mob.strain());
        return sink;
    }

    @Override public VertexConsumer addVertex(float x, float y, float z) {
        if (!Float.isFinite(x+y+z)) throw new IllegalStateException("Non-finite vertex");
        vertices++;
        signature = signature * 31 + Float.floatToIntBits(x);
        signature = signature * 31 + Float.floatToIntBits(y);
        signature = signature * 31 + Float.floatToIntBits(z);
        return this;
    }
    @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
    @Override public VertexConsumer setUv(float u, float v) { return this; }
    @Override public VertexConsumer setUv1(int u, int v) { return this; }
    @Override public VertexConsumer setUv2(int u, int v) { return this; }
    @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
}
