package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Step;
import dev.afterfall.GuardHandover.Answer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The real owner of a real single-player world without cheats gives a real TaCZ gun to a soldier through GuardHandover. Every
 * refusal and every interruption has to leave all items and the soldier exactly as they were, a repeat has to change
 * nothing, and the gun has to survive the soldier's saving and death once.
 *
 * <p>The gun is full, so the soldier has no reason for an errand. That belongs to other checks. Only for a hosted runner. It
 * creates its own world in a new folder and uses no keys or mouse.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardHandoverCheck {
    private static final String WORLD = "guard-handover-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Ticks for one stage, of calm after the handover, and for the whole check on the client. */
    private static final int PATIENCE = 1200, CALM = 100, CLIENT = 20 * 60 * 8;

    private enum Stage { TITLE, GENERATING, ARMED, HANDED, RESTORED, DEAD, PASSED, CLOSED }

    /** Everything a refusal has to leave alone. */
    private record State(List<Tag> owner, Tag held, Tag hand, Tag other, CompoundTag data, long goals, List<GuardDepot.Entry> ledger) {}

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile boolean gunShown, swordShown;

    // Client thread
    private static int clientTicks;

    // Server thread
    private static int waited, refused, interrupted, repeated, loaded, stock;
    private static Responder guard;
    private static BlockPos depot;

    private GuardHandoverCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (stage == Stage.CLOSED) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) create(mc, title);
        if (mc.player != null) {
            // The client only knows what the server sent.
            var inventory = mc.player.getInventory();
            if (stage == Stage.ARMED && gun(mc.player.getMainHandItem())) gunShown = true;
            if (stage == Stage.HANDED && mc.player.getMainHandItem().is(Items.IRON_SWORD)
                    && count(inventory, GuardHandoverCheck::gun) == 0) swordShown = true;
        }
        if (stage == Stage.PASSED) {
            stage = Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF5 handover PASS world saved and closed");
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
        var server = event.getServer();
        var now = stage;
        if (server.isDedicatedServer() || now.compareTo(Stage.GENERATING) < 0 || now.compareTo(Stage.PASSED) >= 0
                || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (now == Stage.GENERATING) {
            if (player.tickCount >= 100) build(player);
            return;
        }
        require(++waited < PATIENCE, "stuck, client gun " + gunShown + ", client sword " + swordShown);
        conserved(player);
        switch (now) {
            case ARMED -> {
                if (!gunShown || !guard.onGround()) return;
                refusals(player);
                interruptions(player);
                handOver(player);
                next(Stage.HANDED);
            }
            case HANDED -> {
                serving(player);
                if (waited < CALM || !swordShown) return;
                restore(player);
                next(Stage.RESTORED);
            }
            case RESTORED -> {
                serving(player);
                if (waited < CALM) return;
                guard.kill();
                next(Stage.DEAD);
            }
            case DEAD -> {
                if (waited < 40) return;
                require(!guard.isAlive() && stock(player) == stock, "the guard's death changed the depot");
                LogUtils.getLogger().info("AF5 handover refused={} interrupted={} repeated={} guns=1 swords=1 rounds={} stock={}",
                        refused, interrupted, repeated, loaded, stock);
                next(Stage.PASSED);
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 handover stage={} after={}", to, waited);
        waited = 0;
        stage = to;
    }

    private static void build(ServerPlayer player) {
        var level = player.serverLevel();
        require(GuardRecovery.local(player) && !player.hasPermissions(1)
                && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "not the owner of a closed survival world without cheats");
        var home = player.blockPosition();
        var bell = home.east(5);
        depot = home.west(3);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(depot, Blocks.BARREL.defaultBlockState());

        var data = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData();
        var round = AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(1).build().copy();
        stock = round.getMaxStackSize();
        barrel(player).setItem(0, round.copyWithCount(stock));
        var gun = GunItemBuilder.create().setId(GUN).setAmmoCount(data.getAmmoAmount()).setAmmoInBarrel(true).build();
        gun.set(DataComponents.CUSTOM_NAME, Component.literal("Owner's gun"));
        loaded = rounds(gun);
        require(loaded == data.getAmmoAmount() + 1, "not a full gun, " + loaded);
        player.setItemInHand(InteractionHand.MAIN_HAND, gun);

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(home.east(2).getBottomCenter());
        // The soldier keeps the sword it gets here, as in play.
        guard.station(bell);
        require(level.addFreshEntity(guard) && guard.onDuty() && guard.getMainHandItem().is(Items.IRON_SWORD), "no soldier on duty");
        next(Stage.ARMED);
    }

    private static void refusals(ServerPlayer player) {
        var level = player.serverLevel();
        // A second person cannot join a closed world, so a pretend player stands in. It has everything but the ownership.
        var guest = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "guest"));
        guest.moveTo(player.position());
        guest.setItemInHand(InteractionHand.MAIN_HAND, player.getMainHandItem().copy());
        GuardHandover.offer(guard, guest.getUUID());
        refuse(player, guest, depot, Answer.NOT_OWNER);
        guest.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        // Recruited by somebody else. The owner of the world has no right to this soldier either.
        refuse(player, player, depot, Answer.NOT_YOURS);
        GuardHandover.withdraw(guard);
        refuse(player, player, depot, Answer.NOT_AGREED);

        GuardHandover.offer(guard, player.getUUID());
        var gun = player.getMainHandItem();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        refuse(player, player, depot, Answer.NO_GUN);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
        refuse(player, player, depot, Answer.NO_GUN);
        player.setItemInHand(InteractionHand.MAIN_HAND, gun);

        var place = guard.position();
        guard.setPos(place.add(6, 0, 0));
        refuse(player, player, depot, Answer.TOO_FAR);
        guard.setPos(place);
        guard.setTarget(EntityType.PIG.create(level));
        refuse(player, player, depot, Answer.BUSY);
        guard.setTarget(null);
        refuse(player, player, depot.above(), Answer.NO_DEPOT);
        var barrel = barrel(player);
        var name = depot.toShortString();
        var ledger = GuardGoal.ledger(barrel).save();
        GuardGoal.write(barrel, new GuardDepot(name, List.of(
                new GuardDepot.Entry(UUID.randomUUID(), new UUID(0, 0), "", 1, false, Long.MAX_VALUE))));
        refuse(player, player, depot, Answer.NO_DEPOT);
        GuardGoal.write(barrel, new GuardDepot(name, ledger));
    }

    private static void refuse(ServerPlayer player, ServerPlayer by, BlockPos pos, Answer expected) {
        var before = state(player, by);
        var answer = GuardHandover.handOver(by, guard, pos);
        require(answer == expected, "expected " + expected + " but got " + answer);
        require(state(player, by).equals(before), expected + " changed something, " + before + " became " + state(player, by));
        if (expected == Answer.ALREADY_ASSIGNED) repeated++;
        else refused++;
    }

    /** Fails after each single write in turn. */
    private static void interruptions(ServerPlayer player) {
        for (int write = 1; write <= GuardHandover.WRITES; write++) {
            var before = state(player, player);
            var left = new int[] {write};
            var failure = new IllegalStateException("interrupted");
            GuardHandover.afterWrite = () -> { if (--left[0] == 0) throw failure; };
            try {
                GuardHandover.handOver(player, guard, depot);
                require(false, "write " + write + " was not interrupted");
            } catch (IllegalStateException caught) {
                if (caught != failure) throw caught;
            } finally {
                GuardHandover.afterWrite = () -> {};
            }
            require(state(player, player).equals(before), "interruption after write " + write + " was not undone");
            interrupted++;
        }
    }

    private static void handOver(ServerPlayer player) {
        var gun = player.getMainHandItem().copy();
        var sword = guard.getMainHandItem().copy();
        var writes = new int[1];
        GuardHandover.afterWrite = () -> writes[0]++;
        Answer answer;
        try {
            answer = GuardHandover.handOver(player, guard, depot);
        } finally {
            GuardHandover.afterWrite = () -> {};
        }
        require(answer == Answer.DONE && writes[0] == GuardHandover.WRITES, "not handed over, " + answer + ", writes " + writes[0]);
        require(ItemStack.matches(guard.getMainHandItem(), gun) && ItemStack.matches(player.getMainHandItem(), sword),
                "other items than before, " + guard.getMainHandItem() + ", " + player.getMainHandItem());
        require(!GuardHandover.offered(guard), "the agreement was not used up");
        repeats(player);
    }

    private static void repeats(ServerPlayer player) {
        refuse(player, player, depot, Answer.ALREADY_ASSIGNED);
        // Even a new agreement must not take or replace anything.
        GuardHandover.offer(guard, player.getUUID());
        refuse(player, player, depot, Answer.ALREADY_ASSIGNED);
        GuardHandover.withdraw(guard);
    }

    /** The soldier as it comes back from its own save, as another object with the same identity. */
    private static void restore(ServerPlayer player) {
        var level = player.serverLevel();
        var saved = guard.saveWithoutId(new CompoundTag()).copy();
        var gun = guard.getMainHandItem().copy();
        guard.discard();
        var back = Responder.Role.SOLDIER.type.get().create(level);
        back.load(saved);
        require(level.addFreshEntity(back) && back.getUUID().equals(guard.getUUID()), "the soldier did not come back");
        guard = back;
        require(ItemStack.matches(guard.getMainHandItem(), gun), "the soldier came back with another gun");
        repeats(player);
    }

    private static void serving(ServerPlayer player) {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1 && guard.isAlive() && guard.onDuty(), "not serving, " + goals.size() + " assignments");
        require(((GuardGoal) goals.getFirst().getGoal()).duty().step() == Step.PATROL, "an errand with a full gun");
        require(BlockPos.of(guard.getPersistentData().getCompound(GuardGoal.GUARD).getLong("depot")).equals(depot), "another depot");
        require(gun(guard.getMainHandItem()) && guard.getOffhandItem().isEmpty() && stock(player) == stock, "the guard or its depot changed");
    }

    /** In every tick: one gun with all its rounds and one sword, wherever they are. */
    private static void conserved(ServerPlayer player) {
        var all = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) all.add(player.getInventory().getItem(slot));
        all.add(player.containerMenu.getCarried());
        if (guard.isAlive()) {
            all.add(guard.getMainHandItem());
            all.add(guard.getOffhandItem());
        }
        for (var item : player.serverLevel().getEntitiesOfClass(ItemEntity.class, new AABB(depot).inflate(32))) all.add(item.getItem());
        var guns = all.stream().filter(GuardHandoverCheck::gun).toList();
        require(guns.size() == 1 && rounds(guns.getFirst()) == loaded
                && guns.getFirst().getHoverName().getString().equals("Owner's gun"), "gun lost, doubled or changed, " + guns);
        long swords = all.stream().filter(stack -> stack.is(Items.IRON_SWORD)).mapToInt(ItemStack::getCount).sum();
        require(swords == 1, swords + " swords");
    }

    private static State state(ServerPlayer player, ServerPlayer by) {
        var level = player.serverLevel();
        var slots = new ArrayList<Tag>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++)
            slots.add(save(level, player.getInventory().getItem(slot)));
        return new State(slots, save(level, by.getMainHandItem()), save(level, guard.getMainHandItem()),
                save(level, guard.getOffhandItem()), guard.getPersistentData().copy(),
                guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).count(),
                GuardGoal.ledger(barrel(player)).save());
    }

    private static Tag save(ServerLevel level, ItemStack stack) {
        return stack.saveOptional(level.registryAccess());
    }

    private static BarrelBlockEntity barrel(ServerPlayer player) {
        if (player.serverLevel().getBlockEntity(depot) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 handover: no barrel");
    }

    private static int stock(ServerPlayer player) {
        return count(barrel(player), stack -> true);
    }

    private static int count(Container store, Predicate<ItemStack> matches) {
        int count = 0;
        for (int slot = 0; slot < store.getContainerSize(); slot++)
            if (matches.test(store.getItem(slot))) count += store.getItem(slot).getCount();
        return count;
    }

    private static boolean gun(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type && type.getGunId(stack).equals(GUN);
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        var type = (AbstractGunItem) stack.getItem();
        return type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 handover at " + stage + " after " + waited + ": " + reason);
    }
}
