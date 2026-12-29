package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/** The shared ragdoll pass draws the body. Late observers build a detached display model. */
final class RemainsRenderer extends EntityRenderer<Remains> {
    RemainsRenderer(EntityRendererProvider.Context ctx) { super(ctx); }
    @Override public ResourceLocation getTextureLocation(Remains entity) { return TextureAtlas.LOCATION_BLOCKS; }

    @Override public void render(Remains body,float yaw,float partial,PoseStack pose,MultiBufferSource buffers,int light) {
        if (body.look().hasUUID("source")) AfterfallRagdoll.track(body);
    }

    static LivingEntity mirror(Remains body) {
        var level=(ClientLevel)body.level();
        var tag=body.look();
        var id=tag.getUUID("source");
        LivingEntity actor;
        if (tag.contains(CarrionHound.KEY)) {
            var h=new CarrionHound(Population.HOUND.get(),level);
            h.coat(tag.getInt("coat"));
            h.wounds(tag.getInt(CarrionHound.KEY));
            actor=h;
        } else if (tag.contains(Pallbearer.WOUNDS_KEY)) {
            var bearer=new Pallbearer(Population.PALLBEARER.get(),level);
            bearer.wounds(tag.getInt(Pallbearer.WOUNDS_KEY));
            actor=bearer;
        } else if (tag.contains(KnellbackAnatomy.KEY)) {
            var k=new Knellback(Population.KNELLBACK.get(),level);
            k.wounds(KnellbackAnatomy.read(tag));
            actor=k;
        } else if (tag.contains("strain")) {
            var z=new Infected(Population.ZOMBIE.get(),level);
            z.restoreAppearance(tag);
            actor=z;
        } else if (tag.contains("player")) {
            actor=new RemotePlayer(level,new GameProfile(id,tag.getString("player")));
        } else {
            actor=new Survivor(Population.HUMAN.get(),level);
            if (tag.contains("name")) actor.setCustomName(Component.literal(tag.getString("name")));
        }
        actor.setUUID(id);
        actor.yBodyRot=tag.getFloat("yaw");
        actor.moveTo(body.position());
        actor.getPersistentData().putIntArray(PlateSync.VIEW,tag.getIntArray("rig"));
        for (var slot:EquipmentSlot.values()) if (tag.contains(slot.getName())) {
            var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse(tag.getString(slot.getName())));
            actor.setItemSlot(slot,new ItemStack(item));
        }
        return actor;
    }
}
