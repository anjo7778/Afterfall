package dev.afterfall;

import static dev.afterfall.WaterLedger.*;
import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Seed 3770. Salvage the outer gable, collect river sand and carry water back to the house. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CleanJourney {
    private static final int PASS = Integer.getInteger("afterfall.riverPass", 0);
    private static boolean stock;
    private static boolean resume;
    private static String verified;
    private static final BlockPos BED = new BlockPos(56, 65, -11);
    private static final String WORLD = "water-" + UUID.randomUUID();
    private static final WaterLedger ledger = new WaterLedger();
    private enum Step { TITLE, START, AID, HOUSE, LOGS, PLANKS, TABLE, PLACE, STICKS, PICK, WALL, TABLE_SIDE,
        MORE_WOOD, KILN, BANK, SAND, DRY, PLACE_KILN, GLASS, RETURN, BOTTLES, RIVER, FILL, HEAT, BOIL,
        CARRY, DRINK, PORCH, ENTER, CLOSE, REST, EXIT, OUTSIDE, LEAVE, OPEN, LOAD, DONE, WAIT }
    private static volatile Step step = PASS == 1 ? Step.START : PASS == 2 ? Step.WAIT : Step.TITLE;
    private static int since;
    private static int column;
    private static int row;
    private static boolean collecting;
    private static final int[] LOG_HEIGHTS = {65, 64, 66, 67, 68};
    private static final int[][] WALL_HEIGHTS = {{65, 64, 66, 67}, {65, 64}, {65, 64, 66, 67}};
    private static final BlockPos[] SAND = {new BlockPos(38,61,-7), new BlockPos(37,61,-6), new BlockPos(37,61,-7)};
    private static int drinks;
    private static boolean stored;
    private static int bulletins;

    @SubscribeEvent
    public static void message(ClientChatReceivedEvent.System event) {
        if (event.isOverlay()) return;
        if (PASS != 0) {
            String line = event.getMessage().getString();
            switch (line) {
                case "AF_RIVER fetch" -> ledger.fetch = true;
                case "AF_RIVER drank" -> {
                    ledger.finished++;
                    ledger.fetch = false;
                }
                case "AF_RIVER stock" -> {
                    stock = true;
                    ledger.fetch = true;
                }
                case "AF_RIVER resume" -> resume = true;
                default -> {
                    if (line.startsWith("AF_RIVER verified ")) verified = line;
                }
            }
        }
        if (event.getMessage().getContents() instanceof TranslatableContents text
                && text.getKey().equals("message.afterfall.outbreak.header")) {
            int day = Integer.parseInt(text.getArgs()[0].toString());
            require(PASS != 2 && day == bulletins + 1, "unexpected bulletin " + day);
            bulletins = day;
        }
    }

    private CleanJourney() {}

    static boolean onAidTrip() {
        return step == Step.AID;
    }

    static void beginSalvage() {
        next(Step.HOUSE);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (step == Step.LOAD) {
            if (player.tickCount >= 100) {
                ledger.verify(player);
                step = Step.DONE;
            }
        } else if (step.ordinal() >= Step.START.ordinal() && step.ordinal() <= Step.OUTSIDE.ordinal()) {
            if (ledger.tick(player, step == Step.REST)) step = Step.LEAVE;
        }
    }

    @SubscribeEvent
    public static void finish(LivingEntityUseItemEvent.Finish event) {
        if (event.getEntity() instanceof ServerPlayer player && event.getItem().is(Items.POTION)) {
            ledger.consumed(player, event.getItem(), event.getResultStack());
        }
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (step == Step.TITLE && mc.screen instanceof TitleScreen title) {
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, true, rules,
                    WorldDataConfiguration.DEFAULT);
            step = Step.START;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(3770L, true, false),
                    regs -> regs.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL)
                            .createWorldDimensions(), title);
            return;
        }
        if (step == Step.OPEN && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            step = Step.LOAD;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF_CLEAN reopen"); });
            return;
        }
        var p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null || step == Step.LOAD || step == Step.OPEN) return;
        if (PASS != 0 && verified != null) {
            int water = ThirstApi.thirst(p);
            int reserve = ThirstApi.quenched(p);
            if (!verified.equals("AF_RIVER verified " + water + " " + reserve)) return;
            require(p.isAlive() && mc.getSingleplayerServer() == null && bulletins == (PASS == 1 ? 9 : 0)
                    && Hydration.read(p).orElse(-1) == water, "remote player, report or bulletin");
            if (PASS == 1) {
                require(stock && drinks >= 8 && drinks == ledger.finished && isClean(p.getMainHandItem())
                        && p.getInventory().countItem(Items.GLASS_BOTTLE) == 2, "missing carried stock");
            } else {
                require(resume && p.getInventory().countItem(Items.POTION) == 0
                        && p.getInventory().countItem(Items.GLASS_BOTTLE) == 3, "missing returned glass");
            }
            LogUtils.getLogger().info("AF_RIVER client PASS {} bulletins={} water={} reserve={} hp={} food={}",
                    PASS, bulletins, water, reserve, p.getHealth(), p.getFoodData().getFoodLevel());
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
            return;
        }
        if (step == Step.DONE || step == Step.LEAVE) {
            require(bulletins == 9 && drinks == ledger.finished, "missing bulletin or drink");
            boolean done = step == Step.DONE;
            step = Step.OPEN;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (done) {
                LogUtils.getLogger().info("AF_CLEAN PASS rejoined day=9 raw={} drinks={} bulletins={}", RAW, drinks, bulletins);
                mc.stop();
            } else mc.setScreen(new TitleScreen());
            return;
        }
        if (onAidTrip()) {
            require(p.isAlive() && p.tickCount - since < 2400, "hospital trip stalled");
            return;
        }
        var a = new WaterActions(mc);
        int t = p.tickCount - since;
        require(p.isAlive() && (step == Step.REST || t < 1100), "stalled at " + step + " " + p.position());
        if (step != Step.REST && t % 100 == 0) LogUtils.getLogger().info(
                "AF_CLEAN step={} ticks={} pos={} hand={} hit={} row={} column={} menu={}", step, t, p.position(),
                p.getMainHandItem(), p.pick(4.4,1,false).getLocation(), row, column, p.containerMenu.getClass().getSimpleName());
        switch (step) {
            case WAIT -> {
                if (PASS == 2 && resume && a.count(Items.POTION) == 1 && a.select(Items.POTION)) {
                    require(isClean(p.getMainHandItem()), "lost grade at restart");
                    p.setXRot(-80);
                    mc.options.keyUse.setDown(true);
                }
            }
            case START -> {
                if (p.tickCount < 100 || mc.screen != null) return;
                require(p.getInventory().isEmpty(), "starting inventory");
                next(Boolean.getBoolean("afterfall.waterFirstAid") ? Step.AID : Step.HOUSE);
            }
            case HOUSE -> {
                if (a.walk(54.5, -6.55)) next(Step.LOGS);
            }
            case LOGS -> {
                if (row < LOG_HEIGHTS.length) {
                    if (a.mine(new BlockPos(54, LOG_HEIGHTS[row], -8))) row++;
                } else if (a.count(Items.OAK_LOG) < 5 && t > 460) {
                    a.collectSalvage();
                } else if (a.walk(54.5, -7.5) && a.count(Items.OAK_LOG) == 5) {
                    row = 0;
                    next(Step.PLANKS);
                }
            }
            case PLANKS -> {
                if (a.craft(null, Items.OAK_PLANKS, 20, Items.OAK_LOG, 1)) next(Step.TABLE);
            }
            case TABLE -> {
                if (a.craft(null, Items.CRAFTING_TABLE, 1, Items.OAK_PLANKS, 1,2,3,4)) next(Step.PLACE);
            }
            case PLACE -> {
                if (a.place(Items.CRAFTING_TABLE, TABLE)) next(Step.STICKS);
            }
            case STICKS -> {
                if (a.craft(TABLE, Items.STICK, 4, Items.OAK_PLANKS, 1,4)) next(Step.PICK);
            }
            case PICK -> {
                if (a.craft(TABLE, Items.WOODEN_PICKAXE, 1, Items.OAK_PLANKS, 1,2,3)) {
                    a.close();
                    next(Step.WALL);
                }
            }
            case WALL -> salvage(a);
            case TABLE_SIDE -> {
                if (a.walk(53.5, -6.5)) next(Step.MORE_WOOD);
            }
            case MORE_WOOD -> {
                if (a.craft(TABLE, Items.OAK_PLANKS, 19, Items.OAK_LOG, 1)) next(Step.KILN);
            }
            case KILN -> {
                if (a.craft(TABLE, Items.FURNACE, 1, Items.COBBLESTONE, 1,2,3,4,6,7,8,9)) {
                    a.close();
                    next(Step.BANK);
                }
            }
            case BANK -> {
                if (a.walk(39.45, -5.55)) next(Step.SAND);
            }
            case SAND -> {
                if (row < SAND.length) {
                    if (!mc.level.getBlockState(SAND[row]).is(Blocks.SAND)) row++;
                    else a.mine(SAND[row]);
                } else if (a.count(Items.SAND) == 3) next(Step.DRY);
                else a.collectSand();
            }
            case DRY -> {
                if (a.walk(39.6, -5.6)) next(Step.PLACE_KILN);
                else if (p.isInWater()) mc.options.keyJump.setDown(true);
            }
            case PLACE_KILN -> {
                if (a.place(Items.FURNACE, KILN)) next(Step.GLASS);
            }
            case GLASS -> {
                if (a.smelt(KILN, Items.SAND, Items.GLASS, 3, 3)) next(Step.RETURN);
            }
            case RETURN -> {
                if (a.walk(51.5, -5.35)) next(Step.BOTTLES);
            }
            case BOTTLES -> {
                if (a.craft(TABLE, Items.GLASS_BOTTLE, 3, Items.GLASS, 1,3,5)) {
                    a.close();
                    next(Step.RIVER);
                }
            }
            case RIVER -> {
                if (a.walk(39.45, -5.55)) next(Step.FILL);
            }
            case FILL -> {
                if (a.count(Items.POTION) == 1) {
                    next(Step.HEAT);
                } else if (a.select(Items.GLASS_BOTTLE)) {
                    a.look(new Vec3(38.5,62.85,-6.5));
                    mc.options.keyUse.setDown(t % 15 == 4);
                }
            }
            case HEAT -> {
                if (a.select(Items.POTION)) {
                    var water = p.getMainHandItem();
                    require(!ThirstApi.isSalt(water) && ThirstApi.purity(water) < 2, "source already clean or salty");
                    next(RAW ? Step.CARRY : Step.BOIL);
                }
            }
            case BOIL -> {
                if (a.smelt(KILN, Items.POTION, Items.POTION, 1, 1)) next(Step.CARRY);
            }
            case CARRY -> {
                if (a.select(Items.POTION) && a.walk(51.6, -6.1)) {
                    // The provider refuses untreated water at 20. Keep that bottle until the first ordinary deficit.
                    stored = RAW && drinks == 0;
                    next(stock ? Step.WAIT : stored ? Step.PORCH : Step.DRINK);
                }
            }
            case DRINK -> {
                if (a.count(Items.GLASS_BOTTLE) == 3 && ledger.finished == drinks + 1) {
                    drinks++;
                    next(stored ? Step.REST : Step.PORCH);
                    stored = false;
                } else if (a.select(Items.POTION)) {
                    p.setXRot(-80);
                    mc.options.keyUse.setDown(true);
                }
            }
            case PORCH -> {
                if (a.walk(51.7, -9.6)) next(Step.ENTER);
            }
            case ENTER, EXIT -> {
                // A villager near the bed can change the wake-up spot. Clear the corner before aiming.
                if (step == Step.EXIT && p.getZ() < -9.8) {
                    a.walk(p.getX(), -9.45);
                    return;
                }
                if (!mc.level.getBlockState(DOOR).getValue(DoorBlock.OPEN)) a.interact(DOOR.above());
                else if (step == Step.ENTER && a.walk(55.7, -9.6)) next(Step.CLOSE);
                else if (step == Step.EXIT && a.walk(51.7, -9.6)) next(Step.OUTSIDE);
                // The open door narrows the passage. Stay on the floor until clear of the lintel.
                if (p.getY() >= 65) mc.options.keyJump.setDown(false);
            }
            case CLOSE -> {
                if (t < 10) return;
                if (mc.level.getBlockState(DOOR).getValue(DoorBlock.OPEN)) a.interact(DOOR.above());
                else next(Step.REST);
            }
            case REST -> {
                if (ledger.fetch) next(stored ? Step.DRINK : Step.EXIT);
                else if (mc.level.getDayTime() % 24000 >= 12550 && !p.isSleeping() && mc.screen == null) {
                    a.interact(BED);
                }
            }
            case OUTSIDE -> {
                if (a.walk(51.45, -5.65)) next(Step.RIVER);
            }
            default -> {}
        }
    }

    private static void salvage(WaterActions a) {
        int x = 55 + column;
        if (collecting) {
            int amount = column == 0 ? 3 : column == 1 ? 5 : 8;
            if (a.count(Items.COBBLESTONE) != amount || a.count(Items.OAK_LOG) != (column == 2 ? 2 : 1)) {
                a.collectSalvage();
                return;
            }
            if (!a.walk(x + 0.5, -7.6)) return;
            collecting = false;
            row = 0;
            if (++column == 3) next(Step.TABLE_SIDE);
        } else if (a.walk(x + 0.5, -6.55)) {
            int y = WALL_HEIGHTS[column][row];
            if (a.select(y == 66 ? Items.OAK_PLANKS : Items.WOODEN_PICKAXE)
                    && a.mine(new BlockPos(x, y, -8)) && ++row == WALL_HEIGHTS[column].length) collecting = true;
        }
    }

    private static void next(Step to) {
        since = Minecraft.getInstance().player.tickCount;
        step = to;
        LogUtils.getLogger().info("AF_CLEAN next={} tick={} pos={}", to, since, Minecraft.getInstance().player.position());
    }

    private static boolean isClean(net.minecraft.world.item.ItemStack bottle) {
        return bottle.is(Items.POTION) && !ThirstApi.isSalt(bottle) && ThirstApi.purity(bottle) == 2;
    }
}
