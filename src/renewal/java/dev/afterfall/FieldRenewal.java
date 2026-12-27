package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.nbt.ListTag;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Follow a surveyed path from the village to cane on the far bank in a copy of the Day 9 save. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FieldRenewal {
    private enum Step { TITLE, START, EXIT, DESCEND, HOUSE, LOGS, PLANKS, TABLE, PLACE, STICKS, PICK, WALL,
        TABLE_SIDE, KILN, FIRE, COAL, PACK, TRAIL, SHORE, HARVEST, EAST, CUT, RETURN, BENCH, PAPER, SUGAR, DOSES, USE, LEAVE, REOPEN, LOADING, DONE }
    private static final BlockPos DOOR = new BlockPos(49, 74, 44);
    private static final BlockPos TABLE = new BlockPos(52, 64, -7);
    private static final BlockPos KILN = new BlockPos(53, 64, -8);
    private static final BlockPos BANK = new BlockPos(191, 64, -117);
    private static final int[][] HILL = {{50,40}, {48,39}, {48,32}, {52,31}, {52,20}, {48,19}, {48,0}};
    private static final int[][] TRAIL = {{54,-5}, {50,-6}, {53,-14}, {58,-15}, {66,-30}, {70,-35},
            {82,-73}, {111,-102}, {126,-107}, {133,-101}, {163,-101}, {167,-105}, {172,-114},
            {181,-118}, {190,-118}, {192,-117}};
    private static final int[] LOG_HEIGHTS = {65, 64, 66, 67, 68};
    private static final int[][] WALL_HEIGHTS = {{65, 64, 66, 67}, {65, 64}, {65, 64, 66, 67}};
    private static volatile Step step = Step.TITLE;
    private static int since;
    private static int column;
    private static int row;
    private static boolean collecting;
    private static int point;
    private static int started;
    private static int initial;
    private static int paused;
    private static int savedReserve;
    private static ListTag cargo;
    private static UUID id;

    private FieldRenewal() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() != null) return;
        if (step == Step.TITLE && mc.screen instanceof TitleScreen) {
            step = Step.START;
            mc.createWorldOpenFlows().openWorld("journey", () -> { throw new IllegalStateException("AF_WORKSHOP load"); });
            return;
        }
        if (step == Step.REOPEN && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            step = Step.LOADING;
            mc.createWorldOpenFlows().openWorld("journey", () -> { throw new IllegalStateException("AF_WORKSHOP reopen"); });
            return;
        }
        if (step == Step.LOADING || step == Step.REOPEN) return;
        var p = mc.player;
        if (p == null || mc.gameMode == null || mc.level == null) return;
        var a = new WorkshopControls(mc);
        int t = p.tickCount - since;
        if (t % 100 == 0) LogUtils.getLogger().info(
                "AF_WORKSHOP step={} ticks={} pos={} hand={} row={} column={} point={} cane={} hit={} menu={}",
                step, t, p.position(), p.getMainHandItem(), row, column, point, a.count(Items.SUGAR_CANE),
                p.pick(4.4, 1, false).getLocation(), p.containerMenu.getClass().getSimpleName());
        require(p.isAlive() && t < (step == Step.TRAIL ? 2400 : 850), "stuck or dead at " + step + " " + p.position());
        switch (step) {
            case START -> {
                if (p.tickCount >= 100 && mc.screen == null && a.walk(48.45, 44.5)) next(Step.EXIT);
            }
            case EXIT -> {
                if (!mc.level.getBlockState(DOOR).getValue(DoorBlock.OPEN)) a.interact(DOOR.above());
                else if (a.walk(50.45, 44.5)) next(Step.DESCEND);
            }
            case DESCEND -> follow(a, HILL, Step.HOUSE);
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
                if (a.walk(53.5, -6.5)) next(Step.KILN);
            }
            case KILN -> {
                if (a.craft(TABLE, Items.FURNACE, 1, Items.COBBLESTONE, 1,2,3,4,6,7,8,9)) {
                    a.close();
                    next(Step.FIRE);
                }
            }
            case FIRE -> {
                if (a.place(Items.FURNACE, KILN)) next(Step.COAL);
            }
            case COAL -> {
                if (a.smelt(KILN, Items.OAK_LOG, Items.CHARCOAL, 2, 2)) next(Step.PACK);
            }
            case PACK -> {
                if (a.craft(null, Items.CRAFTING_TABLE, 1, Items.OAK_PLANKS, 1,2,3,4)) next(Step.TRAIL);
            }
            case TRAIL -> follow(a, TRAIL, Step.SHORE);
            case SHORE -> {
                // Step off the raised bank so its edge does not hide the base of the second plant.
                if (a.walk(192.5, -117.5) && p.onGround() && p.getY() < 63.5) next(Step.HARVEST);
            }
            case HARVEST -> {
                if (a.count(Items.SUGAR_CANE) >= 4) next(Step.EAST);
                else if (a.mine(new BlockPos(192, 64, -119)) && a.mine(new BlockPos(192, 63, -119))
                        && a.mine(new BlockPos(193, 64, -118)) && a.mine(new BlockPos(193, 63, -118))) {
                    a.gatherCane();
                }
            }
            case EAST -> {
                if (a.walk(195.5, -116.5)) next(Step.CUT);
                if (p.isInWater()) mc.options.keyJump.setDown(true);
            }
            case CUT -> {
                if (a.count(Items.SUGAR_CANE) >= 5) next(Step.RETURN);
                else if (a.mine(new BlockPos(196, 64, -118))) a.gatherCane();
            }
            case RETURN -> {
                if (a.walk(193.5, -116.5)) next(Step.BENCH);
                if (p.isInWater()) mc.options.keyJump.setDown(true);
            }
            case BENCH -> {
                if (a.place(Items.CRAFTING_TABLE, BANK)) next(Step.PAPER);
            }
            case PAPER -> {
                if (a.craft(BANK, Items.PAPER, 3, Items.SUGAR_CANE, 1,2,3)) next(Step.SUGAR);
            }
            case SUGAR -> {
                if (a.craft(BANK, Items.SUGAR, 2, Items.SUGAR_CANE, 1)) next(Step.DOSES);
            }
            case DOSES -> {
                if (a.craft(BANK, Afterfall.SUPPRESSANT.get(), 2, Items.PAPER, 1)) {
                    a.close();
                    next(Step.USE);
                }
            }
            case USE -> {
                if (a.count(Afterfall.SUPPRESSANT.get()) == 2 && a.select(Afterfall.SUPPRESSANT.get())) {
                    p.setXRot(-80);
                    mc.options.keyUse.setDown(true);
                }
            }
            case LEAVE -> {
                step = Step.REOPEN;
                mc.level.disconnect();
                mc.disconnect(new TitleScreen());
                mc.setScreen(new TitleScreen());
            }
            case DONE -> {
                mc.level.disconnect();
                mc.disconnect(new TitleScreen());
                mc.stop();
            }
            default -> {}
        }
    }

    private static void follow(WorkshopControls a, int[][] route, Step after) {
        if (a.walk(route[point][0] + 0.5, route[point][1] + 0.5) && ++point == route.length) {
            point = 0;
            next(after);
        }
        if (a.player.isInWater()) a.mc.options.keyJump.setDown(true);
    }

    private static void salvage(WorkshopControls a) {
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
        LogUtils.getLogger().info("AF_WORKSHOP next={} tick={} pos={}", to, since, Minecraft.getInstance().player.position());
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || server.getPlayerList().getPlayers().isEmpty() || step == Step.DONE) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        var level = player.serverLevel();
        var inventory = player.getInventory();
        var dose = Afterfall.SUPPRESSANT.get();
        int left = Infection.remaining(player);
        int reserve = Infection.reserve(player);
        require(player.isAlive() && left > 0 && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && OutbreakCalendar.day(level.getDayTime()) == 9, "invalid Survival state");
        if (step == Step.LEAVE || step == Step.REOPEN) return;
        if (step == Step.LOADING) {
            if (player.tickCount < 100) return;
            require(id.equals(player.getUUID()) && cargo.equals(inventory.save(new ListTag()))
                    && left == paused && Math.abs(savedReserve - reserve - player.tickCount / 20) <= 2
                    && inventory.countItem(dose) == 1
                    && level.getBlockState(new BlockPos(196, 63, -118)).is(Blocks.SUGAR_CANE),
                    "renewal lost across reload");
            LogUtils.getLogger().info("AF_WORKSHOP PASS active={} reserve={} spare=1 ticks={}", left, reserve, player.tickCount);
            step = Step.DONE;
            return;
        }
        if (initial == 0) {
            var data = RegionalOutbreak.get(level);
            var home = District.at(52, 34);
            require(level.getSeed() == 3770 && reserve == 0 && left < 500 && data.posted(home)
                    && data.report(level.getSeed(), home).stage() == District.Stage.OFFLINE
                    && data.remaining(level.getSeed(), home, DistrictService.HOSPITAL) == 0, "wrong start");
            for (var stack : inventory.items) {
                require(stack.isEmpty() || stack.is(Items.BREAD) || stack.is(Items.APPLE) || stack.is(Items.POTATO),
                        "unexpected starting gear " + stack);
            }
            id = player.getUUID();
            initial = left;
            started = player.tickCount;
            LogUtils.getLogger().info("AF_WORKSHOP start active={} slots={}", initial, inventory.save(new ListTag()).size());
        }
        if (reserve == 0) return;
        if (paused == 0) {
            paused = left;
            require(step == Step.USE && reserve >= Infection.DOSE - 1
                    && Math.abs(initial - left - (player.tickCount - started) / 20) <= 2, "wrong clock");
        }
        require(paused == left && inventory.countItem(dose) == 1, "renewal changed");
        if (reserve > Infection.DOSE - 3) return;
        var stats = player.getStats();
        require(stats.getValue(Stats.BLOCK_MINED.get(Blocks.OAK_LOG)) == 7
                && stats.getValue(Stats.BLOCK_MINED.get(Blocks.COBBLESTONE)) == 8
                && stats.getValue(Stats.ITEM_CRAFTED.get(Items.CHARCOAL)) == 2
                && stats.getValue(Stats.ITEM_CRAFTED.get(Items.PAPER)) == 3
                && stats.getValue(Stats.ITEM_CRAFTED.get(Items.SUGAR)) == 2
                && stats.getValue(Stats.ITEM_CRAFTED.get(dose)) == 2
                && level.getBlockState(new BlockPos(196, 63, -118)).is(Blocks.SUGAR_CANE), "supply accounting");
        LogUtils.getLogger().info("AF_WORKSHOP renewed active={} reserve={} spare=1 ticks={} health={} food={} walkedCm={}",
                left, reserve, player.tickCount - started, player.getHealth(), player.getFoodData().getFoodLevel(),
                stats.getValue(Stats.CUSTOM.get(Stats.WALK_ONE_CM)));
        savedReserve = reserve;
        cargo = inventory.save(new ListTag());
        step = Step.LEAVE;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_WORKSHOP " + reason);
    }
}
