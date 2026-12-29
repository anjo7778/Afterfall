package dev.afterfall;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Only server-to-client. Rescue requests use the normal interact and item-use packets. */
record RescueSync(int id,UUID uuid,int ticks,int grip) implements CustomPacketPayload {
    static final String GRIP="afterfall:client_rescuer";
    private static final Type<RescueSync> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("afterfall","rescue"));
    private static final StreamCodec<RegistryFriendlyByteBuf,RescueSync> CODEC=StreamCodec.of((b,p)->{
        b.writeVarInt(p.id);
        b.writeUUID(p.uuid);
        b.writeVarInt(p.ticks);
        b.writeVarInt(p.grip);
    },b->new RescueSync(b.readVarInt(),b.readUUID(),b.readVarInt(),b.readVarInt()));
    @Override public Type<RescueSync> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("2").playToClient(TYPE,CODEC,(msg,ctx)->{
            var actor=ctx.player().level().getEntity(msg.id);
            if (!(actor instanceof LivingEntity target) || !actor.getUUID().equals(msg.uuid)) return;
            target.getPersistentData().putInt(GRIP,msg.ticks>0?msg.grip:0);
            if (msg.ticks>0) {
                target.getPersistentData().putLong(FieldRescue.DEADLINE,target.level().getGameTime()+msg.ticks);
                FieldRescue.pose(target,true);
            } else if (FieldRescue.down(target)) {
                target.getPersistentData().remove(FieldRescue.DEADLINE);
                FieldRescue.pose(target,false);
            }
        });
    }

    static void tracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof LivingEntity actor
                && FieldRescue.down(actor)) send(viewer,actor);
    }

    static void self(Player p) {
        if (p instanceof ServerPlayer viewer) send(viewer,p);
    }

    private static void send(ServerPlayer viewer,LivingEntity actor) {
        if (viewer.connection!=null && viewer.connection.hasChannel(TYPE))
            PacketDistributor.sendToPlayer(viewer,new RescueSync(actor.getId(),actor.getUUID(),
                    Math.clamp(FieldRescue.remaining(actor),0,12000),FieldRescue.grip(actor)));
    }

    static void changed(LivingEntity actor) {
        if (!(actor.level() instanceof ServerLevel level) || !actor.isAddedToLevel()) return;
        if (actor instanceof ServerPlayer self) send(self,actor);
        for (var viewer:level.getChunkSource().chunkMap.getPlayersWatching(actor)) send(viewer,actor);
    }
}
