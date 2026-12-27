package dev.afterfall;

import com.mojang.logging.LogUtils;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTestServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * GameTestHelper.makeMockServerPlayerInLevel logs a player in without the handshake that tells the server which mods the
 * client has. NeoForge then refuses every packet of another mod, and TaCZ sends one to each player who joins. This gives
 * the pretend connection what NeoForge provides for such tests: a client with the same mods as the server.
 *
 * <p>Only for GameTest servers and connections without a network. It changes no test and catches no error.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class MockLogin {
    private MockLogin() {}

    /** The first event of a login at which other mods send packets, so this has to come before them. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void joining(OnDatapackSyncEvent event) {
        var player = event.getPlayer();
        if (player == null || !(player.server instanceof GameTestServer)) return;
        var connection = player.connection.getConnection();
        if (!(connection.channel() instanceof EmbeddedChannel)) return;
        NetworkRegistry.configureMockConnection(connection);
        LogUtils.getLogger().info("AF5 mock login configured for {}", player.getGameProfile().getName());
    }
}
