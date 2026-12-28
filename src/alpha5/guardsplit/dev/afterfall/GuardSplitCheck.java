package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardHandover.Answer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * What a split save leaves of one handover, and whether HandoverLog can settle it. The owner and the guard are saved right
 * before and right after a real handover, with Minecraft's own save data. Each case then loads one of the two for each side.
 *
 * <p>Nothing crashes and no save file is changed. Only for a hosted runner. It creates its own world in a new folder and uses no
 * keys or mouse. GuardHandover is used as it is, its refusals and interruptions belong to GuardHandoverCheck.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardSplitCheck {
    private static final String WORLD = "guard-split-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Ticks for one stage, of calm after each case, and for the whole check on the client. */
    private static final int PATIENCE = 1200, CALM = 20, CLIENT = 20 * 60 * 8;

    private enum Stage { TITLE, GENERATING, ARMED, CASES, PASSED, CLOSED }

    /** Which sides the save has with the handover, what that leaves, and what has to become of it. */
    private enum Case {
        NEITHER(false, false, 1, 1, Settlement.REPLAY, 1, 1),
        OWNER_ONLY(true, false, 0, 2, Settlement.REPLAY, 1, 1),
        GUARD_ONLY(false, true, 2, 0, Settlement.REPLAY, 1, 1),
        BOTH(true, true, 1, 1, Settlement.RETIRE, 1, 1),
        /** The owner's save is older still, the gun was in another slot. Nobody may guess, so nothing moves. */
        OWNER_MOVED(false, true, 2, 0, Settlement.HOLD, 2, 0);

        final boolean owner, guard;
        final int guns, swords, gunsAfter, swordsAfter;
        final Settlement decision;

        Case(boolean owner, boolean guard, int guns, int swords, Settlement decision, int gunsAfter, int swordsAfter) {
            this.owner = owner;
            this.guard = guard;
            this.guns = guns;
            this.swords = swords;
            this.decision = decision;
            this.gunsAfter = gunsAfter;
            this.swordsAfter = swordsAfter;
        }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;

    // Client thread
    private static int clientTicks;

    // Server thread
    private static int waited, loaded, next;
    private static Case current;
    private static Responder guard;
    private static BlockPos depot;
    private static ItemStack gun;
    private static CompoundTag ownerBefore, guardBefore, ownerAfter, guardAfter;

    private GuardSplitCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) create(mc, title);
        if (stage == Stage.PASSED) {
            stage = Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF5 split PASS world saved and closed");
            mc.stop();
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.GENERATING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        try {
            tick(event.getServer());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void tick(MinecraftServer server) throws IOException {
        var now = stage;
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.PASSED) >= 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (now == Stage.GENERATING) {
            if (player.tickCount >= 100) build(player);
            return;
        }
        require(++waited < PATIENCE, "stuck");
        if (now == Stage.ARMED) {
            if (!guard.onGround()) return;
            // TaCZ may have added its own data to a gun in a player's hand.
            gun = player.getMainHandItem().copy();
            var folder = server.getWorldPath(LevelResource.ROOT);
            unrecorded(player, folder.resolve("afterfall-handover-blocked"));
            handOver(player, folder.resolve("afterfall-handover-test.log"));
            stage = Stage.CASES;
        } else {
            if (current != null) {
                counts(player, current.gunsAfter, current.swordsAfter);
                if (current.gunsAfter == 1) serving();
                if (waited < CALM) return;
            }
            if (next == Case.values().length) {
                stage = Stage.PASSED;
                return;
            }
            current = Case.values()[next++];
            split(player, server.getWorldPath(LevelResource.ROOT).resolve("afterfall-handover-test.log"));
        }
        waited = 0;
    }

    private static void build(ServerPlayer player) {
        var level = player.serverLevel();
        require(GuardRecovery.local(player) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                "not the owner of a closed survival world");
        var home = player.blockPosition();
        var bell = home.east(5);
        depot = home.west(3);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());

        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        gun = GunItemBuilder.create().setId(GUN).setAmmoCount(data.getAmmoAmount()).setAmmoInBarrel(true).build().copy();
        gun.set(DataComponents.CUSTOM_NAME, Component.literal("Owner's gun"));
        loaded = rounds(gun);
        require(loaded == data.getAmmoAmount() + 1, "not a full gun, " + loaded);
        player.setItemInHand(InteractionHand.MAIN_HAND, gun.copy());

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(home.east(2).getBottomCenter());
        guard.station(bell);
        require(level.addFreshEntity(guard) && guard.onDuty() && guard.getMainHandItem().is(Items.IRON_SWORD), "no soldier on duty");
        GuardHandover.offer(guard, player.getUUID());
        stage = Stage.ARMED;
    }

    /** A handover that cannot be written down must not happen. A file in place of the log's folder makes writing fail. */
    private static void unrecorded(ServerPlayer player, Path blocked) throws IOException {
        Files.createFile(blocked);
        var before = guard.getPersistentData().copy();
        var log = new HandoverLog(blocked.resolve("test.log"));
        try {
            log.handOver(player, guard, depot);
            require(false, "handed over without a record");
        } catch (UncheckedIOException expected) {
            LogUtils.getLogger().info("AF5 split handover without a record undone");
        }
        counts(player, 1, 1);
        require(ItemStack.matches(player.getMainHandItem(), gun) && guard.getMainHandItem().is(Items.IRON_SWORD)
                && guard.getPersistentData().equals(before) && log.size() == 0, "a handover without a record was not undone");
    }

    private static void handOver(ServerPlayer player, Path path) throws IOException {
        ownerBefore = save(player);
        guardBefore = save(guard);
        var answer = new HandoverLog(path).handOver(player, guard, depot);
        require(answer == Answer.DONE, "not handed over, " + answer);
        ownerAfter = save(player);
        guardAfter = save(guard);
        counts(player, 1, 1);
    }

    private static void split(ServerPlayer player, Path path) throws IOException {
        guard.discard();
        load(player, current.owner ? ownerAfter : ownerBefore);
        if (current == Case.OWNER_MOVED) {
            var inventory = player.getInventory();
            inventory.setItem(20, inventory.removeItemNoUpdate(inventory.selected));
        }

        // As after a restart: the log comes from its file, and the owner is there before the guard.
        var log = new HandoverLog(path);
        require(log.size() == 1, log.size() + " records");
        var alone = save(player).getList("Inventory", Tag.TAG_COMPOUND);
        require(log.recover(player, null) == Settlement.HOLD
                && save(player).getList("Inventory", Tag.TAG_COMPOUND).equals(alone), "did not wait for the guard");

        var level = player.serverLevel();
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.load((current.guard ? guardAfter : guardBefore).copy());
        require(level.addFreshEntity(guard), "the guard did not come back");
        require(GuardHandover.offered(guard) != current.guard, "wrong offer");
        var found = counts(player, current.guns, current.swords);

        var decision = log.recover(player, guard);
        require(decision == current.decision, "expected " + current.decision + " but got " + decision);
        var left = counts(player, current.gunsAfter, current.swordsAfter);
        // A second start must not do it again.
        var again = new HandoverLog(path).recover(player, guard);
        require(again == (decision == Settlement.HOLD ? Settlement.HOLD : Settlement.RETIRE), "settled twice, " + again);
        counts(player, current.gunsAfter, current.swordsAfter);
        if (current.gunsAfter == 1) {
            serving();
            require(ItemStack.matches(guard.getMainHandItem(), gun) && player.getMainHandItem().is(Items.IRON_SWORD),
                    "another gun than before, or the owner has no sword");
        }
        LogUtils.getLogger().info("AF5 split {} {} -> {} {}", current, found, decision, left);
    }

    /** Exactly what a completed handover leaves behind. */
    private static void serving() {
        long goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).count();
        var data = guard.getPersistentData();
        require(goals == 1 && guard.isAlive() && guard.onDuty()
                && guard.getMainHandItem().getHoverName().getString().equals("Owner's gun")
                && guard.getOffhandItem().isEmpty() && !GuardHandover.offered(guard)
                && BlockPos.of(data.getCompound(GuardGoal.GUARD).getLong("depot")).equals(depot), "the guard does not serve with the gun");
        require(save(guard).getList("HandDropChances", Tag.TAG_FLOAT).getFloat(0) > 1, "the gun would not drop on death");
    }

    private static String counts(ServerPlayer player, int guns, int swords) {
        var all = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) all.add(player.getInventory().getItem(slot));
        all.add(player.containerMenu.getCarried());
        all.addAll(List.of(guard.getMainHandItem(), guard.getOffhandItem()));
        for (var item : player.serverLevel().getEntitiesOfClass(ItemEntity.class, new AABB(depot).inflate(32))) all.add(item.getItem());
        var found = all.stream().filter(stack -> stack.getItem() instanceof AbstractGunItem).toList();
        int blades = all.stream().filter(stack -> stack.is(Items.IRON_SWORD)).mapToInt(ItemStack::getCount).sum();
        int rounds = found.stream().mapToInt(GuardSplitCheck::rounds).sum();
        var text = "guns=" + found.size() + " swords=" + blades + " rounds=" + rounds;
        require(found.size() == guns && blades == swords && rounds == guns * loaded, text + ", expected " + guns + " and " + swords);
        return text;
    }

    /** What Minecraft writes for the owner into level.dat, and for the guard into its chunk's entity file. */
    private static CompoundTag save(Entity side) {
        return side.saveWithoutId(new CompoundTag()).copy();
    }

    /** As when joining. A new player object would start without saved data, so the old data has to go first. */
    private static void load(ServerPlayer player, CompoundTag saved) {
        var data = player.getPersistentData();
        for (var key : List.copyOf(data.getAllKeys())) data.remove(key);
        player.load(saved.copy());
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 split at " + stage + " " + current + " after " + waited + ": " + reason);
    }
}
