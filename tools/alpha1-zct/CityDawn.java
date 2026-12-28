package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

/** A real night birth followed by controlled exposure. No sampler, spawn veto, time skip or mob relocation. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class CityDawn {
    private record Birth(Zombie zombie, BlockPos pos, long time) {}
    private static final boolean ACTIVE = Boolean.getBoolean("afterfall.cityDawn");
    private static final IdentityHashMap<Zombie, Birth> candidates = new IdentityHashMap<>();
    private static final ArrayList<Birth> arrivals = new ArrayList<>();
    private static Zombie subject;
    private static UUID identity;
    private static BlockPos observer;
    private static long gameStart, dayStart, optOut;
    private static int elapsed, natural, open, bright, lastAge, protectedCalls, exposedCalls;

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        if (!ACTIVE || subject != null || event.getSpawnType() != MobSpawnType.NATURAL
                || !(event.getEntity() instanceof Zombie zombie) || zombie.getType() != EntityType.ZOMBIE
                || !(zombie.level() instanceof ServerLevel world) || world.isDay()) return;
        candidates.put(zombie, new Birth(zombie, zombie.blockPosition(), world.getGameTime()));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void joined(EntityJoinLevelEvent event) {
        if (!ACTIVE || event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel)
                || !(event.getEntity() instanceof Zombie zombie)) return;
        var birth = candidates.remove(zombie);
        if (birth != null && zombie.getSpawnType() == MobSpawnType.NATURAL
                && birth.pos().equals(zombie.blockPosition())) arrivals.add(birth);
    }

    public static boolean protect(Zombie zombie) {
        if (!ACTIVE || zombie != subject || !(zombie.level() instanceof ServerLevel)) return false;
        boolean enabled = AfterfallConfig.ALPHA1_OUTBREAK.get();
        if (bright > 0 && enabled) protectedCalls++;
        if (!enabled) exposedCalls++;
        return enabled;
    }

    private static void enroll(ServerLevel world, Birth birth) {
        var mob = birth.zombie();
        var pos = birth.pos();
        if (world.isDay() || birth.time() != world.getGameTime() || mob.level() != world
                || world.getEntity(mob.getUUID()) != mob || world.getEntity(mob.getId()) != mob
                || !mob.isAlive() || !pos.equals(mob.blockPosition())) return;
        natural++;
        if (!world.canSeeSky(pos)) return;
        open++;
        if (mob.isBaby() || mob.isPassenger() || mob.isNoAi() || mob.fireImmune() || mob.isOnFire()
                || !mob.getItemBySlot(EquipmentSlot.HEAD).isEmpty() || mob.isInWaterRainOrBubble()
                || !world.getFluidState(pos).isEmpty() || world.getBrightness(LightLayer.BLOCK, pos) != 0
                || !pos.closerThan(observer, 80) || pos.closerThan(observer, 24)) return;
        // Freeze walking and despawn only after witnessing the real addition. Keep AI ticks and damage.
        subject = mob;
        identity = mob.getUUID();
        mob.setPersistenceRequired();
        mob.setCanPickUpLoot(false);
        mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        LogUtils.getLogger().info("AF_CITY BIRTH id={} uuid={} natural={} sky={} position={} dayTime={} light={}",
                mob.getId(), identity, natural, open, pos, world.getDayTime(), world.getMaxLocalRawBrightness(pos));
    }

    static boolean observe(MinecraftServer server, BlockPos shop) {
        var world = server.overworld();
        candidates.clear();
        if (world.players().isEmpty()) {
            arrivals.clear();
            return false;
        }
        var player = world.players().getFirst();
        if (player.tickCount < 2) {
            arrivals.clear();
            return false;
        }
        require(ACTIVE && !server.isDedicatedServer() && !server.isPublished() && world.players().size() == 1
                && player.isCreative() && !player.isSpectator() && player.isAlive()
                && world.getDifficulty() == Difficulty.NORMAL && world.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
                && world.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT), "invalid session");
        if (elapsed == 0) {
            observer = player.blockPosition();
            gameStart = world.getGameTime();
            dayStart = world.getDayTime();
            require(!world.isDay() && dayStart >= 20500 && dayStart < 22000 && shop.closerToCenterThan(player.position(), 24)
                    && world.getBlockEntity(shop) instanceof RandomizableContainerBlockEntity box
                    && box.getLootTable() != null && box.getLootTable().location().toString().equals("zct:tier/common/shop"),
                    "unexpected start");
            LogUtils.getLogger().info("AF_CITY NIGHT Calvale observer={} time={} spawning=true", observer, dayStart);
        }
        require(world.getGameTime() == gameStart + elapsed && world.getDayTime() == dayStart + elapsed
                && observer.getX() == player.getBlockX() && observer.getZ() == player.getBlockZ()
                && !world.isRaining() && AfterfallConfig.ALPHA1_OUTBREAK.get() == (optOut == 0),
                "clock, observer, weather or flag changed");
        elapsed++;
        for (var birth : arrivals) {
            if (subject == null) enroll(world, birth);
        }
        arrivals.clear();
        if (subject == null) {
            require(!world.isDay(), "no eligible natural night birth, joined=" + natural + " open=" + open);
            return false;
        }
        var at = subject.blockPosition();
        require(subject.isAlive() && subject.isAddedToLevel() && subject.getUUID().equals(identity)
                && world.getEntity(identity) == subject && world.getEntity(subject.getId()) == subject
                && world.canSeeSky(at) && !world.getBlockState(at).is(Blocks.FIRE)
                && subject.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && !subject.isNoAi()
                && !subject.isInWaterRainOrBubble() && !subject.isInLava() && !subject.fireImmune(),
                "lost identity or exposure");
        if (optOut == 0) {
            require(!subject.isOnFire() && subject.getHealth() == subject.getMaxHealth(), "early ignition or damage");
        }
        if (bright == 0 && (!world.isDay() || world.getMaxLocalRawBrightness(at) < 15)) {
            require(elapsed < 6800, "no direct sun");
            return false;
        }
        require(world.isDay() && world.getMaxLocalRawBrightness(at) == 15
                && world.getBrightness(LightLayer.BLOCK, at) == 0 && (bright == 0 || subject.tickCount == lastAge + 1),
                "interrupted bright interval");
        lastAge = subject.tickCount;
        if (++bright == 210) {
            require(protectedCalls > 0, "sensitivity hook was not exercised");
            LogUtils.getLogger().info("AF_CITY PROTECTED ticks=210 uuid={} dayTime={} calls={} health={}",
                    identity, world.getDayTime(), protectedCalls, subject.getHealth());
            optOut = world.getGameTime();
            AfterfallConfig.ALPHA1_OUTBREAK.set(false);
        } else if (optOut != 0) {
            long delay = world.getGameTime() - optOut;
            require(delay <= 500, "same zombie never ignited");
            if (subject.isOnFire()) {
                require(exposedCalls > 0 && subject.getRemainingFireTicks() >= 159, "missing solar opt-out control");
                LogUtils.getLogger().info("AF_CITY IGNITED uuid={} delay={} calls={} fire={}",
                        identity, delay, exposedCalls, subject.getRemainingFireTicks());
                AfterfallConfig.ALPHA1_OUTBREAK.set(true);
                return true;
            }
        }
        return false;
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new IllegalStateException("AF_CITY DAWN " + description);
    }
}
