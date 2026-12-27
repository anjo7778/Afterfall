package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Continue only in a disposable copy of the post-garden world, with its existing infection budget. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FieldOrchard {
    private enum Step { TITLE, START, OUT, CUT, RETURN, ROW, LEAVES, PLANT, HOME, ENTER, SEAL, WAIT,
        OPEN, BANK, HARVEST, WOOD, FELL, REPLANT, UP, BENCH, COAL, PAPER, SUGAR, DOSE, PLANKS,
        VERIFY, LEAVE, REOPEN, LOAD, DONE }
    private static final BlockPos TABLE = new BlockPos(191, 64, -117);
    private static final BlockPos KILN = new BlockPos(194, 64, -116);
    private static final BlockPos DOOR = KILN.west();
    private static final BlockPos TREE = new BlockPos(189, 64, -115);
    private static final BlockPos SECOND = new BlockPos(187, 63, -118);
    private static final BlockPos ROW = new BlockPos(188, 63, -119);
    private static final BlockPos[] WILD = {new BlockPos(113, 63, -167), new BlockPos(112, 63, -168)};
    private static final int[][] RIVER = {{193,-117}, {195,-117}, {195,-124}, {166,-127},
            {147,-141}, {120,-158}, {113,-166}};
    private static final int[][] CANOPY = {{187,-116}, {185,-118}, {183,-118}, {181,-116},
            {181,-113}, {183,-113}, {185,-113}, {185,-111}, {183,-111}, {181,-111}, {180,-113}};

    private static volatile Step step = Step.TITLE;
    private static volatile boolean takeSpare;
    private static volatile boolean ready;
    private static int since, index, idle, goal;
    private static int start, nextObservation, budget, active, reserve;
    private static UUID playerId;
    private static ListTag cargo;

    private FieldOrchard() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if ((step == Step.TITLE || step == Step.REOPEN) && mc.screen instanceof TitleScreen
                && mc.getSingleplayerServer() == null) {
            step = step == Step.TITLE ? Step.START : Step.LOAD;
            mc.createWorldOpenFlows().openWorld("journey", () -> { throw new IllegalStateException("AF_ORCHARD open"); });
            return;
        }
        var p = mc.player;
        if (p == null || mc.gameMode == null || mc.level == null || step == Step.LOAD || step == Step.REOPEN) return;
        var a = new WorkshopControls(mc);
        int t = p.tickCount - since;
        if (step != Step.WAIT && t % 150 == 0) LogUtils.getLogger().info(
                "AF_ORCHARD step={} t={} index={} pos={} cane={} saplings={} hit={}", step, t, index,
                p.position(), a.count(Items.SUGAR_CANE), a.count(Items.OAK_SAPLING), p.pick(4.4, 1, false).getLocation());
        require(p.isAlive() && (step == Step.WAIT || t < 1900), "stalled or dead at " + step);
        switch (step) {
            case START -> {
                if (p.tickCount >= 100 && mc.screen == null) next(a, Step.OUT);
            }
            case OUT, RETURN -> {
                boolean out = step == Step.OUT;
                int[] point = RIVER[out ? index : RIVER.length - 1 - index];
                if (swim(a, point[0], point[1]) && ++index == RIVER.length) next(a, out ? Step.CUT : Step.ROW);
            }
            case CUT -> {
                if (a.count(Items.SUGAR_CANE) == 5) {
                    for (var root : WILD) require(mc.level.getBlockState(root).is(Blocks.SUGAR_CANE), "lost wild root");
                    next(a, Step.RETURN);
                } else if (a.mine(WILD[index].above())) {
                    if (index == 0 && a.count(Items.SUGAR_CANE) == 3) index++;
                    else a.gatherCane();
                }
                if (p.isInWater()) mc.options.keyJump.setDown(true);
            }
            case ROW -> {
                if (swim(a, 191 - Math.min(index, 3), -118)
                        && a.place(Items.SUGAR_CANE, ROW.east(4 - index)) && ++index == 5) next(a, Step.LEAVES);
            }
            case LEAVES -> {
                if (a.count(Items.OAK_SAPLING) >= 2) next(a, Step.PLANT);
                else findSaplings(a);
            }
            case PLANT -> {
                if (a.walk(187.5, -114.5) && a.place(Items.OAK_SAPLING, TREE)) next(a, Step.HOME);
            }
            case HOME -> {
                if (a.walk(193.5, -115.5)) next(a, Step.ENTER);
            }
            case ENTER -> {
                if (a.walk(193.5, -114.5)) next(a, Step.SEAL);
            }
            case SEAL -> {
                if (a.place(Items.BIRCH_PLANKS, DOOR) && a.place(Items.BIRCH_PLANKS, DOOR.above())) next(a, Step.WAIT);
            }
            case WAIT -> {
                if (ready) next(a, Step.OPEN);
                else if (takeSpare && a.select(Afterfall.SUPPRESSANT.get())) {
                    p.setXRot(-80);
                    mc.options.keyUse.setDown(true);
                }
            }
            case OPEN -> {
                if (a.mine(DOOR.above()) && a.mine(DOOR)) next(a, Step.BANK);
            }
            case BANK -> {
                if (a.walk(190.5, -115.5)) next(a, Step.HARVEST);
            }
            case HARVEST -> {
                if (a.count(Items.SUGAR_CANE) >= 4) next(a, Step.WOOD);
                else if (collect(a, Items.SUGAR_CANE)) idle = 0;
                else if (index < 5 && swim(a, 191 - Math.min(index, 3), -118)
                        && a.mine(ROW.east(4 - index).above()) && ++idle > 14) {
                    idle = 0;
                    index++;
                }
            }
            case WOOD -> {
                if (swim(a, 189, -117)) next(a, Step.FELL);
            }
            case FELL -> {
                if (index < 2) {
                    if (a.mine(TREE.above(1 - index))) index++;
                } else if (a.count(Items.OAK_LOG) == 2) next(a, Step.REPLANT);
                else collect(a, Items.OAK_LOG);
            }
            case REPLANT -> {
                if (swim(a, 188, -118) && a.place(Items.OAK_SAPLING, SECOND)) next(a, Step.UP);
            }
            case UP -> {
                if (a.walk(190.5, -115.5)) next(a, Step.BENCH);
            }
            case BENCH -> {
                if (a.walk(193.5, -115.5)) next(a, Step.COAL);
            }
            case COAL -> {
                if (a.smelt(KILN, Items.OAK_LOG, Items.CHARCOAL, 1, 1)) next(a, Step.PAPER);
            }
            case PAPER -> {
                if (a.craft(TABLE, Items.PAPER, 3, Items.SUGAR_CANE, 1, 2, 3)) next(a, Step.SUGAR);
            }
            case SUGAR -> {
                if (a.craft(TABLE, Items.SUGAR, 1, Items.SUGAR_CANE, 1)) {
                    goal = 1 + a.count(Afterfall.SUPPRESSANT.get());
                    next(a, Step.DOSE);
                }
            }
            case DOSE -> {
                if (a.craft(TABLE, Afterfall.SUPPRESSANT.get(), goal, Items.PAPER, 1)) next(a, Step.PLANKS);
            }
            case PLANKS -> {
                if (a.craft(TABLE, Items.OAK_PLANKS, 4, Items.OAK_LOG, 1)) {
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
        index = idle = 0;
        since = a.player.tickCount;
        LogUtils.getLogger().info("AF_ORCHARD next={} pos={} cane={} saplings={} logs={}", target,
                a.player.position(), a.count(Items.SUGAR_CANE), a.count(Items.OAK_SAPLING), a.count(Items.OAK_LOG));
        step = target;
    }

    private static boolean swim(WorkshopControls a, int x, int z) {
        boolean there = a.walk(x + 0.5, z + 0.5);
        if (a.player.isInWater()) a.mc.options.keyJump.setDown(true);
        return there;
    }

    private static boolean collect(WorkshopControls a, Item item) {
        var p = a.player;
        var target = a.mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(5),
                drop -> drop.getItem().is(item) && drop.getY() < p.getY() + 2.6).stream()
                .min(Comparator.comparingDouble(p::distanceToSqr));
        if (target.isEmpty()) return false;
        var drop = target.get();
        a.walk(drop.getX(), drop.getZ());
        if (p.isInWater() || drop.getY() > p.getY() + 1.5) a.mc.options.keyJump.setDown(true);
        return true;
    }

    private static void findSaplings(WorkshopControls a) {
        if (collect(a, Items.OAK_SAPLING)) return;
        require(index < CANOPY.length, "not enough sapling drops");
        int[] point = CANOPY[index];
        if (!a.walk(point[0] + 0.5, point[1] + 0.5)) return;
        var p = a.player;
        var center = p.blockPosition();
        for (var leaf : BlockPos.withinManhattan(center, 4, 5, 4)) {
            if (!a.mc.level.getBlockState(leaf).is(Blocks.OAK_LEAVES)) continue;
            a.look(leaf.getCenter());
            if (p.pick(4.4, 1, false) instanceof BlockHitResult hit && leaf.equals(hit.getBlockPos())) {
                a.mine(leaf);
                return;
            }
        }
        index++;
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
        int remaining = Infection.remaining(p);
        int pause = Infection.reserve(p);
        require(p.isAlive() && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && Infection.enabled()
                && level.getDifficulty() == Difficulty.NORMAL && rules.getInt(GameRules.RULE_RANDOMTICKING) == 3
                && rules.getBoolean(GameRules.RULE_DAYLIGHT) && rules.getBoolean(GameRules.RULE_DOMOBSPAWNING),
                "expected Normal Survival and natural growth");
        if (step == Step.LOAD) {
            if (p.tickCount < 100) return;
            require(playerId.equals(p.getUUID()) && cargo.equals(bag.save(new ListTag())) && remaining == active
                    && Math.abs(reserve - pause - p.tickCount / 20) <= 2, "reload changed supply or infection");
            checkPlantings(level);
            LogUtils.getLogger().info("AF_ORCHARD PASS active={} reserve={} ticks={}", remaining, pause, p.tickCount);
            step = Step.DONE;
            return;
        }
        if (playerId == null) {
            require(level.getSeed() == 3770 && OutbreakCalendar.day(level.getDayTime()) == 11
                    && RegionalOutbreak.get(level).report(level.getSeed(), District.at(52, 34)).stage() == District.Stage.OFFLINE
                    && remaining > 0 && pause > 0 && bag.countItem(dose) == 1 && bag.countItem(Items.OAK_PLANKS) == 1
                    && level.getBlockState(TABLE).is(Blocks.CRAFTING_TABLE) && level.getBlockState(KILN).is(Blocks.FURNACE)
                    && level.isEmptyBlock(TREE) && level.isEmptyBlock(SECOND), "expected a completed Day 11 garden");
            for (var item : new Item[] {Items.PAPER, Items.SUGAR_CANE, Items.SUGAR, Items.CHARCOAL,
                    Items.OAK_SAPLING, Items.OAK_LOG}) require(bag.countItem(item) == 0, "supplied " + item);
            for (int i = 0; i < 5; i++) require(level.isEmptyBlock(ROW.east(i)), "occupied bank");
            playerId = p.getUUID();
            start = p.tickCount;
            budget = remaining + pause;
            LogUtils.getLogger().info("AF_ORCHARD start active={} reserve={} clock={}", remaining, pause, level.getDayTime());
        }
        int elapsed = p.tickCount - start;
        require(remaining > 0 && elapsed < 60000, "outside the two-dose window");
        if (step == Step.WAIT && !ready && p.tickCount >= nextObservation) {
            if (nextObservation == 0) {
                require(level.getBlockState(TREE).is(Blocks.OAK_SAPLING) && bag.countItem(Items.OAK_SAPLING) >= 1
                        && bag.countItem(Items.SUGAR_CANE) == 0 && bag.countItem(Items.OAK_LOG) == 0
                        && level.getBlockState(DOOR).is(Blocks.BIRCH_PLANKS)
                        && level.getBlockState(DOOR.above()).is(Blocks.BIRCH_PLANKS), "missing planting or shelter");
            }
            takeSpare = pause == 0 && bag.countItem(dose) == 1;
            if (takeSpare) return;
            int growth = 0;
            for (int i = 0; i < 5; i++) {
                var root = ROW.east(i);
                require(level.getBlockState(root).is(Blocks.SUGAR_CANE), "lost cane " + root);
                for (int j = 1; j <= 2; j++) if (level.getBlockState(root.above(j)).is(Blocks.SUGAR_CANE)) growth++;
            }
            boolean tree = level.getBlockState(TREE).is(Blocks.OAK_LOG) && level.getBlockState(TREE.above()).is(Blocks.OAK_LOG);
            long clock = level.getDayTime() % 24000;
            LogUtils.getLogger().info("AF_ORCHARD elapsed={} clock={} growth={} tree={} reserve={} spare={}",
                    elapsed, clock, growth, tree, pause, bag.countItem(dose));
            if (growth >= 4 && tree && pause > 100 && clock > 1200 && clock < 10600) {
                ready = true;
                return;
            }
            int ticks = Math.min(1600, pause * 20);
            require(ticks > 0, "protection spent");
            nextObservation = p.tickCount + ticks + 1;
            server.tickRateManager().requestGameToSprint(ticks);
        }
        if (step == Step.VERIFY && bag.countItem(Items.OAK_PLANKS) == 4) {
            var stats = p.getStats();
            int used = 2 - bag.countItem(dose);
            require(used >= 0 && used <= 1 && pause > 10
                    && Math.abs(budget + used * Infection.DOSE - remaining - pause - elapsed / 20) <= 2,
                    "unexpected treatment cost");
            require(stats.getValue(Stats.BLOCK_MINED.get(Blocks.OAK_LOG)) == 9
                    && stats.getValue(Stats.BLOCK_MINED.get(Blocks.OAK_LEAVES)) > 3
                    && stats.getValue(Stats.ITEM_CRAFTED.get(Items.CHARCOAL)) == 4
                    && stats.getValue(Stats.ITEM_CRAFTED.get(Items.PAPER)) == 6
                    && stats.getValue(Stats.ITEM_CRAFTED.get(Items.SUGAR)) == 4
                    && stats.getValue(Stats.ITEM_CRAFTED.get(dose)) == 4
                    && bag.countItem(Items.PAPER) == 2 && bag.countItem(Items.OAK_LOG) == 0
                    && bag.countItem(Items.SUGAR) == 0 && bag.countItem(Items.CHARCOAL) == 0, "production mismatch");
            checkPlantings(level);
            cargo = bag.save(new ListTag());
            active = remaining;
            reserve = pause;
            LogUtils.getLogger().info("AF_ORCHARD saved day={} elapsed={} paper=2 oakPlanks=4 doses={} spent={} health={} food={} reserve={}",
                    OutbreakCalendar.day(level.getDayTime()), elapsed, bag.countItem(dose), used,
                    p.getHealth(), p.getFoodData().getFoodLevel(), pause);
            step = Step.LEAVE;
        }
    }

    private static void checkPlantings(Level level) {
        for (int i = 0; i < 5; i++) require(level.getBlockState(ROW.east(i)).is(Blocks.SUGAR_CANE), "row lost");
        require(level.getBlockState(SECOND).is(Blocks.OAK_SAPLING) || level.getBlockState(SECOND).is(Blocks.OAK_LOG),
                "second planting lost");
        require(level.getBlockState(new BlockPos(196, 63, -118)).is(Blocks.SUGAR_CANE), "garden root lost");
    }

    private static void require(boolean pass, String reason) {
        if (!pass) throw new IllegalStateException("AF_ORCHARD " + reason);
    }
}
