package dev.afterfall;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.api.item.gun.FireMode;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.lwjgl.glfw.GLFW;

/**
 * The whole way in a real single-player client with TaCZ: key, server, and what the client then holds and draws. A gun goes on the
 * pack, player and guard are seen from behind, a magazine is refilled, the world is left and opened again, and the gun is taken.
 *
 * <p>Presses the mappings inside the game, not through the operating system. It shows that the guns were handed to the renderer and
 * takes a picture. Whether they look right has to be judged by a person. Only for a hosted runner, in a new world of its own.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class PackClientCheck {
    private static final String WORLD = "pack-mounts-" + UUID.randomUUID();
    private static final ResourceLocation GUN = tacz("aug"), SIGHT = tacz("sight_exp3");
    private static final int CHEST = 38, FIRST = 0, MAGAZINE = 2, BOX = 9, LOADED = 26, RESERVE = 50;
    /** Ticks for one step, of calm in each step, and for the whole check on the client. */
    private static final int PATIENCE = 1200, CALM = 40, CLIENT = 20 * 60 * 10;

    private enum Stage { TITLE, RUNNING, QUIT, CLOSING, REOPEN, CLOSED }

    private enum Phase { JOINING, STOWING, WATCHING, REFILLING, DRAWING, LAST }

    /** What the client holds and has drawn since the last look, copied on its own thread. */
    private record Seen(int slot, ItemStack hand, ItemStack pack, int playerGuns, int otherGuns) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, checked, saved, key;
    private static volatile boolean leaving, watch, pictured;
    private static volatile Seen seen;

    // Client thread
    private static int clientTicks, watched;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static Phase phase = Phase.JOINING;
    private static int waited;
    private static boolean ready, asked;
    private static UUID guardId;
    private static ItemStack gun, guardPack;
    private static List<ItemStack> before;

    private PackClientCheck() {}

    private static ResourceLocation tacz(String name) {
        return ResourceLocation.fromNamespaceAndPath("tacz", name);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED || now == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        switch (now) {
            case TITLE -> {
                if (mc.screen instanceof TitleScreen title) create(mc, title);
            }
            case RUNNING -> play(mc);
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                opening++;
                begin();
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 pack client: refused"); });
            }
            default -> { }
        }
    }

    private static void play(Minecraft mc) {
        if (mc.player == null) return;
        seen = new Seen(mc.player.getInventory().selected, mc.player.getMainHandItem().copy(),
                PackHost.current().worn(mc.player).copy(), PackLayer.playerGuns, PackLayer.otherGuns);
        if (mc.screen != null) return;
        if (key != 0) {
            // The way a pressed key takes inside the game, so the new mapping itself is part of the check.
            KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(key));
            key = 0;
        }
        if (!watch) return;
        if (watched++ == 0) {
            mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            PackLayer.playerGuns = PackLayer.otherGuns = 0;
        } else if (watched == CALM && !pictured) {
            Screenshot.grab(mc.gameDirectory, "pack-mounts-" + opening + ".png", mc.getMainRenderTarget(), message -> { });
            pictured = true;
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        begin();
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false, rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    /** No server runs yet. */
    private static void begin() {
        phase = Phase.JOINING;
        waited = watched = key = 0;
        ready = asked = watch = pictured = false;
        seen = null;
        stage = Stage.RUNNING;
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        leaving = true;
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked opening");
        if (opening == 2) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 pack client PASS world reopened once, pictures not judged");
            mc.stop();
            return;
        }
        mc.setScreen(new TitleScreen());
        // Only now, because the client keeps running while it waits for the server.
        stage = Stage.REOPEN;
    }

    // Server

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.RUNNING) return;
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        require(++waited < PATIENCE, "stuck, " + state(player));
        if (!ready) {
            ready = true;
            if (opening == 1) equip(player);
            else reopened(player);
        }
        if (waited < CALM || !agreed(player)) return;
        switch (phase) {
            case JOINING -> {
                if (opening == 1) {
                    press(GLFW.GLFW_KEY_KP_7, Phase.STOWING);
                } else {
                    watch = true;
                    next(Phase.WATCHING);
                }
            }
            case STOWING -> {
                if (!mounted(player, gun)) return;
                require(player.getMainHandItem().isEmpty(), "the gun is on the pack and in the hand");
                LogUtils.getLogger().info("AF5 pack client stowed by key, client agrees");
                watch = true;
                next(Phase.WATCHING);
            }
            case WATCHING -> {
                if (!pictured) return;
                require(seen.playerGuns > 0 && seen.otherGuns > 0, "not drawn on both backs, " + state(player));
                LogUtils.getLogger().info("AF5 pack client opening={} drawn player={} guard={}", opening, seen.playerGuns, seen.otherGuns);
                if (opening == 1) {
                    select(player, MAGAZINE);
                    next(Phase.REFILLING);
                } else {
                    press(GLFW.GLFW_KEY_KP_8, Phase.DRAWING);
                }
            }
            case REFILLING -> {
                int loaded = loaded(player), reserve = ReserveBox.count(player.getInventory().getItem(BOX));
                require(loaded + reserve == LOADED + RESERVE, "rounds lost or doubled, " + loaded + " and " + reserve);
                // Only now, because the client has to hold the magazine before the key. Exactly one press.
                if (!asked) {
                    asked = true;
                    key = GLFW.GLFW_KEY_KP_4;
                }
                if (loaded < FieldMagazine.CAPACITY || PackActions.active(player)) return;
                LogUtils.getLogger().info("AF5 pack client refilled by key magazine={} box={}", loaded, reserve);
                select(player, FIRST);
                next(Phase.LAST);
            }
            case DRAWING -> {
                if (!ItemStack.matches(player.getMainHandItem(), gun)) return;
                require(!PackMounts.loaded(pack(player)), "the gun is in the hand and on the pack");
                LogUtils.getLogger().info("AF5 pack client drawn by key after reopening, client agrees");
                next(Phase.LAST);
            }
            case LAST -> {
                before = copy(player);
                leave();
            }
        }
    }

    private static void equip(ServerPlayer player) {
        require(player.server.isSingleplayer() && !player.server.isPublished(), "not a closed single-player world");
        require(AfterfallConfig.ALPHA5_LOGISTICS.get(), "alpha5Logistics is off");
        var type = AttachmentType.valueOf("SCOPE");
        var sights = new EnumMap<AttachmentType, ResourceLocation>(AttachmentType.class);
        sights.put(type, SIGHT);
        gun = GunItemBuilder.create().setId(GUN).setAmmoCount(17).setAmmoInBarrel(true).setFireMode(FireMode.SEMI)
                .putAllVirtualAttachment(sights).build().copy();
        require(SIGHT.equals(((AbstractGunItem) gun.getItem()).getAttachmentId(gun, type)), "no sight on the gun");
        var round = AmmoItemBuilder.create().setId(TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId()).setCount(1).build();
        var inventory = player.getInventory();
        inventory.setItem(CHEST, TrialPacks.create(PackMounts.Pack.EXPEDITION));
        inventory.setItem(FIRST, gun.copy());
        var magazine = new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(round.copyWithCount(LOADED))));
        inventory.setItem(MAGAZINE, magazine);
        var box = ReserveBox.empty(0);
        for (int i = 0; i < RESERVE; i++) ReserveBox.put(box, round.copy());
        inventory.setItem(BOX, box);
        select(player, FIRST);

        // In front of the player and with its back to them.
        player.connection.teleport(player.getX(), player.getY(), player.getZ(), 0, 10);
        var guard = Responder.Role.SOLDIER.type.get().create(player.serverLevel());
        guard.moveTo(player.getX() + 1.5, player.getY(), player.getZ() + 3, 0, 0);
        guard.setYBodyRot(0);
        guard.setYHeadRot(0);
        guard.setNoAi(true);
        guardPack = TrialPacks.create(PackMounts.Pack.RANGER);
        require(PackMounts.stow(guardPack, PackMounts.Pack.RANGER, gun, PackHost.current().size(gun)), "the guard's pack took no gun");
        TrialPacks.wear(guard, guardPack.copy());
        require(player.serverLevel().addFreshEntity(guard), "no guard");
        guardId = guard.getUUID();
    }

    private static void reopened(ServerPlayer player) {
        var now = copy(player);
        for (int slot = 0; slot < now.size(); slot++) require(ItemStack.matches(before.get(slot), now.get(slot)),
                "slot " + slot + " came back as " + now.get(slot) + " " + now.get(slot).getComponentsPatch());
        LogUtils.getLogger().info("AF5 pack client reopened, every slot equal");
    }

    /** Minecraft's own packet for another hotbar slot. */
    private static void select(ServerPlayer player, int slot) {
        player.getInventory().selected = slot;
        player.connection.send(new ClientboundSetCarriedItemPacket(slot));
    }

    private static void press(int which, Phase then) {
        key = which;
        next(then);
    }

    private static void next(Phase to) {
        waited = 0;
        phase = to;
    }

    /** The client holds the same slot, the same item and the same pack. */
    private static boolean agreed(ServerPlayer player) {
        var there = seen;
        if (opening == 2 && player.serverLevel().getEntity(guardId) instanceof Responder guard)
            require(ItemStack.matches(PackHost.current().worn(guard), guardPack), "the guard's pack changed");
        return there != null && there.slot == player.getInventory().selected && ItemStack.matches(there.hand, player.getMainHandItem())
                && ItemStack.matches(there.pack, pack(player)) && player.serverLevel().getEntity(guardId) != null;
    }

    private static ItemStack pack(ServerPlayer player) {
        return player.getInventory().getItem(CHEST);
    }

    private static boolean mounted(ServerPlayer player, ItemStack gun) {
        return ItemStack.matches(PackMounts.gun(pack(player), 0), gun);
    }

    private static int loaded(ServerPlayer player) {
        return player.getInventory().getItem(MAGAZINE).getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    private static List<ItemStack> copy(ServerPlayer player) {
        var slots = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) slots.add(player.getInventory().getItem(slot).copy());
        return slots;
    }

    private static String state(ServerPlayer player) {
        return phase + ", hand " + player.getMainHandItem() + " " + player.getMainHandItem().getComponentsPatch() + ", pack "
                + pack(player).getComponentsPatch() + ", client " + seen;
    }

    /** Waits for the client to leave, so that nothing ticks between the last look and the ordinary save on leaving. */
    private static void leave() {
        checked = opening;
        stage = Stage.QUIT;
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!leaving) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then this opening was not checked.
        saved = checked;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 pack client at " + stage + " opening " + opening + ": " + reason);
    }
}
