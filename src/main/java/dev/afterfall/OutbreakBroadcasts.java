package dev.afterfall;

import java.util.Locale;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

final class OutbreakBroadcasts {
    private static final String LAST_DAY = "afterfall:last_broadcast_day_v" + SaveVersion.CURRENT;

    private OutbreakBroadcasts() {}

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("afterfall")
                .requires(source -> source.getEntity() instanceof ServerPlayer && (AfterfallConfig.ALPHA1_OUTBREAK.get()
                        || AfterfallConfig.ALPHA4_SETTLEMENTS.get()))
                .then(CampLife.commands())
                .then(ConstructionCommands.commands())
                .then(GovernorCommands.commands())
                .then(StartingFriends.commands())
                .then(SquadOrder.commands())
                .then(ResidentGuardDuty.commands())
                .then(EmergencyDispatch.commands().requires(source -> AfterfallConfig.ALPHA1_OUTBREAK.get()))
                .then(Commands.literal("status").requires(source -> AfterfallConfig.ALPHA1_OUTBREAK.get()).executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    player.sendSystemMessage(SurvivalNeeds.report(player));
                    if (Infection.enabled()) player.sendSystemMessage(Infection.report(player));
                    int seconds = Wounds.remaining(player);
                    if (seconds > 0) player.sendSystemMessage(
                            Component.translatable("message.afterfall.wound.remaining", seconds));
                    ServerLevel level = player.serverLevel();
                    if (level.dimension() != Level.OVERWORLD) {
                        player.sendSystemMessage(Component.translatable("message.afterfall.outbreak.no_signal"));
                        return 1;
                    }
                    RegionalOutbreak data = RegionalOutbreak.get(level);
                    if (!data.readable()) {
                        player.sendSystemMessage(Component.translatable("message.afterfall.outbreak.unavailable"));
                        return 1;
                    }
                    // Use one sight check for the report and menu. Clicking a service checks again.
                    BlockPos bell = EmergencyDispatch.contact(player);
                    player.sendSystemMessage(report(player, data, level.getSeed(), bell));
                    if (bell != null) EmergencyDispatch.menu(player, data, level.getSeed(), bell);
                    return 1;
                })));
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0 || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return;

        ServerLevel level = server.overworld();
        RegionalOutbreak data = RegionalOutbreak.get(level);
        if (!data.readable()) return;
        for (ServerPlayer player : level.players()) {
            deliver(player, data, level.getSeed());
        }
    }

    static boolean deliver(Player player, RegionalOutbreak data, long seed) {
        if (!player.isAlive()) return false;
        CompoundTag tag = player.getPersistentData();
        CompoundTag persisted = tag.getCompound(Player.PERSISTED_NBT_TAG);
        if (!OutbreakCalendar.due(data.day(), persisted.getLong(LAST_DAY))) return false;

        player.sendSystemMessage(report(player, data, seed));
        persisted.putLong(LAST_DAY, data.day());
        tag.put(Player.PERSISTED_NBT_TAG, persisted);
        return true;
    }

    static Component report(Player player, RegionalOutbreak data, long seed) {
        return report(player, data, seed, null);
    }

    static Component report(Player player, RegionalOutbreak data, long seed, BlockPos bell) {
        District local = District.at(player.getBlockX(), player.getBlockZ());
        District district = bell == null ? local : District.at(bell.getX(), bell.getZ());
        var report = data.report(seed, district);
        int calls = data.remaining(seed, district, DistrictService.HOSPITAL);
        // Running out of direct treatment does not close dispatch or change a district's stage.
        String key = "message.afterfall.outbreak.";
        var bulletin = Component.translatable(key + "header", data.day(), district.x(), district.z());
        if (!local.equals(district)) bulletin.append(Component.translatable(key + "across_border"));
        bulletin.append(Component.translatable(key + report.stage().name().toLowerCase(Locale.ROOT)));
        if (report.stage() != District.Stage.OFFLINE) {
            bulletin.append(Component.translatable(key + "stock", report.aid(), calls));
            if (report.aid() > 0) bulletin.append(Component.translatable(key + "care"));
        }
        if (report.aid() == 0 && Wounds.remaining(player) > 0) {
            bulletin.append(Component.translatable(key + (calls > 0 ? "dispatch_bandage" : "salvage_bandage")));
        }
        if (calls == 0 && Infection.enabled() && Infection.remaining(player) > 0) {
            bulletin.append(Component.translatable(key + "field_dose"));
        }
        return bulletin;
    }
}
