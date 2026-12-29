package dev.afterfall;

import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

// Only public appearance and remaining points travel to observers. Item components stay server-side.
record PlateSync(int id, UUID uuid, int[] slots, boolean open) implements CustomPacketPayload {
    static final ArmorZone[] ZONES=ArmorZone.values();
    static final PlateItem.Rating[] RATINGS=PlateItem.Rating.values();
    static final String VIEW="afterfall:plate_view", OPEN="afterfall:open_rig";
    private static final Type<PlateSync> TYPE=new Type<>(ResourceLocation.fromNamespaceAndPath("afterfall","plate_view"));
    private static final StreamCodec<RegistryFriendlyByteBuf,PlateSync> CODEC=StreamCodec.of((b,p)->{
        b.writeVarInt(p.id);
        b.writeUUID(p.uuid);
        b.writeVarIntArray(p.slots);
        b.writeBoolean(p.open);
    },b->new PlateSync(b.readVarInt(),b.readUUID(),b.readVarIntArray(ZONES.length),b.readBoolean()));

    @Override public Type<PlateSync> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(TYPE,CODEC,(msg,ctx)->{
            var player=ctx.player();
            var actor=player.level().getEntity(msg.id);
            if (actor==null || !actor.getUUID().equals(msg.uuid) || msg.slots.length!=ZONES.length) return;
            actor.getPersistentData().putIntArray(VIEW,msg.slots);
            if (msg.open) player.getPersistentData().putInt(OPEN,msg.id);
        });
    }

    private static final int[] NO_VIEW=new int[0];
    static int[] view(LivingEntity actor) {
        var tag=actor.getPersistentData();
        return tag.contains(VIEW)?tag.getIntArray(VIEW):NO_VIEW;
    }
    static PlateItem.Rating rating(int value) {
        int level=value>>>8;
        return level>0 && level<=RATINGS.length ? RATINGS[level-1] : null;
    }

    static PlateSync snapshot(LivingEntity actor, boolean open) {
        return new PlateSync(actor.getId(),actor.getUUID(),ArmorRig.appearance(actor),open);
    }

    static void changed(LivingEntity actor) {
        if (!(actor.level() instanceof ServerLevel level) || !actor.isAddedToLevel() || !actor.isAlive()) return;
        var viewers=level.getChunkSource().chunkMap.getPlayersWatching(actor);
        PlateSync update=null;
        if (actor instanceof ServerPlayer wearer) {
            update=snapshot(actor,false);
            send(wearer,update);
        }
        for (var viewer:viewers) {
            if (update==null) update=snapshot(actor,false);
            send(viewer,update);
        }
    }

    private static void send(ServerPlayer viewer,PlateSync update) {
        if (viewer.connection!=null && viewer.connection.hasChannel(TYPE))
            PacketDistributor.sendToPlayer(viewer,update);
    }

    static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof LivingEntity actor
                && (actor instanceof Player || actor instanceof Infected || actor instanceof Survivor)
                && ArmorRig.hasGear(actor)) send(viewer,snapshot(actor,false));
    }

    static void self(Player player) {
        if (player instanceof ServerPlayer p) send(p,snapshot(p,false));
    }

    static int open(ServerPlayer viewer,LivingEntity target) {
        send(viewer,snapshot(target,true));
        return 1;
    }
}
