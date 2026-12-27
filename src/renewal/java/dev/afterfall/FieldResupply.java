package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Continue the retained workshop route. Grow supplies with vanilla random ticks while infection runs. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FieldResupply {
    private enum Step { TITLE, START, HOE, TREE, CUT, PLANKS, BANK, CLEAR, LOWER, TILL, PLANT, BACK,
        BUILD, WAIT, OPEN, SHORE, HARVEST, COLLECT, REPLANT, EAST, CANE, BANK_RETURN, HOME, DIG, STONE,
        GATHER, CLIMB, EXIT, FURNACE, PLACE, CHARCOAL, BAKE, SUGAR, DOSE, VERIFY, LEAVE, REOPEN, LOAD, DONE }
    private static final BlockPos TABLE = new BlockPos(191, 64, -117);
    private static final BlockPos ROOT = new BlockPos(196, 63, -118);
    private static final BlockPos WALL = new BlockPos(193, 64, -116);
    private static final BlockPos SHAFT = new BlockPos(193, 57, -115);
    private static final BlockPos KILN = WALL.east();
    private static final BlockPos[] SEAM = {
        SHAFT.above().north(), SHAFT.above().east(), SHAFT.above().south(), SHAFT.above().west()
    };
    private static final int[] HEIGHTS = {65, 64, 66, 67};
    private static final BlockPos[] SIDES = {WALL, WALL.west().south(), WALL.east().south(), WALL.south(2)};
    private static final BlockPos[] PLOTS = {
        new BlockPos(192, 63, -118), new BlockPos(193, 63, -118), new BlockPos(194, 63, -118)
    };
    private static final BlockPos[] SOIL = {
        new BlockPos(191, 62, -118), new BlockPos(195, 62, -118),
        PLOTS[0].below(), PLOTS[1].below(), PLOTS[2].below(),
        PLOTS[0].south().below(), PLOTS[2].south().below(), PLOTS[1].south().below()
    };
    private static volatile Step step = Step.TITLE;
    private static volatile boolean useSpare;
    private static volatile BlockPos ripe;
    private static int since;
    private static int index;
    private static int start;
    private static int initial;
    private static int reserve;
    private static int waitUntil;
    private static int doseGoal;
    private static int saved;
    private static int savedReserve;
    private static UUID id;
    private static ListTag cargo;

    private FieldResupply() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if ((step == Step.TITLE || step == Step.REOPEN) && mc.screen instanceof TitleScreen
                && mc.getSingleplayerServer() == null) {
            step = step == Step.TITLE ? Step.START : Step.LOAD;
            mc.createWorldOpenFlows().openWorld("journey", () -> { throw new IllegalStateException("AF_GARDEN open"); });
            return;
        }
        var p = mc.player;
        if (p == null || mc.gameMode == null || mc.level == null || step == Step.LOAD || step == Step.REOPEN) return;
        var a = new WorkshopControls(mc);
        int ticks = p.tickCount - since;
        if (step != Step.WAIT && ticks % 100 == 0) LogUtils.getLogger().info(
                "AF_GARDEN step={} ticks={} pos={} hand={} index={} hit={}",
                step, ticks, p.position(), p.getMainHandItem(), index, p.pick(4.4, 1, false).getLocation());
        require(p.isAlive() && (step == Step.WAIT || ticks < 900), "stuck or dead at " + step);
        switch (step) {
            case START -> {
                if (p.tickCount >= 100 && mc.screen == null) next(a, Step.HOE);
            }
            case HOE -> {
                if (a.craft(TABLE, Items.WOODEN_HOE, 1, Items.OAK_PLANKS, 1, 2)) {
                    a.close();
                    next(a, Step.TREE);
                }
            }
            case TREE -> {
                if (a.walk(194.5, -114.5)) next(a, Step.CUT);
            }
            case CUT -> {
                if (index < HEIGHTS.length) {
                    if (a.mine(new BlockPos(195, HEIGHTS[index], -115))) index++;
                } else if (a.count(Items.BIRCH_LOG) == 4) next(a, Step.PLANKS);
                else collect(a, Items.BIRCH_LOG);
            }
            case PLANKS -> {
                if (a.craft(null, Items.BIRCH_PLANKS, 12, Items.BIRCH_LOG, 1)) next(a, Step.BANK);
            }
            case BANK -> {
                if (a.walk(193.5, -115.5)) next(a, Step.CLEAR);
            }
            case CLEAR -> {
                if (a.mine(PLOTS[index].south()) && ++index == PLOTS.length) next(a, Step.LOWER);
            }
            case LOWER -> {
                if (a.walk(193.5, -116.5) && p.onGround() && p.getY() <= 63) next(a, Step.TILL);
            }
            case TILL -> {
                if (mc.level.getBlockState(SOIL[index]).is(Blocks.FARMLAND)) {
                    if (++index == SOIL.length) next(a, Step.PLANT);
                } else if (a.select(Items.WOODEN_HOE)) top(a, SOIL[index]);
            }
            case PLANT -> {
                if (mc.level.getBlockState(PLOTS[index]).is(Blocks.POTATOES)) {
                    if (++index == PLOTS.length) next(a, Step.BACK);
                } else if (a.select(Items.POTATO)) top(a, PLOTS[index].below());
            }
            case BACK -> {
                if (a.walk(193.5, -114.5) && p.onGround()) next(a, Step.BUILD);
            }
            case BUILD -> {
                if (a.place(Items.BIRCH_PLANKS, SIDES[index % 4].above(index / 4)) && ++index == 8) next(a, Step.WAIT);
            }
            case WAIT -> {
                if (ripe != null) next(a, Step.OPEN);
                else if (useSpare && a.select(Afterfall.SUPPRESSANT.get())) {
                    p.setXRot(-80);
                    mc.options.keyUse.setDown(true);
                }
            }
            case OPEN -> {
                if (a.mine(WALL.above()) && a.mine(WALL)) next(a, Step.SHORE);
            }
            case SHORE -> {
                if (a.walk(193.5, -116.5) && p.onGround()) next(a, Step.HARVEST);
            }
            case HARVEST -> {
                if (a.mine(ripe)) next(a, Step.COLLECT);
            }
            case COLLECT -> {
                if (a.count(Items.POTATO) >= 12) next(a, Step.REPLANT);
                else collect(a, Items.POTATO);
            }
            case REPLANT -> {
                if (mc.level.getBlockState(ripe).is(Blocks.POTATOES)) next(a, Step.EAST);
                else if (a.select(Items.POTATO)) top(a, ripe.below());
            }
            case EAST -> {
                if (a.walk(195.5, -116.5)) next(a, Step.CANE);
            }
            case CANE -> {
                if (a.count(Items.SUGAR_CANE) > 0) {
                    doseGoal = 1 + a.count(Afterfall.SUPPRESSANT.get());
                    LogUtils.getLogger().info("AF_GARDEN harvest potatoes={} cane={} spare={}",
                            a.count(Items.POTATO), a.count(Items.SUGAR_CANE), doseGoal - 1);
                    next(a, Step.BANK_RETURN);
                } else if (a.mine(ROOT.above())) a.gatherCane();
            }
            case BANK_RETURN -> {
                if (a.walk(193.5, -116.5)) next(a, Step.HOME);
                if (p.isInWater()) mc.options.keyJump.setDown(true);
            }
            case HOME -> {
                if (a.walk(193.5, -114.5) && p.onGround() && p.getY() == 64) next(a, Step.DIG);
            }
            case DIG -> {
                // Surveyed column of three dirt and four stone below the shelter.
                if (p.onGround() && a.select(Items.WOODEN_PICKAXE)
                        && a.mine(SHAFT.above(6 - index)) && ++index == 7) next(a, Step.STONE);
            }
            case STONE -> {
                if (p.onGround() && p.getY() == 57 && a.mine(SEAM[index]) && ++index == SEAM.length) {
                    next(a, Step.GATHER);
                }
            }
            case GATHER -> {
                if (a.count(Items.COBBLESTONE) == 8) next(a, Step.CLIMB);
                else collect(a, Items.COBBLESTONE);
            }
            case CLIMB -> {
                var foot = SHAFT.above(index);
                var state = mc.level.getBlockState(foot);
                if (state.is(Blocks.DIRT) || state.is(Blocks.BIRCH_PLANKS)) {
                    if (++index == 7) next(a, Step.EXIT);
                    break;
                }
                var material = a.count(Items.DIRT) > 0 ? Items.DIRT : Items.BIRCH_PLANKS;
                if (a.select(material)) {
                    // Start jumping five ticks before the next placement attempt.
                    if (p.onGround() && p.tickCount % 8 == 3) mc.options.keyJump.setDown(true);
                    if (p.getY() >= foot.getY() + 1) a.place(material, foot);
                }
            }
            case EXIT -> {
                if (p.onGround() && a.walk(193.5, -115.5)) next(a, Step.FURNACE);
            }
            case FURNACE -> {
                if (a.craft(TABLE, Items.FURNACE, 1, Items.COBBLESTONE, 1, 2, 3, 4, 6, 7, 8, 9)) {
                    a.close();
                    next(a, Step.PLACE);
                }
            }
            case PLACE -> {
                if (a.place(Items.FURNACE, KILN)) next(a, Step.CHARCOAL);
            }
            case CHARCOAL -> {
                if (a.smelt(KILN, Items.BIRCH_LOG, Items.CHARCOAL, 1, 1)) next(a, Step.BAKE);
            }
            case BAKE -> {
                if (a.smelt(KILN, Items.POTATO, Items.BAKED_POTATO, 1, 1)) next(a, Step.SUGAR);
            }
            case SUGAR -> {
                if (a.craft(TABLE, Items.SUGAR, 1, Items.SUGAR_CANE, 1)) next(a, Step.DOSE);
            }
            case DOSE -> {
                if (a.craft(TABLE, Afterfall.SUPPRESSANT.get(), doseGoal, Items.PAPER, 1)) {
                    a.close();
                    next(a, Step.VERIFY);
                }
            }
            case LEAVE, DONE -> {
                boolean done = step == Step.DONE;
                step = Step.REOPEN;
                mc.level.disconnect();
                mc.disconnect(new TitleScreen());
                if (done) mc.stop();
                else mc.setScreen(new TitleScreen());
            }
            default -> {}
        }
    }

    private static void next(WorkshopControls a, Step target) {
        since = a.player.tickCount;
        index = 0;
        LogUtils.getLogger().info("AF_GARDEN next={} ticks={} pos={}", target, since, a.player.position());
        step = target;
    }

    private static void collect(WorkshopControls a, net.minecraft.world.item.Item item) {
        var drops = a.mc.level.getEntitiesOfClass(ItemEntity.class, a.player.getBoundingBox().inflate(5),
                drop -> drop.getItem().is(item));
        if (!drops.isEmpty()) a.walk(drops.getFirst().getX(), drops.getFirst().getZ());
        if (a.player.isInWater()) a.mc.options.keyJump.setDown(true);
    }

    private static void top(WorkshopControls a, BlockPos ground) {
        var shape = a.mc.level.getBlockState(ground).getShape(a.mc.level, ground);
        if (shape.isEmpty()) return;
        a.look(ground.getCenter().add(0, shape.bounds().maxY - 0.501, 0));
        if (a.player.tickCount % 8 == 0 && a.player.pick(4.4, 1, false) instanceof BlockHitResult hit
                && hit.getBlockPos().equals(ground) && hit.getDirection() == net.minecraft.core.Direction.UP) {
            a.mc.gameMode.useItemOn(a.player, InteractionHand.MAIN_HAND, hit);
        }
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty()
                || step == Step.LEAVE || step == Step.REOPEN || step == Step.DONE) return;
        var p = server.getPlayerList().getPlayers().getFirst();
        var level = p.serverLevel();
        var bag = p.getInventory();
        var dose = Afterfall.SUPPRESSANT.get();
        var rules = level.getGameRules();
        require(p.isAlive() && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && rules.getInt(GameRules.RULE_RANDOMTICKING) == 3
                && rules.getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && rules.getBoolean(GameRules.RULE_DAYLIGHT) && Infection.enabled(), "invalid survival profile");

        if (step == Step.LOAD) {
            if (p.tickCount < 100) return;
            require(id.equals(p.getUUID()) && cargo.equals(bag.save(new ListTag()))
                    && Infection.remaining(p) == saved
                    && Math.abs(savedReserve - Infection.reserve(p) - p.tickCount / 20) <= 2, "reload changed inventory or timers");
            verifyPlots(p);
            LogUtils.getLogger().info("AF_GARDEN PASS active={} reserve={} ticks={}",
                    saved, Infection.reserve(p), p.tickCount);
            step = Step.DONE;
            return;
        }
        if (id == null) {
            require(level.getSeed() == 3770 && OutbreakCalendar.day(level.getDayTime()) == 9
                    && RegionalOutbreak.get(level).report(level.getSeed(), District.at(52, 34)).stage() == District.Stage.OFFLINE
                    && level.getBlockState(TABLE).is(Blocks.CRAFTING_TABLE) && level.getBlockState(ROOT).is(Blocks.SUGAR_CANE)
                    && level.isEmptyBlock(ROOT.above()) && Infection.remaining(p) > 0 && Infection.reserve(p) > 0
                    && bag.countItem(dose) == 1 && bag.countItem(Items.POTATO) == 13
                    && bag.countItem(Items.BIRCH_LOG) == 0 && bag.countItem(Items.BIRCH_PLANKS) == 0
                    && bag.countItem(Items.SUGAR_CANE) == 0 && bag.countItem(Items.SUGAR) == 0
                    && bag.countItem(Items.PAPER) == 1 && bag.countItem(Items.CHARCOAL) == 0
                    && bag.countItem(Items.BAKED_POTATO) == 0 && bag.countItem(Items.COBBLESTONE) == 0
                    && bag.countItem(Items.FURNACE) == 0 && bag.countItem(Items.OAK_PLANKS) == 5, "expected the post-renewal riverbank save");
            id = p.getUUID();
            start = p.tickCount;
            initial = Infection.remaining(p);
            reserve = Infection.reserve(p);
            LogUtils.getLogger().info("AF_GARDEN initial={} reserve={} time={}", initial, reserve, level.getDayTime());
        }
        int elapsed = p.tickCount - start;
        require(elapsed < 70500 && Infection.remaining(p) > 0, "did not finish in the available treatment window");
        if (step == Step.WAIT && ripe == null && p.tickCount >= waitUntil) {
            if (waitUntil == 0) {
                verifyPlots(p);
                require(bag.countItem(Items.POTATO) == 10 && bag.countItem(Items.BIRCH_PLANKS) == 4
                        && bag.countItem(Items.BIRCH_LOG) == 1, "unexpected shelter or planting cost");
                for (var side : SIDES) {
                    require(level.getBlockState(side).is(Blocks.BIRCH_PLANKS)
                            && level.getBlockState(side.above()).is(Blocks.BIRCH_PLANKS), "incomplete enclosure");
                }
            }
            useSpare = Infection.reserve(p) == 0 && bag.countItem(dose) == 1;
            if (useSpare) return;
            int clock = (int) (level.getDayTime() % 24000);
            boolean grown = level.getBlockState(ROOT.above()).is(Blocks.SUGAR_CANE);
            int ready = 0;
            BlockPos target = null;
            for (var plot : PLOTS) {
                var state = level.getBlockState(plot);
                require(state.is(Blocks.POTATOES), "crop lost " + plot);
                if (((CropBlock) state.getBlock()).isMaxAge(state)) {
                    ready++;
                    target = plot;
                }
            }
            LogUtils.getLogger().info("AF_GARDEN elapsed={} clock={} mature={} cane={} active={} reserve={} spare={}",
                    elapsed, clock, ready, grown, Infection.remaining(p), Infection.reserve(p), bag.countItem(dose));
            if (ready > 0 && grown && clock > 1500 && clock < 10600 && Infection.reserve(p) > 150) {
                ripe = target;
                return;
            }
            int ticks = Math.min(1600, 20 * Infection.reserve(p));
            require(ticks > 0, "treatment exhausted");
            waitUntil = p.tickCount + ticks + 1;
            server.tickRateManager().requestGameToSprint(ticks);
        }
        if (step == Step.VERIFY && bag.countItem(dose) == doseGoal) {
            var stats = p.getStats();
            int spent = 2 - bag.countItem(dose);
            saved = Infection.remaining(p);
            savedReserve = Infection.reserve(p);
            require(spent >= 0 && spent <= 1 && savedReserve > 10 && Math.abs(
                    initial + reserve + spent * Infection.DOSE - saved - savedReserve - elapsed / 20) <= 2,
                    "infection budget changed");
            require(stats.getValue(Stats.BLOCK_MINED.get(Blocks.BIRCH_LOG)) == 4
                    && stats.getValue(Stats.BLOCK_MINED.get(Blocks.POTATOES)) == 1
                    && stats.getValue(Stats.BLOCK_MINED.get(Blocks.SUGAR_CANE)) >= 6
                    && stats.getValue(Stats.BLOCK_MINED.get(Blocks.STONE)) == 8
                    && stats.getValue(Stats.ITEM_CRAFTED.get(Items.FURNACE)) == 2
                    && stats.getValue(Stats.ITEM_CRAFTED.get(Items.CHARCOAL)) == 3
                    && stats.getValue(Stats.ITEM_CRAFTED.get(Items.SUGAR)) == 3
                    && stats.getValue(Stats.ITEM_CRAFTED.get(dose)) == 3
                    && level.getBlockState(KILN).is(Blocks.FURNACE)
                    && bag.countItem(Items.POTATO) >= 10 && bag.countItem(Items.BAKED_POTATO) == 1
                    && bag.countItem(Items.BIRCH_LOG) == 0 && bag.countItem(Items.OAK_PLANKS) == 1
                    && bag.countItem(Items.CHARCOAL) == 0 && bag.countItem(Items.PAPER) == 0
                    && bag.countItem(Items.SUGAR) == 0, "unexpected harvest or production");
            verifyPlots(p);
            cargo = bag.save(new ListTag());
            LogUtils.getLogger().info("AF_GARDEN saved day={} elapsed={} potatoes={} baked=1 birchPlanks={} doses={} dosesUsed={} health={} food={} reserve={}",
                    OutbreakCalendar.day(level.getDayTime()), elapsed, bag.countItem(Items.POTATO),
                    bag.countItem(Items.BIRCH_PLANKS), bag.countItem(dose), spent,
                    p.getHealth(), p.getFoodData().getFoodLevel(), savedReserve);
            step = Step.LEAVE;
        }
    }

    private static void verifyPlots(ServerPlayer p) {
        var level = p.serverLevel();
        for (var plot : PLOTS) {
            require(level.getBlockState(plot).is(Blocks.POTATOES)
                    && level.getBlockState(plot.below()).is(Blocks.FARMLAND), "missing planting " + plot);
        }
        require(level.getBlockState(ROOT).is(Blocks.SUGAR_CANE), "cane root lost");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_GARDEN " + reason);
    }
}
