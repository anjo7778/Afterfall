package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Husk;

/** Observe the field route with a single controlled bite at spawn and otherwise ordinary survival. */
final class FieldBite {
    static final boolean ENABLED = Boolean.getBoolean("afterfall.fieldBite");
    private Husk attacker;
    private int deadline;
    private int bitten;
    private int pausedAt;
    private boolean dressed;
    private boolean resumed;
    private int saved;
    volatile boolean hit;
    volatile boolean treated;

    void tick(ServerPlayer player) {
        if (!hit) {
            if (attacker == null) {
                require(Infection.enabled() && player.getInventory().isEmpty()
                        && OutbreakCalendar.day(player.level().getDayTime()) == 1, "expected empty Day 1 start");
                attacker = ScriptedBite.begin(player);
                deadline = player.tickCount + 60;
            } else if (Wounds.remaining(player) > 0) {
                require(Infection.remaining(player) >= Infection.ONSET - 1 && Infection.reserve(player) == 0,
                        "expected bleeding and an exposed bite");
                attacker.discard();
                attacker = null;
                bitten = player.tickCount;
                LogUtils.getLogger().info("AF_BITE hit tick={} health={} bleeding={} infection={}",
                        bitten, player.getHealth(), Wounds.remaining(player), Infection.remaining(player));
                hit = true;
            } else require(player.tickCount <= deadline, "husk missed");
            return;
        }

        int active = Infection.remaining(player);
        int reserve = Infection.reserve(player);
        require(player.isAlive() && active > 0, "infection cleared or fatal");
        if (!dressed && Wounds.remaining(player) == 0) {
            require(player.getCooldowns().isOnCooldown(Afterfall.BANDAGE.get())
                    && player.getInventory().countItem(Afterfall.BANDAGE.get()) == 0
                    && reserve == 0, "bleeding ended without separate bandage treatment");
            dressed = true;
            LogUtils.getLogger().info("AF_BITE bandaged tick={} infection={} reserve=0", player.tickCount, active);
        }
        if (reserve > 0) {
            if (!treated) {
                var level = player.serverLevel();
                var data = RegionalOutbreak.get(level);
                var district = District.at(52, 34);
                require(dressed && data.posted(district) && data.remaining(level.getSeed(), district, DistrictService.HOSPITAL) == 0
                        && player.getInventory().countItem(Afterfall.SUPPRESSANT.get()) == 0
                        && reserve >= Infection.DOSE - 1 && OutbreakCalendar.day(level.getDayTime()) == 1,
                        "expected a single hospital dose after bandaging");
                pausedAt = active;
                LogUtils.getLogger().info("AF_BITE hospital=0 dose tick={} active={} reserve={}",
                        player.tickCount, active, reserve);
                treated = true;
            }
            require(!resumed && active == pausedAt, "suppression reset the infection timer");
        } else if (treated && !resumed) {
            require(active == pausedAt, "wrong timer on expiry");
            resumed = true;
            LogUtils.getLogger().info("AF_BITE resumed tick={} active={}", player.tickCount, active);
        }
    }

    void closure(ServerPlayer player) {
        saved = Infection.remaining(player);
        int elapsed = (player.tickCount - bitten) / 20;
        require(treated && resumed && saved > 0 && saved < pausedAt && Infection.reserve(player) == 0
                && elapsed > Infection.ONSET && Math.abs(saved - (Infection.ONSET + Infection.DOSE - elapsed)) <= 2,
                "wrong infection budget at closure");
        LogUtils.getLogger().info("AF_BITE closure elapsed={} saved={} reserve=0", elapsed, saved);
    }

    void reload(ServerPlayer player) {
        int current = Infection.remaining(player);
        require(current > 0 && Infection.reserve(player) == 0 && Wounds.remaining(player) == 0
                && Math.abs(saved - current - player.tickCount / 20) <= 2, "infection changed across restart");
        LogUtils.getLogger().info("AF_BITE restart PASS saved={} active={} ticks={}", saved, current, player.tickCount);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_BITE " + reason);
    }
}
