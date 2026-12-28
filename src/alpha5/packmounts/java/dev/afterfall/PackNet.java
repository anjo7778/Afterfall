package dev.afterfall;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** One request from client to server. It names a wish, never an item. Progress comes back as an ordinary action bar message. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class PackNet {
    record Request(int action, int mount) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(PackMounts.id("pack_request"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Request::action, ByteBufCodecs.VAR_INT, Request::mount, Request::new);

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    private PackNet() {}

    static Request request(PackActions.Action action, int mount) {
        return new Request(action.ordinal(), mount);
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("packmounts1").playToServer(Request.TYPE, Request.CODEC, (request, context) -> {
            var actions = PackActions.Action.values();
            if (context.player() instanceof ServerPlayer player && request.action >= 0 && request.action < actions.length)
                PackActions.request(player, actions[request.action], request.mount);
        });
    }
}
