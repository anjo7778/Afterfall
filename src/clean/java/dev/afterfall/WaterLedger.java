package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.effect.ThirstEffects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/** Observe real gameplay. Advance loaded ticks only while sheltered between trips. */
final class WaterLedger {
    static final boolean RAW = Boolean.getBoolean("afterfall.untreated");
    static final BlockPos TABLE = new BlockPos(52, 64, -7);
    static final BlockPos KILN = new BlockPos(41, 63, -5);
    static final BlockPos DOOR = new BlockPos(54, 65, -10);

    static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_CLEAN " + reason);
    }

    volatile boolean fetch;
    volatile int finished;
    private int ticks;
    private int day;
    private int noon;
    private boolean sprinted;
    private boolean sleeping;
    private long lastTime;
    private int nights;
    private int bedStarts;
    private int filled;
    private int boiled;
    private int illnesses;
    private int poison;
    private boolean sick;
    private boolean poisoned;
    private int lowWater = 20;
    private float lowHealth = 20;
    private int before;
    private int lastDrink;
    private UUID id;
    private int finalWater;
    private int finalReserve;
    private float health;
    private int food;
    private ListTag cargo;

    void consumed(ServerPlayer p, ItemStack bottle, ItemStack result) {
        int grade = ThirstApi.purity(bottle);
        require(!ThirstApi.isSalt(bottle) && (RAW ? grade < 2 : grade == 2), "wrong drinking grade " + grade);
        require(result.is(Items.GLASS_BOTTLE) && result.getCount() == 1, "missing glass");
        require(p.position().distanceToSqr(KILN.getCenter()) >= 100, "drank before carrying");
        require(filled == finished + 1 && boiled == (RAW ? 0 : filled), "incomplete water journey");
        lastDrink = p.tickCount;
        finished++;
        fetch = false;
        LogUtils.getLogger().info("AF_CLEAN consumed={} grade={} distance={} waterBefore={}",
                finished, grade, p.position().distanceTo(KILN.getCenter()), before);
    }

    boolean tick(ServerPlayer p, boolean resting) {
        var world = p.serverLevel();
        long time = world.getDayTime();
        int clock = (int) (time % 24000);
        int today = Math.toIntExact(OutbreakCalendar.day(time));
        require(++ticks < 150000 && p.isAlive() && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && world.getDifficulty() == Difficulty.NORMAL && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING),
                "invalid Survival state at tick " + p.tickCount + " hp " + p.getHealth() + " step day " + today);
        if (id == null) {
            require(today == 1 && p.getInventory().isEmpty(), "not a fresh start");
            id = p.getUUID();
        } else if (time != lastTime + 1) {
            require(sleeping && clock < 5 && today == day + 1, "unexpected clock jump");
            nights++;
        }
        lastTime = time;
        sleeping = p.isSleeping();
        int water = ThirstApi.thirst(p);
        if (p.tickCount > 10) lowWater = Math.min(lowWater, water);
        lowHealth = Math.min(lowHealth, p.getHealth());
        if (p.hasEffect(ThirstEffects.UPSET_STOMACH) && !sick) illnesses++;
        if (p.hasEffect(MobEffects.POISON) && !poisoned) poison++;
        sick = p.hasEffect(ThirstEffects.UPSET_STOMACH);
        poisoned = p.hasEffect(MobEffects.POISON);
        if (p.getMainHandItem().is(Items.POTION)) {
            var bottle = p.getMainHandItem();
            int grade = ThirstApi.purity(bottle);
            require(!ThirstApi.isSalt(bottle) && grade >= 0 && grade <= 2, "invalid bottle");
            if (grade < 2 && filled == finished) {
                filled++;
                LogUtils.getLogger().info("AF_CLEAN fill={} sourceGrade={} tick={}", filled, grade, p.tickCount);
            } else if (grade == 2 && boiled == finished) {
                require(!RAW && filled == finished + 1, "untracked furnace input");
                boiled++;
            }
            if (lastDrink != p.tickCount) before = water;
        }
        if (lastDrink > 0 && p.tickCount == lastDrink + 2) {
            require(p.getInventory().countItem(Items.GLASS_BOTTLE) == 3 && (before >= 19 || water > before),
                    "bottle or hydration did not return");
            LogUtils.getLogger().info("AF_CLEAN water={} reserve={} glass=3 sick={} poisoned={}",
                    water, ThirstApi.quenched(p), sick, poisoned);
        }
        if (today > day && clock >= 80) {
            require(today == day + 1 && nights == today - 1, "skipped a night");
            day = today;
            noon = 0;
            sprinted = false;
            require(Hydration.read(p).orElse(-1) == water, "report mismatch");
            LogUtils.getLogger().info("AF_CLEAN day={} water={} reserve={} hp={} food={} illness={} poison={} drinks={}",
                    day, water, ThirstApi.quenched(p), p.getHealth(), p.getFoodData().getFoodLevel(), illnesses, poison, finished);
            if (day == 9) {
                health = p.getHealth();
                food = p.getFoodData().getFoodLevel();
                finalWater = water;
                finalReserve = ThirstApi.quenched(p);
                cargo = p.getInventory().save(new ListTag());
                // Entering bed and advancing to dawn are different events. Check the exact dawn count
                // from the observed clock jumps, and preserve the actual entry statistic on reload.
                bedStarts = p.getStats().getValue(Stats.CUSTOM.get(Stats.SLEEP_IN_BED));
                require(nights == 8 && bedStarts >= nights, "incomplete sleep history");
                LogUtils.getLogger().info("AF_CLEAN nights={} bedStarts={}", nights, bedStarts);
                verify(p);
                return true;
            }
        }
        require(clock < 15000, "missed bedtime");
        if (!resting || day != today || fetch) return false;
        if (noon == 0 && clock >= 6200) {
            noon = 1;
            sprinted = false;
        }
        int until = noon == 0 ? 6200 : 12580;
        if (!sprinted && clock < until) {
            if (water <= 14 && p.tickCount - lastDrink > 150) {
                fetch = true;
            } else {
                sprinted = true;
                world.getServer().tickRateManager().requestGameToSprint(until - clock);
            }
        }
        return false;
    }

    void verify(ServerPlayer p) {
        var bag = p.getInventory();
        var stats = p.getStats();
        var world = p.serverLevel();
        int water = ThirstApi.thirst(p);
        int reserve = ThirstApi.quenched(p);
        require(id.equals(p.getUUID()) && p.isAlive() && p.getHealth() == health && p.getFoodData().getFoodLevel() == food
                && cargo.equals(bag.save(new ListTag())), "player changed");
        require(water <= finalWater && reserve <= finalReserve && finalWater + finalReserve - water - reserve <= 1,
                "water changed");
        require(finished >= 8 && filled == finished && boiled == (RAW ? 0 : finished)
                && bag.countItem(Items.GLASS_BOTTLE) == 3 && bag.countItem(Items.POTION) == 0, "bottle chain");
        require(RAW || (illnesses == 0 && poison == 0 && lowWater > 0), "unsafe clean route");
        require(stats.getValue(Stats.BLOCK_MINED.get(Blocks.OAK_LOG)) == 7
                && stats.getValue(Stats.BLOCK_MINED.get(Blocks.COBBLESTONE)) == 8
                && stats.getValue(Stats.BLOCK_MINED.get(Blocks.SAND)) == 3
                && stats.getValue(Stats.ITEM_CRAFTED.get(Items.GLASS_BOTTLE)) == 3
                && stats.getValue(Stats.CUSTOM.get(Stats.SLEEP_IN_BED)) == bedStarts, "resource or sleep stats");
        require(world.getBlockState(TABLE).is(Blocks.CRAFTING_TABLE)
                && world.getBlockEntity(KILN) instanceof FurnaceBlockEntity, "lost workshop");
        var box = (FurnaceBlockEntity) world.getBlockEntity(KILN);
        require(box.getItem(0).isEmpty() && box.getItem(2).isEmpty(), "unfinished furnace");
        require(bag.countItem(Items.OAK_PLANKS) == 16 - boiled
                && (box.getItem(1).isEmpty() || box.getItem(1).is(Items.OAK_PLANKS)), "fuel mismatch");
        var district = District.at(p.getBlockX(), p.getBlockZ());
        require(RegionalOutbreak.get(world).report(world.getSeed(), district).stage() == District.Stage.OFFLINE,
                "district open");
        LogUtils.getLogger().info("AF_CLEAN verify day=9 ticks={} hp={} food={} water={} reserve={} minWater={} minHealth={} illness={} poison={} filled={} boiled={} drinks={} planks={} fuelSlot={}",
                ticks, health, food, water, reserve, lowWater, lowHealth, illnesses, poison, filled, boiled, finished,
                bag.countItem(Items.OAK_PLANKS), box.getItem(1).getCount());
    }
}
