package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.util.time.GunTime;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * "Refill all" goes on while the player fires. Both change rounds in the same inventory, so every round is counted after every step.
 * Whether it should go on at all is a question of play and not decided here.
 *
 * <p>Needs {@link GameTestPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class RefillFireCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Rounds at the start. The gun has one more in the chamber. The box fills one magazine and a part of the other. */
    private static final int LOADED = 10, STARTED = 5, BOXED = 40, LOOSE = 20;
    private static final int FIRST = 1, SECOND = 2, BOX = 10, SPARE = 12;
    /** Longer than the draw, ticks of the refill, and ticks between two pulls. */
    private static final int DRAWN = 80, REFILL = BOXED * PackActions.REFILL_TICKS, PULL = 15;

    private RefillFireCheck() {}

    @GameTest(template = "empty", timeoutTicks = 400)
    @PrefixGameTestTemplate(false)
    public static void firingDuringRefillAllLosesNoRound(GameTestHelper helper) {
        var player = player(helper);
        var gun = player.getMainHandItem();
        var operator = IGunOperator.fromLivingEntity(player);
        operator.initialData();
        operator.draw(player::getMainHandItem);
        // A player who does not pay for shots would make every count below meaningless.
        helper.assertTrue(operator.needCheckAmmo(), "the test player fires for free");
        var results = new EnumMap<ShootResult, Integer>(ShootResult.class);
        int[] fired = {0};
        Consumer<GunFirePostEvent> post = event -> { if (event.getShooter() == player) fired[0]++; };
        helper.runAfterDelay(DRAWN, () -> {
            helper.assertTrue(operator.getCacheProperty() != null, "test player has no gun properties");
            NeoForge.EVENT_BUS.addListener(GunFirePostEvent.class, post);
            PackActions.request(player, PackActions.Action.REFILL_ALL, 0);
            helper.assertTrue(PackActions.active(player), "refill refused");
        });
        for (int tick = 1; tick <= REFILL; tick++) {
            int age = tick;
            helper.runAfterDelay(DRAWN + tick, () -> {
                // Every second pull comes before the refill step of its tick, the others after it.
                boolean pull = age % PULL == 0, early = age / PULL % 2 == 0;
                if (pull && early) results.merge(pull(operator), 1, Integer::sum);
                if (pull && early) count(helper, player, gun, fired[0], (age - 1) / PackActions.REFILL_TICKS, LOOSE, "shot at " + age);
                PackActions.tick(player);
                count(helper, player, gun, fired[0], age / PackActions.REFILL_TICKS, LOOSE, "refill at " + age);
                if (pull && !early) results.merge(pull(operator), 1, Integer::sum);
                count(helper, player, gun, fired[0], age / PackActions.REFILL_TICKS, LOOSE, "end of " + age);
            });
        }
        helper.runAfterDelay(DRAWN + REFILL + PackActions.REFILL_TICKS, () -> {
            NeoForge.EVENT_BUS.unregister(post);
            LogUtils.getLogger().info("AF5 refill fire shots={} results={} magazines={}+{} box={} loose={} gun={}", fired[0], results,
                    inside(player, FIRST), inside(player, SECOND), ReserveBox.count(player.getInventory().getItem(BOX)),
                    player.getInventory().getItem(SPARE).getCount(), rounds(gun));
            helper.assertTrue(fired[0] >= 5 && results.getOrDefault(ShootResult.SUCCESS, 0) == fired[0],
                    "too few real shots, so this proves nothing: " + fired[0] + " " + results);
            helper.assertTrue(inside(player, FIRST) == 30 && inside(player, SECOND) == STARTED + BOXED - 30, "wrong magazines");
            end(player);
            helper.succeed();
        });
    }

    /** The search TaCZ uses for a reload and for guns fed from the inventory, between two steps of the refill. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void takingLooseRoundsDuringRefillAllLosesNoRound(GameTestHelper helper) {
        var player = player(helper);
        var gun = player.getMainHandItem();
        var item = (AbstractGunItem) gun.getItem();
        var handler = player.getCapability(Capabilities.ItemHandler.ENTITY);
        helper.assertTrue(handler != null, "the test player has no inventory for TaCZ");
        PackActions.request(player, PackActions.Action.REFILL_ALL, 0);
        helper.assertTrue(PackActions.active(player), "refill refused");
        int taken = 0;
        for (int age = 1; age <= REFILL; age++) {
            if (age % 7 == 0 && taken < LOOSE) {
                int now = item.findAndExtractInventoryAmmo(handler, gun, 3);
                helper.assertTrue(now == Math.min(3, LOOSE - taken), "took " + now + " after " + taken);
                taken += now;
            }
            PackActions.tick(player);
            count(helper, player, gun, 0, age / PackActions.REFILL_TICKS, LOOSE - taken, "search at " + age);
        }
        helper.assertTrue(taken == LOOSE && item.findAndExtractInventoryAmmo(handler, gun, 3) == 0, "found rounds that are not loose");
        LogUtils.getLogger().info("AF5 refill search taken={} box={}", taken, ReserveBox.count(player.getInventory().getItem(BOX)));
        end(player);
        helper.succeed();
    }

    /** Each place by itself. A sum alone would hide a round that moved to the wrong one. */
    private static void count(GameTestHelper helper, ServerPlayer player, ItemStack gun, int fired, int moved, int loose, String when) {
        var inventory = player.getInventory();
        // TaCZ compares the held stack while it fires. The refill must never put a copy in its place.
        helper.assertTrue(player.getMainHandItem() == gun, "another gun stack, " + when);
        helper.assertTrue(rounds(gun) + fired == LOADED + 1, "gun has " + rounds(gun) + " after " + fired + " shots, " + when);
        helper.assertTrue(ReserveBox.count(inventory.getItem(BOX)) == BOXED - moved, "box, " + when);
        helper.assertTrue(inside(player, FIRST) + inside(player, SECOND) == STARTED + moved, "magazines, " + when);
        helper.assertTrue(inventory.getItem(SPARE).getCount() == loose, "loose rounds, " + when);
    }

    private static ShootResult pull(IGunOperator operator) {
        // Straight up. The time is what a client in step with the server would send.
        return operator.shoot(() -> -90f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
    }

    private static int rounds(ItemStack gun) {
        var item = (AbstractGunItem) gun.getItem();
        return item.getCurrentAmmoCount(gun) + (item.hasBulletInBarrel(gun) ? 1 : 0);
    }

    private static int inside(ServerPlayer player, int slot) {
        return player.getInventory().getItem(slot).getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    /**
     * Like makeMockServerPlayerInLevel, which always counts as creative, and TaCZ does not ask such a player for rounds. MockLogin
     * recognizes the connection in the same way.
     */
    private static ServerPlayer player(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() instanceof TaczPackHost, "another host");
        // Both tests need it on, and nothing else runs in this build.
        AfterfallConfig.ALPHA5_LOGISTICS.set(true);
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "refill-fire"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation()) {
            @Override public boolean isSpectator() { return false; }

            @Override public boolean isCreative() { return false; }
        };
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(helper.absolutePos(new BlockPos(1, 2, 1)).getCenter());

        var caliber = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        var round = AmmoItemBuilder.create().setId(caliber).setCount(1).build().copy();
        helper.assertTrue(round.getMaxStackSize() >= BOXED, caliber + " stacks to " + round.getMaxStackSize());
        var box = ReserveBox.empty(0);
        ReserveBox.put(box, round.copyWithCount(BOXED));
        var started = magazine();
        started.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(round.copyWithCount(STARTED))));

        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.selected = 0;
        inventory.setItem(0, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true).setFireMode(FireMode.SEMI).build()
                .copy());
        inventory.setItem(FIRST, magazine());
        inventory.setItem(SECOND, started);
        inventory.setItem(BOX, box);
        inventory.setItem(SPARE, round.copyWithCount(LOOSE));
        count(helper, player, player.getMainHandItem(), 0, 0, LOOSE, "setup");
        return player;
    }

    private static ItemStack magazine() {
        return new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
    }

    private static void end(ServerPlayer player) {
        PackActions.stop(player, "stopped");
        player.discard();
    }
}
