package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Minecraft's own respawn next to the real TaCZ, with all four patches: during a refill, by death during a refill, and during a native
 * reload. The new player has to be free of whatever ran before, refill with key 4, and reload a gun as usual. ReplacedPlayerCheck shows the
 * same without TaCZ, UtilityReloadCheck a broken-off reload without a respawn.
 *
 * <p>A magazine is a bottle, so TaCZ cannot take it for ammunition. The utility slot is the first slot of the ender chest, which Minecraft
 * hands over itself. Nobody ticks a GameTest player, so the check calls {@code doTick}. There is no client, so the check calls
 * {@code draw} where TaCZ's client is expected to have the server do it. Needs {@link GameTestPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class OwnerRespawnCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int GUN_SLOT = 0, HELD = 1, SPARE = 12;
    /** Rounds at the start. The gun has one more in the chamber. */
    private static final int LOADED = 10, STARTED = 3, FULL = 30, BOXED = 40, LOOSE = 40;
    /** Rounds refilled by the old and by the new player. */
    private static final int BEFORE = 2, MOVED = 5;
    /** Ticks: to get to the respawn, until the key works, for the reload at the end, of calm. */
    private static final int BEGIN = 200, FREE = 120, RELOAD = 250, CALM = 20;

    private enum Way { REFILL, DEATH, RELOAD }

    private static final class Host extends UtilityHost {
        @Override int utilitySlots(ServerPlayer player) { return 1; }

        @Override ItemStack utility(ServerPlayer player, int index) { return player.getEnderChestInventory().getItem(index); }

        @Override void utility(ServerPlayer player, int index, ItemStack stack) { player.getEnderChestInventory().setItem(index, stack); }

        /** The body of TaczPackHost.busy, which a private host needs as well. */
        @Override
        boolean weaponBusy(ServerPlayer player) {
            var operator = IGunOperator.fromLivingEntity(player);
            return operator.getSynReloadState().getStateType().isReloading() || operator.getSynIsBolting();
        }

        @Override boolean manualLoading(ServerPlayer player) { return false; }

        @Override public void sync(ServerPlayer player) {}

        @Override public boolean round(ItemStack stack) { return stack.getItem() instanceof IAmmo; }

        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            int inside = inside(magazine);
            if (inside >= FULL || loose.isEmpty()) return;
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(loose.copyWithCount(inside + 1))));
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

    private OwnerRespawnCheck() {}

    /** Everything is kept, as after the End. The old player does not tick again, so its refill is really left behind. */
    @GameTest(template = "empty", timeoutTicks = 800)
    @PrefixGameTestTemplate(false)
    public static void duringARefill(GameTestHelper helper) {
        new Course(helper, Way.REFILL).start();
    }

    /** Killed, with keepInventory on, so that the same magazine is there to go on with. */
    @GameTest(template = "empty", timeoutTicks = 800)
    @PrefixGameTestTemplate(false)
    public static void byDeathDuringARefill(GameTestHelper helper) {
        new Course(helper, Way.DEATH).start();
    }

    /** While TaCZ feeds the gun. Neither the reload nor its lock may stay with the new player. */
    @GameTest(template = "empty", timeoutTicks = 800)
    @PrefixGameTestTemplate(false)
    public static void duringANativeReload(GameTestHelper helper) {
        new Course(helper, Way.RELOAD).start();
    }

    private static final class Course {
        private enum Step { BEFORE, ASKING, REFILLING, RETURNING }

        final GameTestHelper helper;
        final Way way;
        final int capacity;
        ServerPlayer player, old;
        IGunOperator operator;
        Step step = Step.BEFORE;
        /** Magazine at the respawn, ticks until the key worked. */
        int atRespawn, freeAfter;
        int waited, gap, longestGap, calm;
        boolean lockedAfter, late;

        Course(GameTestHelper helper, Way way) {
            this.helper = helper;
            this.way = way;
            helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
            helper.assertTrue(PackHost.current() == HOST, "another host");
            // Every test needs it on, and nothing else runs in this build.
            AfterfallConfig.ALPHA5_LOGISTICS.set(true);
            var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
            capacity = data.getAmmoAmount();
            helper.assertTrue(capacity > LOADED && capacity - LOADED <= LOOSE, "the gun does not suit this check, " + capacity);
            player = player(helper);
            var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
            helper.assertTrue(round.getMaxStackSize() >= Math.max(BOXED, LOOSE), "rounds stack to " + round.getMaxStackSize());
            var carton = ReserveBox.empty(0);
            helper.assertTrue(ReserveBox.put(carton, round.copyWithCount(BOXED)) == BOXED, "the carton did not take the rounds");
            player.getEnderChestInventory().setItem(0, carton);
            var magazine = new ItemStack(Items.GLASS_BOTTLE);
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(round.copyWithCount(STARTED))));
            var inventory = player.getInventory();
            inventory.clearContent();
            inventory.selected = way == Way.RELOAD ? GUN_SLOT : HELD;
            inventory.setItem(GUN_SLOT, GunItemBuilder.create().setId(GUN).setAmmoCount(LOADED).setAmmoInBarrel(true)
                    .setFireMode(FireMode.SEMI).build().copy());
            inventory.setItem(HELD, magazine);
            inventory.setItem(SPARE, round.copyWithCount(LOOSE));
            operator = IGunOperator.fromLivingEntity(player);
        }

        void start() {
            operator.initialData();
            operator.draw(player::getMainHandItem);
            helper.assertTrue(operator.needCheckAmmo(), "the test player reloads for free");
            helper.onEachTick(this::tick);
        }

        private void tick() {
            int before = inside(held());
            player.doTick();
            waited++;
            boolean locked = HOST.locked(player), active = PackActions.active(player);
            helper.assertTrue(!locked || !active && inside(held()) == before, "a refill goes on while TaCZ is busy, " + state());
            count();
            switch (step) {
                case BEFORE -> {
                    helper.assertTrue(waited < BEGIN, "fault of this check, never ready to respawn, " + state());
                    if (way == Way.RELOAD) {
                        // Only with every round in its place, so that a round missing afterwards was lost by the respawn.
                        if (locked && gap == 0 && String.valueOf(operator.getSynReloadState().getStateType()).endsWith("_FEEDING")) respawn();
                        else if (waited % 5 == 0 && !locked) operator.reload();
                    } else if (inside(held()) == STARTED + BEFORE) {
                        respawn();
                    } else if (!active) {
                        ask();
                    }
                }
                case ASKING -> {
                    if (active) {
                        freeAfter = waited;
                        next(Step.REFILLING);
                    } else {
                        helper.assertTrue(waited < FREE, "the new player's key never works, " + state());
                        ask();
                    }
                }
                case REFILLING -> {
                    helper.assertTrue(active, "the refill ended by itself, " + state());
                    if (!late && inside(held()) > atRespawn) lateCalls();
                    if (inside(held()) >= atRespawn + MOVED) {
                        select(GUN_SLOT);
                        next(Step.RETURNING);
                    }
                }
                case RETURNING -> {
                    helper.assertTrue(!active && inside(held()) == before, "the refill goes on with the gun in the hand, " + state());
                    boolean full = loaded() == capacity + 1;
                    calm = full && !locked ? calm + 1 : 0;
                    if (calm > CALM) {
                        end();
                        return;
                    }
                    helper.assertTrue(waited < RELOAD, "the new player cannot reload the gun, " + state());
                    if (waited % 5 == 0 && !full && !locked) operator.reload();
                }
            }
        }

        private void respawn() {
            old = player;
            atRespawn = inside(held());
            helper.assertTrue(PackActions.active(old) == (way != Way.RELOAD), "fault of this check, wrong start, " + state());
            var players = old.server.getPlayerList();
            if (way == Way.DEATH) {
                var keep = helper.getLevel().getGameRules().getRule(GameRules.RULE_KEEPINVENTORY);
                boolean previous = keep.get();
                keep.set(true, old.server);
                try {
                    old.kill();
                    helper.assertTrue(!old.isAlive(), "fault of this check, still alive");
                    player = players.respawn(old, false, Entity.RemovalReason.KILLED);
                } finally {
                    keep.set(previous, old.server);
                }
            } else {
                player = players.respawn(old, true, Entity.RemovalReason.CHANGED_DIMENSION);
            }
            // The rest of what Minecraft does when a client asks for the respawn.
            player.connection.player = player;
            settle(helper, player);
            operator = IGunOperator.fromLivingEntity(player);

            helper.assertTrue(player != old && player.getUUID().equals(old.getUUID()) && old.isRemoved() && !player.isRemoved(), "not replaced");
            helper.assertTrue(player.getInventory().selected == (way == Way.RELOAD ? GUN_SLOT : HELD) && inside(held()) == atRespawn
                    && !player.isCreative() && operator.needCheckAmmo(), "fault of this check, the new player is not like the old one");
            count();
            helper.assertTrue(!PackActions.active(player) && !PackActions.active(old), "a refill was left behind");
            // A key of the old player that is handled only now.
            PackActions.request(old, PackActions.Action.REFILL_HELD, 0);
            helper.assertTrue(!PackActions.active(player) && !PackActions.active(old), "the old player's key started a refill");

            lockedAfter = HOST.locked(player);
            select(HELD);
            next(Step.ASKING);
            ask();
        }

        /** Everything that may still arrive for the old player, while the new one refills. */
        private void lateCalls() {
            late = true;
            PackActions.request(old, PackActions.Action.STOP, 0);
            helper.assertTrue(PackActions.active(player), "ended by the old player's stop key");
            PackActions.beforeExternalSwap(old, HELD);
            helper.assertTrue(PackActions.active(player), "ended by a swap of the old player");
            PackActions.tick(old);
            helper.assertTrue(PackActions.active(player), "ended by a tick of the old player");
            PackActions.left(new PlayerEvent.PlayerLoggedOutEvent(old));
            helper.assertTrue(PackActions.active(player), "ended by a logout of the old player");
        }

        /** The key, once a tick. Refused exactly as long as TaCZ is busy. */
        private void ask() {
            boolean locked = HOST.locked(player);
            PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
            helper.assertTrue(PackActions.active(player) != locked, "wrong answer to the key, " + state());
        }

        private void select(int slot) {
            player.getInventory().selected = slot;
            operator.draw(player::getMainHandItem);
        }

        private void next(Step to) {
            step = to;
            waited = 0;
        }

        /** Each side by itself. A sum over both would hide a round that moved to the wrong one. */
        private void count() {
            int boxed = ReserveBox.count(HOST.utility(player, 0));
            helper.assertTrue(boxed + inside(held()) == BOXED + STARTED, "carton and magazine have " + boxed + "+" + inside(held()) + ", " + state());
            // TaCZ's own side. As in the other reload checks, a third tick is too long.
            gap = loaded() + loose() == LOADED + 1 + LOOSE ? 0 : gap + 1;
            longestGap = Math.max(longestGap, gap);
            helper.assertTrue(gap < 3, "TaCZ's own rounds are " + loaded() + "+" + loose() + ", " + state());
        }

        private void end() {
            helper.assertTrue(late && gap == 0 && loose() == LOADED + LOOSE - capacity, "not exact at the end, " + state());
            LogUtils.getLogger().info("AF5 owner respawn way={} magazine={} carton={} gun={} loose={} lockedAfter={} freeAfter={} longestGap={}",
                    way, inside(held()), ReserveBox.count(HOST.utility(player, 0)), loaded(), loose(), lockedAfter, freeAfter, longestGap);
            PackActions.stop(player, "stopped");
            player.discard();
            helper.succeed();
        }

        private ItemStack held() {
            return player.getInventory().getItem(HELD);
        }

        private int loose() {
            return player.getInventory().getItem(SPARE).getCount();
        }

        private int loaded() {
            var gun = player.getInventory().getItem(GUN_SLOT);
            return gun.getItem() instanceof AbstractGunItem type ? type.getCurrentAmmoCount(gun) + (type.hasBulletInBarrel(gun) ? 1 : 0) : -1;
        }

        private String state() {
            return way + " " + step + " after " + waited + " " + operator.getSynReloadState().getStateType();
        }
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    /** As in UtilityReloadCheck: Minecraft's own test player always counts as creative, and TaCZ does not ask such a player for rounds. */
    private static ServerPlayer player(GameTestHelper helper) {
        var level = helper.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "owner-respawn"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        // The respawn takes this mode over.
        player.setGameMode(GameType.SURVIVAL);
        settle(helper, player);
        return player;
    }

    /** These players are really ticked. A fall or a hit would end the refill. */
    private static void settle(GameTestHelper helper, ServerPlayer player) {
        player.moveTo(helper.absolutePos(new BlockPos(1, 2, 1)).getCenter());
        player.setNoGravity(true);
        player.setInvulnerable(true);
    }
}
