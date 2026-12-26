package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Client controls for a surveyed village. Never writes player, NPC, block or inventory state. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FieldJourney {
    private static final String WORLD = "field-" + UUID.randomUUID();
    private static final BlockPos BELL = new BlockPos(52, 75, 34);
    private static final BlockPos DOOR = new BlockPos(49, 74, 44);
    private static final BlockPos CHEST = new BlockPos(46, 74, 43);
    private enum Stage { TITLE, START, BITE, CLIMB, ROAD, BELL, ORDER, DOSE, DRESS, TREAT, RIDGE, LOOKOUT, WEST, WELL, LANE, PORCH, OPEN, ENTER, LOOT, CLOSE, MEAL, SHELTER, LEAVE, REOPEN, LOADING, DONE }
    private static final FieldWatch watch = new FieldWatch();
    private static final FieldBite bite = new FieldBite();
    private static volatile Stage stage = Stage.TITLE;
    private static int since;
    private static int day;
    private static int bread;
    private static int meals;
    private static final FieldLookout lookout = new FieldLookout();

    private FieldJourney() {}

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (!event.isOverlay() && event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.afterfall.outbreak.header")) {
            int next = Integer.parseInt(text.getArgs()[0].toString());
            require(next == day + 1, "unexpected bulletin " + next);
            day = next;
            LogUtils.getLogger().info("AF_FIELD bulletin={}", day);
        }
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) {
            var rules = new GameRules();
            // Start on the world's chosen spawn column without a random horizontal offset.
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, true,
                    rules, WorldDataConfiguration.DEFAULT);
            stage = Stage.START;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(3770L, true, false),
                    registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.NORMAL).createWorldDimensions(), title);
            return;
        }
        if (stage == Stage.REOPEN && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            stage = Stage.LOADING;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF_FIELD could not reopen"); });
            return;
        }
        var player = mc.player;
        if (player == null || mc.gameMode == null || mc.level == null) return;
        if (stage == Stage.SHELTER) {
            if (watch.fountain.control(mc, player, DOOR)) return;
            if (mc.level.getDayTime() % 24000 >= 12550 && !player.isSleeping() && mc.screen == null) {
                interact(mc, player, new BlockPos(48, 74, 46));
            }
            return;
        }
        if (stage == Stage.LOADING || stage == Stage.REOPEN) return;
        if (stage == Stage.LEAVE || stage == Stage.DONE) {
            boolean done = stage == Stage.DONE;
            require(day == 9, "missing or repeated bulletin");
            stage = Stage.REOPEN;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (done) {
                LogUtils.getLogger().info("AF_FIELD PASS saved and rejoined, bulletins={}", day);
                mc.stop();
            } else mc.setScreen(new TitleScreen());
            return;
        }
        int ticks = player.tickCount - since;
        if (ticks % 80 == 0) LogUtils.getLogger().info("AF_FIELD step={} ticks={} pos={} hit={} hp={}",
                stage, ticks, player.position(), player.pick(4, 1, false).getLocation(), player.getHealth());
        require(player.isAlive() && ticks < (stage == Stage.LOOKOUT ? 1400 : 360), "stuck or dead at " + stage + " " + player.position());
        mc.options.keyUp.setDown(false);
        mc.options.keyAttack.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyUse.setDown(false);
        switch (stage) {
            case START -> {
                if (ticks < 100 || mc.screen != null) return;
                require(player.getInventory().isEmpty() && day == 1, "fresh start");
                next(player, FieldBite.ENABLED ? Stage.BITE : Stage.CLIMB);
            }
            case BITE -> {
                if (bite.hit) next(player, Stage.CLIMB);
            }
            case CLIMB -> walk(mc, player, 48.5, 19.5, Stage.ROAD);
            case ROAD -> walk(mc, player, 52.5, 20.5, Stage.BELL);
            case BELL -> walk(mc, player, 52.5, 32, Stage.ORDER);
            case ORDER -> {
                if (player.getMainHandItem().is(Afterfall.BANDAGE.get())) {
                    next(player, FieldBite.ENABLED ? Stage.DOSE : Stage.RIDGE);
                } else if (aim(player, BELL) != null && ticks % 30 == 0) {
                    player.connection.sendCommand("afterfall request hospital");
                }
            }
            case DOSE -> {
                if (player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 1) {
                    next(player, Stage.DRESS);
                } else if (aim(player, BELL) != null && ticks >= 30 && ticks % 30 == 0) {
                    player.connection.sendCommand("afterfall request suppressant");
                }
            }
            case DRESS -> {
                if (player.getCooldowns().isOnCooldown(Afterfall.BANDAGE.get()) && player.getMainHandItem().isEmpty()) {
                    next(player, Stage.TREAT);
                } else {
                    player.setXRot(-80);
                    mc.options.keyUse.setDown(true);
                }
            }
            case TREAT -> {
                if (bite.treated && player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 0) {
                    next(player, Stage.WEST);
                } else {
                    for (int i = 0; i < 9; i++) {
                        if (player.getInventory().getItem(i).is(Afterfall.SUPPRESSANT.get())) {
                            player.getInventory().selected = i;
                            player.setXRot(-80);
                            mc.options.keyUse.setDown(true);
                        }
                    }
                }
            }
            case RIDGE -> walk(mc, player, 39.5, 30.5, Stage.LOOKOUT);
            case LOOKOUT -> {
                if (lookout.tick(mc, player)) next(player, Stage.WEST);
            }
            case WEST -> walk(mc, player, 48.5, 32, Stage.WELL);
            case WELL -> walk(mc, player, 48.5, 39.6, Stage.LANE);
            case LANE -> walk(mc, player, 50.5, 40, Stage.PORCH);
            case PORCH -> {
                walk(mc, player, 50.5, 44.5, Stage.OPEN);
                mc.options.keyJump.setDown(false);
                if (mc.hitResult instanceof BlockHitResult hit
                        && mc.level.getBlockState(hit.getBlockPos()).is(net.minecraft.tags.BlockTags.LEAVES)) {
                    mc.options.keyAttack.setDown(true);
                }
            }
            case OPEN -> {
                if (ticks < 6) return;
                if (mc.level.getBlockState(DOOR).getValue(DoorBlock.OPEN)) next(player, Stage.ENTER);
                else interact(mc, player, DOOR.above());
            }
            case ENTER -> {
                if (!mc.level.getBlockState(DOOR).getValue(DoorBlock.OPEN)) interact(mc, player, DOOR.above());
                else walk(mc, player, 48.3, 44.5, Stage.LOOT);
            }
            case LOOT -> {
                if (player.containerMenu instanceof ChestMenu menu) {
                    int count = 0;
                    for (int i = 0; i < menu.getRowCount() * 9; i++) {
                        var stack = menu.getSlot(i).getItem();
                        if (stack.isEmpty()) continue;
                        count += stack.getCount();
                        mc.gameMode.handleInventoryMouseClick(menu.containerId, i, 0, ClickType.QUICK_MOVE, player);
                    }
                    if (count == 0) return;
                    player.closeContainer();
                    LogUtils.getLogger().info("AF_FIELD loot={}", count);
                    next(player, Stage.CLOSE);
                } else interact(mc, player, CHEST);
            }
            case CLOSE -> {
                if (ticks < 30) return;
                if (mc.level.getBlockState(DOOR).getValue(DoorBlock.OPEN)) interact(mc, player, DOOR.above());
                else {
                    bread = player.getInventory().countItem(Items.BREAD);
                    next(player, Stage.MEAL);
                }
            }
            case MEAL -> {
                int left = player.getInventory().countItem(Items.BREAD);
                require(bread > 0, "no scavenged bread");
                if (left < bread || !player.canEat(false)) {
                    meals = bread - left;
                    require(meals == 1 || (meals == 0 && player.getFoodData().getFoodLevel() == 20), "meal");
                    LogUtils.getLogger().info("AF_FIELD shelter bread={} eaten={} food={}",
                            left, meals, player.getFoodData().getFoodLevel());
                    next(player, Stage.SHELTER);
                    return;
                }
                for (int i = 0; i < 9; i++) {
                    if (player.getInventory().getItem(i).is(Items.BREAD)) player.getInventory().selected = i;
                }
                player.setXRot(0);
                mc.options.keyUse.setDown(true);
            }
            default -> {}
        }
    }

    @SubscribeEvent
    public static void meal(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null
                && !player.getServer().isDedicatedServer() && player.getServer().getPlayerList().getPlayers().contains(player)) {
            watch.consumed(event.getItem(), event.getResultStack());
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (FieldBite.ENABLED && stage.ordinal() >= Stage.BITE.ordinal() && stage.ordinal() <= Stage.SHELTER.ordinal()) {
            bite.tick(player);
        }
        if (stage == Stage.SHELTER && watch.tick(player, meals)) {
            if (FieldBite.ENABLED) bite.closure(player);
            stage = Stage.LEAVE;
        } else if (stage == Stage.LOADING && player.tickCount >= 100) {
            if (FieldBite.ENABLED) bite.reload(player);
            watch.verify(player);
            stage = Stage.DONE;
        }
    }

    private static void walk(Minecraft mc, LocalPlayer player, double x, double z, Stage to) {
        var target = new Vec3(x, player.getEyeY(), z);
        if (player.getEyePosition().distanceToSqr(target) < 0.16) {
            next(player, to);
            return;
        }
        player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.horizontalCollision);
    }

    private static BlockHitResult aim(LocalPlayer player, BlockPos pos) {
        var level = player.level();
        var shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) return null;
        player.lookAt(EntityAnchorArgument.Anchor.EYES, shape.bounds().getCenter().add(Vec3.atLowerCornerOf(pos)));
        var hit = player.pick(4, 1, false);
        return hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
                && block.getBlockPos().equals(pos) ? block : null;
    }

    static void interact(Minecraft mc, LocalPlayer player, BlockPos pos) {
        var block = aim(player, pos);
        if (block != null && player.tickCount % 10 == 0) mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, block);
    }

    private static void next(LocalPlayer player, Stage step) {
        stage = step;
        since = player.tickCount;
        LogUtils.getLogger().info("AF_FIELD entering={} tick={} pos={}", step, since, player.position());
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_FIELD " + reason);
    }
}
