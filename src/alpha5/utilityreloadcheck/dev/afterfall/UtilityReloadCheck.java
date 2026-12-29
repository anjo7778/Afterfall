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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The order DirectReloadCheck leaves open: a native reload runs, the player takes the magazine into the hand and asks for a refill. With
 * the real UtilityHost and TaCZ's own two answers behind it. A magazine is a bottle, so TaCZ cannot take it for ammunition.
 *
 * <p>Nobody ticks a GameTest player, so the check calls {@code doTick} itself. That runs TaCZ's tick and then the refill, in the order of
 * the game. TaCZ's client normally tells the server about the other item. As there is none, each case runs with and without that call.
 * Needs {@link GameTestPace}, because TaCZ counts milliseconds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class UtilityReloadCheck {
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final int GUN_SLOT = 0, HELD = 1, SPARE = 12;
    /** Rounds at the start. The gun has one more in the chamber. */
    private static final int LOADED = 10, STARTED = 3, FULL = 30, BOXED = 40, LOOSE = 40;
    /** Rounds of the refill, and ticks: for a reload to begin and get there, until the refill is allowed, for the second reload, of calm. */
    private static final int MOVED = 5, BEGIN = 200, FREE = 120, RELOAD = 250, CALM = 20;

    private static final class Host extends UtilityHost {
        /** Each test has its own player. */
        final Map<UUID, ItemStack> cartons = new HashMap<>();

        @Override int utilitySlots(ServerPlayer player) { return 1; }

        @Override ItemStack utility(ServerPlayer player, int index) { return cartons.getOrDefault(player.getUUID(), ItemStack.EMPTY); }

        @Override void utility(ServerPlayer player, int index, ItemStack stack) { cartons.put(player.getUUID(), stack); }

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

    private UtilityReloadCheck() {}

    @GameTest(template = "empty", timeoutTicks = 700)
    @PrefixGameTestTemplate(false)
    public static void whileTheGunIsFedAndTaczIsTold(GameTestHelper helper) {
        new Course(helper, "FEEDING", true).start();
    }

    @GameTest(template = "empty", timeoutTicks = 700)
    @PrefixGameTestTemplate(false)
    public static void whileTheGunIsFedAndTaczIsNotTold(GameTestHelper helper) {
        new Course(helper, "FEEDING", false).start();
    }

    @GameTest(template = "empty", timeoutTicks = 700)
    @PrefixGameTestTemplate(false)
    public static void whileTheReloadFinishesAndTaczIsTold(GameTestHelper helper) {
        new Course(helper, "FINISHING", true).start();
    }

    @GameTest(template = "empty", timeoutTicks = 700)
    @PrefixGameTestTemplate(false)
    public static void whileTheReloadFinishesAndTaczIsNotTold(GameTestHelper helper) {
        new Course(helper, "FINISHING", false).start();
    }

    private static final class Course {
        private enum Step { LOADING, ASKING, REFILLING, RETURNING }

        final GameTestHelper helper;
        final String moment;
        final boolean told;
        final ServerPlayer player;
        final IGunOperator operator;
        final int capacity;
        Step step = Step.LOADING;
        /** Ticks after the swap until the refill ran, and -1 if TaCZ never let it. */
        int freeAfter = -1;
        int waited, gap, longestGap, refused, calm;

        Course(GameTestHelper helper, String moment, boolean told) {
            this.helper = helper;
            this.moment = moment;
            this.told = told;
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
            HOST.cartons.put(player.getUUID(), carton);
            var magazine = new ItemStack(Items.GLASS_BOTTLE);
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(round.copyWithCount(STARTED))));
            var inventory = player.getInventory();
            inventory.clearContent();
            inventory.selected = GUN_SLOT;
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
                case LOADING -> {
                    if (locked && String.valueOf(operator.getSynReloadState().getStateType()).endsWith("_" + moment)) {
                        select(HELD, told);
                        next(Step.ASKING);
                        ask();
                    } else {
                        helper.assertTrue(waited < BEGIN, "fault of this check, the reload never got there, " + state());
                        if (waited % 5 == 0 && !locked) operator.reload();
                    }
                }
                case ASKING -> {
                    if (active) {
                        freeAfter = waited;
                        next(Step.REFILLING);
                    } else if (waited < FREE) {
                        ask();
                    } else {
                        // In the game TaCZ is told, so only then the player may expect the key to work.
                        helper.assertTrue(!told, "the magazine cannot be refilled any more after a reload that was broken off, " + state());
                        back();
                    }
                }
                case REFILLING -> {
                    helper.assertTrue(active, "the refill ended by itself, " + state());
                    if (inside(held()) >= STARTED + MOVED) back();
                }
                case RETURNING -> {
                    helper.assertTrue(!active && inside(held()) == before, "the refill goes on with the gun in the hand, " + state());
                    boolean full = loaded() == capacity + 1;
                    calm = full && !locked ? calm + 1 : 0;
                    if (calm > CALM) {
                        end();
                        return;
                    }
                    helper.assertTrue(waited < RELOAD, "the gun cannot be reloaded any more, " + state());
                    if (waited % 5 == 0 && !full && !locked) operator.reload();
                }
            }
        }

        /** The key, once a tick. Refused exactly as long as TaCZ is busy. */
        private void ask() {
            boolean locked = HOST.locked(player);
            PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
            helper.assertTrue(PackActions.active(player) != locked, "wrong answer to the key, " + state());
            if (locked) refused++;
        }

        private void back() {
            select(GUN_SLOT, true);
            next(Step.RETURNING);
        }

        private void select(int slot, boolean tell) {
            player.getInventory().selected = slot;
            if (tell) operator.draw(player::getMainHandItem);
        }

        private void next(Step to) {
            step = to;
            waited = 0;
        }

        /** Each side by itself. A sum over both would hide a round that moved to the wrong one. */
        private void count() {
            int boxed = ReserveBox.count(HOST.utility(player, 0));
            helper.assertTrue(boxed + inside(held()) == BOXED + STARTED, "carton and magazine have " + boxed + "+" + inside(held()) + ", " + state());
            // TaCZ's own side. As in the reload checks with a client, a third tick is too long.
            gap = loaded() + loose() == LOADED + 1 + LOOSE ? 0 : gap + 1;
            longestGap = Math.max(longestGap, gap);
            helper.assertTrue(gap < 3, "TaCZ's own rounds are " + loaded() + "+" + loose() + ", " + state());
        }

        private void end() {
            helper.assertTrue(gap == 0 && loose() == LOADED + LOOSE - capacity, "not exact at the end, " + state());
            LogUtils.getLogger().info("AF5 utility reload moment={} told={} freeAfter={} refused={} moved={} gun={} loose={} carton={} longestGap={}",
                    moment, told, freeAfter, refused, inside(held()) - STARTED, loaded(), loose(), ReserveBox.count(HOST.utility(player, 0)), longestGap);
            PackActions.stop(player, "stopped");
            HOST.cartons.remove(player.getUUID());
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
            return moment + " told=" + told + " " + step + " after " + waited + " " + operator.getSynReloadState().getStateType();
        }
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    /** As in RefillFireCheck: Minecraft's own test player always counts as creative, and TaCZ does not ask such a player for rounds. */
    private static ServerPlayer player(GameTestHelper helper) {
        var level = helper.getLevel();
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "utility-reload"), false);
        var player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation()) {
            @Override public boolean isSpectator() { return false; }

            @Override public boolean isCreative() { return false; }
        };
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(helper.absolutePos(new BlockPos(1, 2, 1)).getCenter());
        // This one is really ticked. A fall or a hit would end the refill.
        player.setNoGravity(true);
        player.setInvulnerable(true);
        return player;
    }
}
