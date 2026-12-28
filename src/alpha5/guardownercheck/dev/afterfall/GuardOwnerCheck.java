package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.GuardDuty.Saved;
import dev.afterfall.GuardDuty.Step;
import dev.afterfall.GuardRecovery.Answer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The real owner of a real single-player world without cheats settles a blocked depot through the client: opens the barrel,
 * takes the surplus, and sends the commands as chat commands. The guard then walks there, lets TaCZ reload its gun, walks
 * back and patrols.
 *
 * <p>Only for a hosted runner. It creates its own world in a new folder, uses no keys or mouse, opens nothing to a network
 * and has one guard, loaded and within reach of its depot. Only the guard's unknown receipt is made up.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardOwnerCheck {
    private static final String WORLD = "guard-owner-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final String RECOVER = "afterfall_depot_recover";
    /** Ticks for one stage, for the guard's errand and for its patrol, and for the whole check on the client. */
    private static final int PATIENCE = 400, ERRAND = 1000, CORNERS = 1200, CLIENT = 20 * 60 * 8;
    /** Client ticks before a command, so that a teleport has arrived. */
    private static final int PAUSE = 20;

    /** Stages with a command are answered in the owner's chat. */
    private enum Stage {
        TITLE, GENERATING, BLOCKED,
        UNSEEN(RECOVER, " confirm", Answer.NOT_CHECKED.text),
        OPERATOR("afterfall_depot_settle", "", "Unknown or incomplete command"),
        BARREL,
        UNREVIEWED(RECOVER, " confirm", Answer.NOT_REVIEWED.text),
        REVIEW(RECOVER, "", "with an unknown receipt: 1 in the magazine, 0 in the other hand"),
        FAR(RECOVER, " confirm", Answer.NOT_HERE.text),
        CONFIRM(RECOVER, " confirm", "serves its guards again"),
        ERRAND, PATROL, PASSED, CLOSED;

        final String command, end, answer;

        Stage() { this(null, null, null); }

        Stage(String command, String end, String answer) {
            this.command = command;
            this.end = end;
            this.answer = answer;
        }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE, answered;
    private static volatile boolean confirmed;
    private static volatile String heard = "";
    private static volatile BlockPos depot;

    // Client thread
    private static Stage seen;
    private static int clientTicks, since;
    private static boolean taken;

    // Server thread
    private static int waited, stack, needed, reloading;
    private static BlockPos bell, home;
    private static Responder guard;
    private static String caliber;
    private static final List<Step> steps = new ArrayList<>();
    private static final Set<Integer> corners = new HashSet<>();

    private GuardOwnerCheck() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (event.isOverlay()) return;
        var now = stage;
        var text = event.getMessage().getString();
        heard = text;
        // The depot is settled before its answer arrives, so the server may already be one stage further.
        if (text.contains(Stage.CONFIRM.answer)) confirmed = true;
        if (now.command != null && seen == now && since >= PAUSE && text.contains(now.answer)) answered = now;
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen + ", last message " + heard);
        if (mc.getOverlay() != null) return;
        if (now == Stage.TITLE && mc.screen instanceof TitleScreen title) {
            create(mc, title);
            return;
        }
        if (now == Stage.PASSED) {
            stage = Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF5 owner PASS world saved and closed");
            mc.stop();
            return;
        }
        var player = mc.player;
        if (player == null || mc.gameMode == null || depot == null) return;
        if (seen != now) {
            seen = now;
            since = 0;
        }
        since++;
        if (now.command != null && since == PAUSE) {
            // The same packet as a command from the chat line.
            player.connection.sendCommand(command(now));
        } else if (now == Stage.BARREL) barrel(mc, player);
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.GENERATING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        // Survival and no cheats, which is the case GuardRecovery is for.
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    private static String command(Stage from) {
        return from.command + " " + depot.getX() + " " + depot.getY() + " " + depot.getZ() + from.end;
    }

    /** Opens the barrel, takes its second stack and closes it again. */
    private static void barrel(Minecraft mc, LocalPlayer player) {
        if (player.containerMenu instanceof ChestMenu menu) {
            if (!taken) {
                if (menu.getSlot(1).getItem().isEmpty()) return;
                taken = true;
                mc.gameMode.handleInventoryMouseClick(menu.containerId, 1, 0, ClickType.QUICK_MOVE, player);
            } else if (menu.getSlot(1).getItem().isEmpty()) player.closeContainer();
            return;
        }
        if (taken || since % 10 != 0) return;
        player.lookAt(EntityAnchorArgument.Anchor.EYES, depot.getCenter());
        if (player.pick(4, 1, false) instanceof BlockHitResult hit && hit.getBlockPos().equals(depot))
            mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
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
        waited++;
        require(waited < (now == Stage.ERRAND ? ERRAND : now == Stage.PATROL ? CORNERS : PATIENCE), "stuck, " + state(player));
        balance(player);
        if (now == Stage.ERRAND || now == Stage.PATROL) {
            errand(player);
            return;
        }
        if (now == Stage.CONFIRM) {
            if (blocked(player)) return;
            require(stock(player) == stack, "settling changed the stock, " + state(player));
            steps.add(Step.PATROL);
            next(Stage.ERRAND);
            errand(player);
            return;
        }
        // Until the owner confirms, the guard may not get a single round.
        require(rounds(guard.getMainHandItem()) == 2 && guard.getOffhandItem().isEmpty(), "served while blocked, " + state(player));
        if (now == Stage.BLOCKED) {
            // The guard has asked and was refused, and its goal is running, as in the fault that Y1 found.
            if (waited < 100 || !blocked(player) || !goal().duty().saved().held()) return;
            next(Stage.UNSEEN);
            return;
        }
        require(blocked(player), "settled too early, " + state(player));
        if (now == Stage.BARREL) {
            if (player.containerMenu != player.inventoryMenu || carried(player) == 0) return;
            require(carried(player) == stack && stock(player) == stack, "surplus not taken, " + state(player));
            next(Stage.UNREVIEWED);
            return;
        }
        if (answered != now) return;
        switch (now) {
            case UNSEEN -> next(Stage.OPERATOR);
            case OPERATOR -> next(Stage.BARREL);
            case UNREVIEWED -> next(Stage.REVIEW);
            case REVIEW -> {
                // The review is valid now, and the player is the owner. So only the way the command arrives can refuse it.
                var text = command(Stage.CONFIRM);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withEntity(player), text);
                server.getCommands().performPrefixedCommand(player.createCommandSourceStack().withSuppressedOutput(), text);
                require(blocked(player), "a command that the owner did not send settled the depot");
                player.teleportTo(home.getX() + 12.5, home.getY(), home.getZ() + .5);
                next(Stage.FAR);
            }
            case FAR -> {
                require(!barrel(player).stillValid(player), "not far enough away, " + state(player));
                player.teleportTo(home.getX() + .5, home.getY(), home.getZ() + .5);
                next(Stage.CONFIRM);
            }
            default -> throw new IllegalStateException("AF5 owner: unexpected stage " + now);
        }
    }

    private static void next(Stage to) {
        LogUtils.getLogger().info("AF5 owner stage={} after={}", to, waited);
        waited = 0;
        stage = to;
    }

    private static void build(ServerPlayer player) {
        var server = player.server;
        var level = player.serverLevel();
        require(server.isSingleplayer() && !server.isPublished() && server.isSingleplayerOwner(player.getGameProfile())
                && player.connection.getConnection().isMemoryConnection() && server.getPlayerList().getPlayerCount() == 1,
                "not the owner of a closed single-player world");
        require(GuardRecovery.local(player), "GuardRecovery does not recognize the owner");
        require(!player.hasPermissions(1) && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "cheats are on");

        home = player.blockPosition();
        var barrelPos = home.west(2);
        // Far enough that the guard has to walk there and back.
        bell = barrelPos.offset(-6, 0, -6);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        level.setBlockAndUpdate(barrelPos, Blocks.BARREL.defaultBlockState());
        var barrel = (BarrelBlockEntity) level.getBlockEntity(barrelPos);
        var ammo = TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoId();
        caliber = ammo.toString();
        require(carried(player) == 0, "the owner already has such rounds");
        var round = AmmoItemBuilder.create().setId(ammo).setCount(1).build().copy();
        stack = round.getMaxStackSize();
        for (int slot = 0; slot < 2; slot++) barrel.setItem(slot, round.copyWithCount(stack));

        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(bell.south(2).getBottomCenter());
        guard.station(bell);
        guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(GUN).setAmmoCount(1).setAmmoInBarrel(true).build());
        require(level.addFreshEntity(guard) && guard.onDuty(), "no guard on duty");
        var gun = GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
        require(gun != null && gun.loaded() == 1, "TaCZ does not count this guard's rounds: " + gun);
        needed = gun.capacity() - gun.loaded();
        require(needed > 1 && needed < stack, "this gun does not suit the check: " + gun);
        // A receipt that the depot does not know, as after a crash between the two saves.
        GuardGoal.assign(guard, barrel).save(new Saved(null, UUID.randomUUID(), false));
        GuardGoal.attach(guard);
        // Last, because the client waits for it.
        depot = barrelPos;
        next(Stage.BLOCKED);
    }

    /** In every tick: barrel, owner and guard together, nothing on the ground, and still only this one guard. */
    private static void balance(ServerPlayer player) {
        int total = stock(player) + carried(player) + rounds(guard.getMainHandItem()) + guard.getOffhandItem().getCount();
        require(total == 2 * stack + 2, "rounds lost or doubled, " + total + ", " + state(player));
        var area = new AABB(bell).inflate(24);
        require(guard.isAlive() && player.serverLevel().getEntitiesOfClass(Responder.class, area).equals(List.of(guard))
                && player.serverLevel().getEntitiesOfClass(ItemEntity.class, area).isEmpty(), "guard or items, " + state(player));
    }

    private static void errand(ServerPlayer player) {
        require(!blocked(player) && !goal().duty().saved().held(), "blocked or held again, " + state(player));
        var step = goal().duty().step();
        if (steps.getLast() != step) {
            steps.add(step);
            LogUtils.getLogger().info("AF5 owner step={} after={} {}", step, waited, state(player));
            if (step == Step.RELOAD) require(near(depot, 2.2) && !near(bell, 6) && guard.getOffhandItem().getCount() == needed,
                    "collected without going there, " + state(player));
        }
        if (IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()) reloading++;
        if (stage == Stage.ERRAND) {
            if (steps.size() < 5) return;
            require(steps.equals(List.of(Step.PATROL, Step.WALK, Step.RELOAD, Step.RETURN, Step.PATROL)) && near(bell, 3.5),
                    "wrong errand, " + state(player));
            require(reloading > 0 && rounds(guard.getMainHandItem()) == needed + 2 && guard.getOffhandItem().isEmpty(),
                    "not reloaded by TaCZ, " + state(player));
            next(Stage.PATROL);
        }
        for (int corner = 0; corner < 4; corner++)
            if (near(bell.offset(corner < 2 ? 3 : -3, 0, corner % 2 == 0 ? 3 : -3), 2)) corners.add(corner);
        // Checked to the end, so a second errand would show here.
        var receipts = GuardGoal.ledger(barrel(player)).save();
        require(steps.size() == 5 && stock(player) == stack - needed && receipts.size() == 1 && receipts.getFirst().collected()
                && receipts.getFirst().guard().equals(guard.getUUID()) && receipts.getFirst().count() == needed
                && receipts.getFirst().request().equals(goal().duty().saved().last()), "not served exactly once, " + receipts);
        if (corners.size() < 4 || !confirmed) return;
        LogUtils.getLogger().info("AF5 owner settled barrel={} guard={} owner={} total={} reloadTicks={} corners={}", stock(player),
                rounds(guard.getMainHandItem()), carried(player), 2 * stack + 2, reloading, corners.size());
        next(Stage.PASSED);
    }

    private static GuardGoal goal() {
        var goals = guard.goalSelector.getAvailableGoals().stream().filter(goal -> goal.getGoal() instanceof GuardGoal).toList();
        require(goals.size() == 1, goals.size() + " assignments");
        return (GuardGoal) goals.getFirst().getGoal();
    }

    private static boolean near(BlockPos pos, double distance) {
        return pos.closerToCenterThan(guard.position(), distance);
    }

    private static BarrelBlockEntity barrel(ServerPlayer player) {
        if (player.serverLevel().getBlockEntity(depot) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("AF5 owner: no barrel");
    }

    private static boolean blocked(ServerPlayer player) {
        return GuardGoal.ledger(barrel(player)).save().stream()
                .anyMatch(entry -> !entry.collected() && entry.until() == Long.MAX_VALUE);
    }

    private static int stock(ServerPlayer player) {
        var barrel = barrel(player);
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += loose(barrel.getItem(slot));
        return count;
    }

    private static int carried(ServerPlayer player) {
        int count = loose(player.containerMenu.getCarried());
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) count += loose(player.getInventory().getItem(slot));
        return count;
    }

    private static int loose(ItemStack stack) {
        return GuardWeapon.KNOWN.stream().anyMatch(weapon -> weapon.ammo(stack).equals(caliber)) ? stack.getCount() : 0;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static String state(ServerPlayer player) {
        return "barrel " + stock(player) + ", owner " + carried(player) + " at " + player.blockPosition().toShortString() + ", gun "
                + rounds(guard.getMainHandItem()) + ", hand " + guard.getOffhandItem().getCount() + ", guard at "
                + guard.blockPosition().toShortString() + ", steps " + steps + ", held " + goal().duty().saved().held()
                + ", reloading " + reloading + ", corners " + corners + ", last message " + heard;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 owner at " + stage + ": " + reason);
    }
}
