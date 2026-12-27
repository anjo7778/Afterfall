package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.fml.ModList;

/** Observe the actual player and district. Accelerate loaded ticks only during the daytime wait. */
final class FieldWatch {
    private final EnumSet<District.Stage> stages = EnumSet.noneOf(District.Stage.class);
    private final District district = District.at(52, 34);
    private final BlockPos chest = new BlockPos(46, 74, 43);
    private UUID id;
    private ListTag cargo;
    private final Map<Item, Integer> rations = new HashMap<>();
    private final Map<Item, Integer> consumed = new HashMap<>();
    private int slept;
    private int dawn;
    private District.Stage previousStage;
    private int peak;
    private OptionalInt endWater;
    private int endFood;
    private float endHealth;
    private long lastTime;
    private boolean sleeping;
    final FieldWater fountain = new FieldWater();
    private boolean noon;
    private boolean sprinted;
    private int ticks;

    // Potatoes are also placeable. The generic item-use stat can exceed meals eaten.
    void consumed(ItemStack before, ItemStack after) {
        Item item = before.getItem();
        if (!FieldWater.RATIONS.contains(item)) return;
        require((after.isEmpty() || after.is(item)) && before.getCount() == after.getCount() + 1,
                "unexpected meal result " + item);
        consumed.merge(item, 1, Integer::sum);
    }

    boolean tick(ServerPlayer player, int meals) {
        var level = player.serverLevel();
        var rules = level.getGameRules();
        var data = RegionalOutbreak.get(level);
        long time = level.getDayTime();
        int day = Math.toIntExact(OutbreakCalendar.day(time));
        long clock = time % 24000;
        require(++ticks < 200000 && player.isAlive() && player.getFoodData().getFoodLevel() > 0
                && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && rules.getBoolean(GameRules.RULE_DOMOBSPAWNING) && Infection.enabled(), "invalid Survival state");
        if (id == null) {
            require(level.getDifficulty() == Difficulty.NORMAL && day == 1 && data.posted(district)
                    && data.remaining(level.getSeed(), district, DistrictService.HOSPITAL) == (FieldBite.ENABLED ? 0 : 1), "hospital history");
            id = player.getUUID();
            cargo = player.getInventory().save(new ListTag());
            require(!cargo.isEmpty(), "no supplies");
            for (Item item : FieldWater.RATIONS) {
                int count = player.getInventory().countItem(item) + (item == Items.BREAD ? meals : 0);
                rations.put(item, count);
            }
            LogUtils.getLogger().info("AF_FIELD supplies={}", rations);
            checkChest(player);
        } else if (time != lastTime + 1) {
            require(sleeping && clock < 5 && day == dawn + 1, "calendar changed without sleep");
            slept++;
        }
        lastTime = time;
        sleeping = player.isSleeping();
        if (ticks % 200 == 1) {
            int monsters = level.getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(80)).size();
            peak = Math.max(peak, monsters);
        }
        // Several civilian losses between bulletins can shorten a stage to a few ticks.
        var stage = data.report(level.getSeed(), district).stage();
        if (stage != previousStage) {
            require(previousStage == null || stage.ordinal() > previousStage.ordinal(), "district recovered");
            stages.add(stage);
            previousStage = stage;
            LogUtils.getLogger().info("AF_FIELD transition day={} clock={} stage={}", day, clock, stage);
        }
        if (day != dawn && clock >= 80) {
            require(day == dawn + 1 && slept == day - 1, "missed dawn");
            dawn = day;
            sprinted = false;
            noon = !FieldWater.ENABLED;
            var water = Hydration.read(player);
            require(water.isPresent() == ModList.get().isLoaded("thirstwastaken2"), "unexpected water profile");
            fountain.checkpoint(day, water);
            LogUtils.getLogger().info("AF_FIELD day={} water={}", day, water);
            LogUtils.getLogger().info("AF_FIELD day={} stage={} health={} food={} nights={} ticks={} peakMonsters={}",
                    dawn, stage, player.getHealth(), player.getFoodData().getFoodLevel(), slept, ticks, peak);
            if (dawn == 9) {
                require(stage == District.Stage.OFFLINE && stages.size() == District.Stage.values().length,
                        "did not see all stages");
                endWater = water;
                endFood = player.getFoodData().getFoodLevel();
                endHealth = player.getHealth();
                if (FieldWater.ENABLED) cargo = player.getInventory().save(new ListTag());
                verify(player);
                return true;
            }
        }
        if (dawn == day && !noon && clock >= 6200) {
            noon = true;
            sprinted = false;
            fountain.checkpoint(day, Hydration.read(player));
        }
        int until = noon ? 12580 : 6200;
        if (dawn == day && !fountain.travelling(player) && !sprinted && clock < until) {
            sprinted = true;
            level.getServer().tickRateManager().requestGameToSprint((int) (until - clock));
        }
        require(clock < 15000, "failed to sleep on night " + day);
        return false;
    }

    void verify(ServerPlayer player) {
        var level = player.serverLevel();
        var data = RegionalOutbreak.get(level);
        require(data.day() == 9 && data.posted(district)
                && data.report(level.getSeed(), district).stage() == District.Stage.OFFLINE, "district reset");
        for (var service : DistrictService.values()) {
            require(data.remaining(level.getSeed(), district, service) == 0, "service restocked " + service);
        }
        var stats = player.getStats();
        int awake = stats.getValue(Stats.CUSTOM.get(Stats.TIME_SINCE_REST));
        require(stats.getValue(Stats.CUSTOM.get(Stats.SLEEP_IN_BED)) == 8
                && Fatigue.at(awake, AfterfallConfig.FATIGUE_MINUTES.get()) == Fatigue.RESTED,
                "failed to rest");
        if (!FieldBite.ENABLED) {
            require(stats.getValue(Stats.BLOCK_MINED.get(Blocks.GRASS_BLOCK)) == 9
                    && stats.getValue(Stats.ITEM_USED.get(Items.DIRT)) == 9, "gathering or building mismatch");
        }
        rations.forEach((item, start) -> {
            int eaten = consumed.getOrDefault(item, 0);
            int left = player.getInventory().countItem(item);
            require(left + eaten == start && stats.getValue(Stats.ITEM_USED.get(item)) >= eaten,
                    "ration mismatch " + item);
            LogUtils.getLogger().info("AF_FIELD ration={} start={} eaten={} left={}", item, start, eaten, left);
        });
        require(player.isAlive() && id.equals(player.getUUID()) && player.getHealth() == endHealth
                && player.getFoodData().getFoodLevel() == endFood, "character changed");
        var water = Hydration.read(player);
        require(water.isPresent() == endWater.isPresent()
                && water.orElse(0) <= endWater.orElse(0)
                && endWater.orElse(0) - water.orElse(0) <= 1, "hydration changed across reload");
        LogUtils.getLogger().info("AF_FIELD verify health={} food={} water={} inventorySlots={} awakeTicks={}",
                player.getHealth(), player.getFoodData().getFoodLevel(), water, cargo.size(), awake);
        require(cargo.equals(player.getInventory().save(new ListTag())), "inventory changed");
        checkChest(player);
    }

    private void checkChest(ServerPlayer player) {
        require(player.serverLevel().getBlockEntity(chest) instanceof ChestBlockEntity box
                && box.getLootTable() == null && box.isEmpty(), "chest replenished");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_FIELD " + reason);
    }
}
