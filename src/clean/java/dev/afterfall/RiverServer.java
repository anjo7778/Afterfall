package dev.afterfall;

import static dev.afterfall.WaterLedger.*;
import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.effect.ThirstEffects;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Server observer for two real connections. The snapshot is an expectation, never a source of player data. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class RiverServer {
    private static final Path EXPECTED = Path.of("before-stop.nbt");
    private static final int PASS = Integer.getInteger("afterfall.riverPass", 0);
    private static final WaterLedger journey = new WaterLedger();
    private static int ticks;
    private static int inside;
    private static boolean closed;
    private static boolean rawFill;
    private static int carried;
    private static int before;
    private static int reserve;
    private static int drank;
    private static int complete;

    private RiverServer() {}

    @SubscribeEvent
    public static void drink(LivingEntityUseItemEvent.Finish event) {
        if (PASS == 0 || !(event.getEntity() instanceof ServerPlayer p) || !event.getItem().is(Items.POTION)) return;
        if (PASS == 1) {
            require(!closed, "used the restart bottle early");
            journey.consumed(p, event.getItem(), event.getResultStack());
            send(p, "drank");
        } else {
            require(carried > 0 && drank == 0 && pure(event.getItem()) && event.getResultStack().is(Items.GLASS_BOTTLE)
                    && event.getResultStack().getCount() == 1, "unexpected restart drink");
            drank = p.tickCount;
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (PASS == 0) return;
        var server = event.getServer();
        if (++ticks == 1) {
            require(server.overworld().getSeed() == 3770 && server.getMaxPlayers() == 1, "wrong profile");
            server.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, server);
            LogUtils.getLogger().info("AF_RIVER ready {}", PASS);
        }
        var players = server.getPlayerList().getPlayers();
        if (complete != 0) {
            require(ticks - complete < 500, "client did not confirm");
            if (players.isEmpty()) {
                LogUtils.getLogger().info("AF_RIVER server PASS {}", PASS);
                server.halt(false);
            }
            return;
        }
        if (players.isEmpty()) return;
        var p = players.getFirst();
        var world = p.serverLevel();
        require(p.isAlive() && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && !p.hasPermissions(2)
                && world.getDifficulty() == Difficulty.NORMAL && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING),
                "invalid dedicated Survival state");
        if (PASS == 2) {
            if (p.tickCount == 100) checkRestart(p);
            if (drank > 0 && p.tickCount == drank + 10) {
                int water = ThirstApi.thirst(p);
                int buffer = ThirstApi.quenched(p);
                var bag = p.getInventory();
                require(water == Math.min(20, before + 6) && buffer == reserve + 2
                        && Hydration.read(p).orElse(-1) == water && !p.hasEffect(MobEffects.POISON)
                        && !p.hasEffect(ThirstEffects.UPSET_STOMACH)
                        && bag.countItem(Items.POTION) == 0 && bag.countItem(Items.GLASS_BOTTLE) == 3, "restarted drink");
                LogUtils.getLogger().info("AF_RIVER restored drink={} -> {} reserve={} -> {} glass=3", before, water, reserve, buffer);
                finish(p);
            }
            require(p.tickCount < 800, "no restart drink");
            return;
        }
        if (!closed) {
            boolean home = p.getX() >= 55 && p.getZ() < -9 && p.getY() >= 65
                    && !world.getBlockState(DOOR).getValue(DoorBlock.OPEN);
            inside = home ? inside + 1 : 0;
            boolean fetching = journey.fetch;
            if (journey.tick(p, inside >= 12)) {
                closed = true;
                send(p, "stock");
            } else if (!fetching && journey.fetch) send(p, "fetch");
            return;
        }
        // One additional trip after closure. Keep the filled bottle through both process exits.
        var hand = p.getMainHandItem();
        if (hand.is(Items.POTION) && !ThirstApi.isSalt(hand) && ThirstApi.purity(hand) == 1) rawFill = true;
        if (pure(hand) && p.position().distanceToSqr(KILN.getCenter()) >= 100 && ++carried == 10) {
            require(rawFill && p.getInventory().countItem(Items.OAK_PLANKS) == 15 - journey.finished,
                    "unverified final fill or fuel");
            var expected = snapshot(p);
            expected.putInt("water", ThirstApi.thirst(p));
            expected.putInt("reserve", ThirstApi.quenched(p));
            NbtIo.write(expected, EXPECTED);
            LogUtils.getLogger().info("AF_RIVER saved grade=2 water={} reserve={} hp={} food={} glass=2 drinks={}",
                    ThirstApi.thirst(p), ThirstApi.quenched(p), p.getHealth(), p.getFoodData().getFoodLevel(), journey.finished);
            finish(p);
        }
    }

    private static CompoundTag snapshot(ServerPlayer p) {
        var world = p.serverLevel();
        var bag = p.getInventory();
        var area = District.at(p.getBlockX(), p.getBlockZ());
        require(OutbreakCalendar.day(world.getDayTime()) == 9
                && RegionalOutbreak.get(world).report(world.getSeed(), area).stage() == District.Stage.OFFLINE
                && world.getBlockState(TABLE).is(Blocks.CRAFTING_TABLE)
                && world.getBlockEntity(KILN) instanceof FurnaceBlockEntity
                && pure(p.getMainHandItem()) && bag.countItem(Items.POTION) == 1
                && bag.countItem(Items.GLASS_BOTTLE) == 2 && !p.hasEffect(ThirstEffects.UPSET_STOMACH)
                && !p.hasEffect(MobEffects.POISON) && Hydration.read(p).orElse(-1) == ThirstApi.thirst(p),
                "invalid day 9 save");
        var furnace = (FurnaceBlockEntity) world.getBlockEntity(KILN);
        require(furnace.getItem(0).isEmpty() && furnace.getItem(2).isEmpty(), "unfinished boil");
        var record = new CompoundTag();
        record.putUUID("player", p.getUUID());
        record.put("inventory", bag.save(new ListTag()));
        record.putFloat("health", p.getHealth());
        record.putInt("food", p.getFoodData().getFoodLevel());
        record.putInt("sleeps", p.getStats().getValue(Stats.CUSTOM.get(Stats.SLEEP_IN_BED)));
        record.put("fuel", furnace.getItem(1).saveOptional(p.registryAccess()));
        return record;
    }

    private static void checkRestart(ServerPlayer p) throws IOException {
        var expected = NbtIo.read(EXPECTED);
        require(expected != null, "missing restart expectation");
        before = ThirstApi.thirst(p);
        reserve = ThirstApi.quenched(p);
        int loss = expected.getInt("water") - before;
        int spent = expected.getInt("reserve") - reserve;
        expected.remove("water");
        expected.remove("reserve");
        require(loss >= 0 && spent >= 0 && loss + spent <= 1 && expected.equals(snapshot(p)), "restart mismatch");
        carried = 1;
        LogUtils.getLogger().info("AF_RIVER restart grade=2 water={} reserve={} hp={} food={} glass=2", before,
                reserve, p.getHealth(), p.getFoodData().getFoodLevel());
        send(p, "resume");
    }

    private static boolean pure(ItemStack stack) {
        return stack.is(Items.POTION) && !ThirstApi.isSalt(stack) && ThirstApi.purity(stack) == 2;
    }

    private static void finish(ServerPlayer player) {
        complete = ticks;
        send(player, "verified " + ThirstApi.thirst(player) + " " + ThirstApi.quenched(player));
    }

    private static void send(ServerPlayer player, String message) {
        player.sendSystemMessage(Component.literal("AF_RIVER " + message));
    }
}
