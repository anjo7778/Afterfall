package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Work that was queued for a player and runs only after another object with the same UUID has taken its place, by Minecraft's own respawn or by
 * its own logout and login with a saved player. Runs with and without tools/replaced-player.patch. The script knows which numbers belong to
 * which source.
 *
 * <p>A magazine is a bottle and a round a piece of paper. The utility slot is the first slot of the ender chest, which Minecraft hands over
 * and saves itself. Each case runs in one server tick, so nobody ticks in between.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ReplacedPlayerCheck {
    private static final int HAND = 1, STARTED = 3, FULL = 30, BOXED = 40, ALL = STARTED + BOXED;

    private static final class Host extends UtilityHost {
        @Override int utilitySlots(ServerPlayer player) { return 1; }

        @Override ItemStack utility(ServerPlayer player, int index) { return player.getEnderChestInventory().getItem(index).copy(); }

        @Override void utility(ServerPlayer player, int index, ItemStack stack) { player.getEnderChestInventory().setItem(index, stack.copy()); }

        @Override boolean weaponBusy(ServerPlayer player) { return false; }

        @Override boolean manualLoading(ServerPlayer player) { return false; }

        @Override public void sync(ServerPlayer player) {}

        @Override public boolean round(ItemStack stack) { return stack.is(Items.PAPER); }

        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            int inside = inside(magazine);
            if (inside >= FULL || loose.isEmpty()) return;
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, inside + 1))));
            loose.shrink(1);
        }

        /** Not judged here. */
        @Override public long grams(ItemStack stack) { return 0; }
    }

    private static final Host HOST = new Host();

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(HOST));
        }
    }

    private ReplacedPlayerCheck() {}

    /** The new player refills. Then something arrives late for the old one, one tick before the next round. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aLateCallForTheOldPlayer(GameTestHelper helper) {
        enabled(helper, () -> {
            Map<String, Consumer<ServerPlayer>> calls = new LinkedHashMap<>();
            calls.put("stop key", old -> PackActions.request(old, PackActions.Action.STOP, 0));
            calls.put("external swap", old -> PackActions.beforeExternalSwap(old, HAND));
            calls.put("logout", old -> PackActions.left(new PlayerEvent.PlayerLoggedOutEvent(old)));
            calls.put("tick", PackActions::tick);
            int ended = 0;
            for (boolean login : new boolean[] {false, true}) for (var call : calls.entrySet()) {
                var what = call.getKey() + ", login=" + login;
                var old = refilling(helper);
                PackActions.stop(old, "stopped");
                var now = replaced(helper, old, login);
                try {
                    // The key itself. A removed player must not refill, neither for itself nor for the new one.
                    PackActions.request(old, PackActions.Action.REFILL_HELD, 0);
                    helper.assertTrue(!PackActions.active(now) && !PackActions.active(old), "a removed player refills, " + what);
                    run(now, 2 * PackActions.REFILL_TICKS);
                    helper.assertTrue(boxed(now) == BOXED - 1 && rounds(now) == ALL, "a late key moved rounds, " + what);

                    PackActions.request(now, PackActions.Action.REFILL_HELD, 0);
                    helper.assertTrue(PackActions.active(now), "the new player's key was refused, " + what);
                    run(now, PackActions.REFILL_TICKS - 1);
                    call.getValue().accept(old);
                    boolean goesOn = PackActions.active(now);
                    run(now, 1);
                    helper.assertTrue(rounds(now) == ALL && boxed(now) == BOXED - (goesOn ? 2 : 1), "rounds after " + what);
                    if (!goesOn) ended++;

                    // Its own stop key always works.
                    PackActions.request(now, PackActions.Action.STOP, 0);
                    helper.assertTrue(!PackActions.active(now), "the new player cannot stop, " + what);
                } finally {
                    remove(now);
                }
            }
            LogUtils.getLogger().info("AF5 replaced player: late calls ended={} of 8", ended);
        });
    }

    /** The old player is replaced in the middle of a refill, without a tick in which it would have ended. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aRefillLeftBehind(GameTestHelper helper) {
        enabled(helper, () -> {
            for (boolean login : new boolean[] {true, false}) {
                var old = refilling(helper);
                var now = replaced(helper, old, login);
                try {
                    boolean goesOn = PackActions.active(now);
                    helper.assertTrue(!login || !goesOn, "a refill outlives the logout");
                    run(now, PackActions.REFILL_TICKS);
                    helper.assertTrue(rounds(now) == ALL && boxed(now) == BOXED - (goesOn ? 2 : 1), "rounds after the change, login=" + login);
                    int before = boxed(now);
                    PackActions.request(now, PackActions.Action.REFILL_HELD, 0);
                    helper.assertTrue(PackActions.active(now), "the new player's key does not work, login=" + login);
                    run(now, PackActions.REFILL_TICKS);
                    helper.assertTrue(rounds(now) == ALL && boxed(now) == before - 1, "the new player's refill, login=" + login);
                    if (!login) LogUtils.getLogger().info("AF5 replaced player: left behind goes on={} of 1", goesOn ? 1 : 0);
                } finally {
                    remove(now);
                }
            }
        });
    }

    // Helpers

    @SuppressWarnings("removal")
    private static void enabled(GameTestHelper helper, Runnable what) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() == HOST, "another host");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        try {
            flag.set(true);
            what.run();
        } finally {
            flag.set(previous);
        }
        helper.succeed();
    }

    /** A new player whose refill has moved one round. */
    private static ServerPlayer refilling(GameTestHelper helper) {
        var player = join(helper, new GameProfile(UUID.randomUUID(), "af5-replaced"));
        player.getInventory().selected = HAND;
        var magazine = new ItemStack(Items.GLASS_BOTTLE);
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, STARTED))));
        player.getInventory().setItem(HAND, magazine);
        var box = ReserveBox.empty(0);
        if (ReserveBox.put(box, new ItemStack(Items.PAPER, BOXED)) != BOXED) throw new IllegalStateException("AF5 replaced player fixture");
        player.getEnderChestInventory().setItem(0, box);
        PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
        run(player, PackActions.REFILL_TICKS);
        helper.assertTrue(PackActions.active(player) && boxed(player) == BOXED - 1 && rounds(player) == ALL, "wrong start");
        return player;
    }

    /** Minecraft's own ways. The respawn is the one that keeps everything, as after the End. */
    private static ServerPlayer replaced(GameTestHelper helper, ServerPlayer old, boolean login) {
        var players = old.server.getPlayerList();
        ServerPlayer now;
        if (login) {
            players.remove(old);
            now = join(helper, old.getGameProfile());
        } else {
            now = players.respawn(old, true, Entity.RemovalReason.CHANGED_DIMENSION);
        }
        helper.assertTrue(now != old && now.getUUID().equals(old.getUUID()) && old.isRemoved() && !now.isRemoved(), "not replaced, login=" + login);
        helper.assertTrue(now.getInventory().selected == HAND && boxed(now) == BOXED - 1 && rounds(now) == ALL,
                "the new player did not get everything, login=" + login);
        return now;
    }

    /** Like makeMockServerPlayerInLevel, but with a given profile, so that Minecraft finds the saved player again. */
    private static ServerPlayer join(GameTestHelper helper, GameProfile profile) {
        var level = helper.getLevel();
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }

    private static void remove(ServerPlayer player) {
        PackActions.stop(player, "stopped");
        player.server.getPlayerList().remove(player);
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    private static int boxed(ServerPlayer player) {
        return ReserveBox.count(HOST.utility(player, 0));
    }

    private static int rounds(ServerPlayer player) {
        return boxed(player) + inside(player.getInventory().getItem(HAND));
    }
}
