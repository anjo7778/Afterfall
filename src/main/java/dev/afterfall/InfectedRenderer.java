package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

final class InfectedRenderer extends ZombieRenderer {
    InfectedRenderer(EntityRendererProvider.Context context) {
        super(context);
        addLayer(new Plates(this, context.getBlockRenderDispatcher()));
    }

    @Override protected void scale(Zombie zombie, PoseStack pose, float partial) {
        var type = ((Infected) zombie).strain();
        if (type.heavy()) pose.scale(1.32F, 1.14F, 1.32F);
        if (type == Strain.CRAWLER) pose.scale(1, .42F, 1);
        if (type == Strain.STALKER || type == Strain.NIGHT_HUNTER) pose.scale(.84F, 1, .84F);
    }

    private static final class Plates extends RenderLayer<Zombie, ZombieModel<Zombie>> {
        private final BlockRenderDispatcher blocks;

        Plates(InfectedRenderer renderer, BlockRenderDispatcher blocks) {
            super(renderer);
            this.blocks = blocks;
        }

        private void piece(PoseStack pose, MultiBufferSource buffers, int light, Block block,
                           float x, float y, float z, float width, float height, float depth) {
            pose.pushPose();
            pose.translate(x, y, z);
            pose.scale(width, height, depth);
            pose.translate(-.5, -.5, -.5);
            blocks.renderSingleBlock(block.defaultBlockState(), pose, buffers, light, OverlayTexture.NO_OVERLAY);
            pose.popPose();
        }

        @Override public void render(PoseStack pose, MultiBufferSource buffers, int light, Zombie zombie,
                float swing, float amount, float partial, float age, float yaw, float pitch) {
            if (zombie.isInvisible()) return;
            var mob = (Infected) zombie;
            var type = mob.strain();
            Block bone = switch (type) {
                case THICKSKULL -> Blocks.BONE_BLOCK;
                case CRUSTBORN -> Blocks.BROWN_MUSHROOM_BLOCK;
                case OVERGROWN -> Blocks.MOSS_BLOCK;
                case ELDER -> Blocks.SCULK;
                default -> Blocks.DEEPSLATE_TILES;
            };
            pose.pushPose();
            getParentModel().head.translateAndRotate(pose);
            var helmet = mob.getItemBySlot(EquipmentSlot.HEAD);
            boolean metal = helmet.getItem() instanceof ArmorItem && helmet.isDamageableItem();
            var stage = metal ? Protection.stage(helmet.getMaxDamage() - helmet.getDamageValue(), helmet.getMaxDamage())
                    : Protection.stage(mob.shell(), type.shell);
            int parts = stage.ordinal();
            if (parts > 0) {
                Block material = metal ? Blocks.IRON_BLOCK : bone;
                if (stage == Protection.Stage.DAMAGED) material = Blocks.CRACKED_DEEPSLATE_TILES;
                if (stage == Protection.Stage.COMPROMISED) material = Blocks.CRACKED_STONE_BRICKS;
                for (int i = 0; i < parts; i++)
                    piece(pose, buffers, light, material, (i - 1) * .19F, -.49F, -.04F, .18F, .19F, .55F);
                if (metal && type == Strain.RIOT_INFECTED && parts > 1)
                    piece(pose, buffers, light, Blocks.GRAY_STAINED_GLASS, 0, -.24F, -.34F, .59F, .29F, .04F);
            }
            switch (type) {
                case LISTENER -> piece(pose, buffers, light, Blocks.SCULK, 0, -.24F, -.26F, .55F, .17F, .09F);
                case SCREAMER -> piece(pose, buffers, light, Blocks.NETHER_WART_BLOCK, 0, -.06F, -.26F, .33F, .23F, .18F);
                case NIGHT_HUNTER -> piece(pose, buffers, light, Blocks.SHROOMLIGHT, 0, -.23F, -.26F, .4F, .045F, .04F);
                case FRESH -> piece(pose, buffers, light, Blocks.RED_TERRACOTTA, .16F, -.09F, -.25F, .12F, .12F, .05F);
                default -> {}
            }
            pose.popPose();
            pose.pushPose();
            getParentModel().body.translateAndRotate(pose);
            int panels = Protection.stage(mob.plate(), type.shell).ordinal();
            for (int i = 0; i < panels; i++)
                piece(pose, buffers, light, i == 0 && panels < 3 ? Blocks.CRACKED_DEEPSLATE_TILES : bone,
                        0, .11F + .22F * i, 0, .68F - i * .04F, .21F, .46F);
            if (type == Strain.SPORE_CARRIER || type == Strain.BRUTE || type == Strain.STALKER) {
                Block growth = type == Strain.SPORE_CARRIER ? Blocks.RED_MUSHROOM_BLOCK
                        : type == Strain.BRUTE ? Blocks.GRANITE : Blocks.BLACK_WOOL;
                piece(pose, buffers, light, growth, .12F, .06F, .2F, .39F, .38F, .31F);
            }
            pose.popPose();
        }
    }
}
