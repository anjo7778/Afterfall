package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Temporary district contact point until purpose-built facilities are available. */
final class EmergencyDispatch {
    private static final String KEY = "message.afterfall.dispatch.";
    private static final Map<Player, Long> lastRequest = new WeakHashMap<>();

    private EmergencyDispatch() {}

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var request = Commands.literal("request");
        for (DistrictService service : DistrictService.values()) {
            request.then(option(service.id, service));
        }
        request.then(option("suppressant", DistrictService.HOSPITAL).requires(source -> Infection.enabled()));
        return request;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> option(String id, DistrictService service) {
        return Commands.literal(id).executes(context -> {
            var player = context.getSource().getPlayerOrException();
            ServerLevel level = player.serverLevel();
            BlockPos bell = contact(player);
            if (bell == null) {
                player.sendSystemMessage(Component.translatable(KEY + "contact"));
                return 0;
            }
            long now = level.getGameTime();
            Long last = lastRequest.get(player);
            if (last != null && now >= last && now - last < 20) {
                player.displayClientMessage(Component.translatable(KEY + "busy"), true);
                return 0;
            }
            lastRequest.put(player, now);
            var data = RegionalOutbreak.get(level);
            String result = request(player, level, bell, data, service, id.equals("suppressant"));
            player.sendSystemMessage(Component.translatable(KEY + result));
            return result.equals(id) ? 1 : 0;
        });
    }

    // Recheck line of sight on every click. Neither the position nor the stock
    // comes from a chat link, which can be stale or supplied by another player.
    static BlockPos contact(Player player) {
        if (!(player.level() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !AfterfallConfig.ALPHA1_OUTBREAK.get() || !player.isAlive() || player.isSpectator()
                || player.getAbilities().instabuild) return null;
        var hit = player.pick(Math.min(4.0, player.blockInteractionRange()), 1, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos pos = block.getBlockPos();
        return level.getBlockState(pos).is(Blocks.BELL) ? pos : null;
    }

    static void menu(Player player, RegionalOutbreak data, long seed) {
        BlockPos pos = contact(player);
        if (pos == null) return;
        District district = District.at(pos.getX(), pos.getZ());
        player.sendSystemMessage(Component.translatable(KEY + "menu", district.x(), district.z()));
        for (DistrictService service : DistrictService.values()) {
            int left = data.remaining(seed, district, service);
            sendOption(player, service.id, left);
            if (service == DistrictService.HOSPITAL && Infection.enabled()) sendOption(player, "suppressant", left);
        }
    }

    private static void sendOption(Player player, String id, int left) {
        var option = Component.translatable(KEY + "option." + id, left);
        if (left > 0) {
            option.withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/afterfall request " + id)));
        } else {
            option.withStyle(ChatFormatting.GRAY);
        }
        player.sendSystemMessage(option);
    }

    static String request(Player player, ServerLevel level, BlockPos bell, RegionalOutbreak data, DistrictService service) {
        return request(player, level, bell, data, service, false);
    }

    static String request(Player player, ServerLevel level, BlockPos bell, RegionalOutbreak data,
                          DistrictService service, boolean suppressant) {
        if (suppressant && (service != DistrictService.HOSPITAL || !Infection.enabled())) return "unavailable";
        if (!data.readable()) return "unavailable";
        var district = District.at(bell.getX(), bell.getZ());
        long seed = level.getSeed();
        if (data.remaining(seed, district, service) == 0) return "empty";
        var center = Vec3.atCenterOf(bell);
        var area = new AABB(bell).inflate(16);
        if (service == DistrictService.POLICE) {
            return data.dispatch(seed, district, service, () -> intercept(level, area, center))
                    ? service.id : "no_patrol";
        }

        boolean medical = service == DistrictService.HOSPITAL;
        var staff = new ArrayList<Villager>(1);
        level.getEntities(EntityType.VILLAGER, area, villager -> villager.isAlive() && !villager.isBaby()
                && villager.distanceToSqr(center) <= 256 && !villager.isSleeping() && !villager.isTrading()
                && (!medical || villager.getVillagerData().getProfession() == VillagerProfession.CLERIC)
                && !CivilianAlerts.inDanger(villager) && !Infection.offDuty(villager), staff, 1);
        if (staff.isEmpty()) return medical ? "no_cleric" : "no_staff";
        var supply = medical ? Afterfall.BANDAGE.get() : Items.COOKED_BEEF;
        var item = new ItemStack(suppressant ? Afterfall.SUPPRESSANT.get() : supply);
        if (!data.dispatch(seed, district, service, () -> player.getInventory().add(item))) return "full";
        return suppressant ? "suppressant" : service.id;
    }

    // Bound candidate lists and visibility checks even in large villages.
    private static boolean intercept(ServerLevel level, AABB area, Vec3 center) {
        var guards = new ArrayList<IronGolem>(4);
        level.getEntities(EntityType.IRON_GOLEM, area, guard -> guard.isAlive() && !guard.isNoAi()
                && !guard.isPlayerCreated() && guard.getTarget() == null && guard.distanceToSqr(center) <= 256,
                guards, 4);
        if (guards.isEmpty()) return false;
        var infected = new ArrayList<Zombie>(8);
        level.getEntities(EntityTypeTest.forClass(Zombie.class), area,
                mob -> mob.isAlive() && mob.distanceToSqr(center) <= 256
                        && (mob.getType() == EntityType.ZOMBIE || mob.getType() == EntityType.HUSK
                        || mob.getType() == EntityType.DROWNED || mob.getType() == EntityType.ZOMBIE_VILLAGER),
                infected, 8);
        for (IronGolem guard : guards) {
            Zombie nearest = null;
            double best = 256;
            for (Zombie mob : infected) {
                double distance = guard.distanceToSqr(mob);
                if (distance <= best && guard.canAttack(mob) && guard.hasLineOfSight(mob)) {
                    nearest = mob;
                    best = distance;
                }
            }
            if (nearest != null) {
                guard.setTarget(nearest);
                return guard.getTarget() == nearest;
            }
        }
        return false;
    }
}
