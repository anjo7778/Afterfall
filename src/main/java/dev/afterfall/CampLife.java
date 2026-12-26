package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Voluntary sponsorship. Neither a gift nor a distant tick grants control over a faction. */
final class CampLife {
    private static final String KEY = "message.afterfall.camp.";

    private CampLife() {}

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("camp").requires(s -> AfterfallConfig.ALPHA4_SETTLEMENTS.get());
        for (String action : new String[]{"sponsor", "supply", "status"}) {
            root.then(Commands.literal(action).executes(c -> run(c.getSource().getPlayerOrException(), action)));
        }
        for (String action : new String[]{"barricade", "reclaim"}) {
            root.then(Commands.literal(action).executes(c ->
                    ConstructionCommands.camp(c.getSource().getPlayerOrException(), action.equals("reclaim"))));
        }
        return root;
    }

    private static int run(ServerPlayer player, String action) {
        var level = player.serverLevel();
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get() || level.dimension() != Level.OVERWORLD
                || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || !player.isAlive()) return 0;
        var data = SettlementData.get(level.getServer()).orElse(null);
        var eye = player.getEyePosition();
        double reach = player.entityInteractionRange();
        var ray = player.getViewVector(1).scale(reach);
        var hit = ProjectileUtil.getEntityHitResult(player, eye, eye.add(ray),
                player.getBoundingBox().expandTowards(ray).inflate(1), Entity::isPickable, reach * reach);
        if (data == null || hit == null || !(hit.getEntity() instanceof Villager v)
                || v.getType() != EntityType.VILLAGER || !player.canInteractWithEntity(v, 0)
                || !player.hasLineOfSight(v) || v.isBaby() || !v.isAlive()) return fail(player, "target");
        var id = v.getUUID();
        if (!action.equals("status")) {
            var stack = player.getMainHandItem();
            if (!stack.is(Items.BREAD) || !stack.getComponentsPatch().isEmpty() || v.isNoAi() || v.isInWall()
                    || !LocalResponders.safe(level, v)) return fail(player, "bread");
            if (action.equals("sponsor")) {
                if (v.getVillagerData().getProfession() != VillagerProfession.NONE
                        || !data.sponsor(id, v.getBlockX(), v.getBlockZ(), level.getGameTime())) {
                    return fail(player, "found");
                }
            } else if (!data.supply(player.getUUID(), id, level.getGameTime())) {
                return fail(player, "supply");
            }
            stack.shrink(1);
        }
        var person = SettlementData.resolve(v).orElse(null);
        if (person == null) return fail(player, "supply");
        var home = person.settlement().map(data::settlement).orElse(null);
        var stock = data.ration(id);
        if (home == null || stock == null || (home.kind() == SettlementRoster.Owner.PLAYER
                && !player.getUUID().equals(home.owner()))) return fail(player, "supply");
        player.sendSystemMessage(Component.translatable(KEY + (home.kind() == SettlementRoster.Owner.FACTION
                ? "independent" : "owned"), home.x(), home.z(), person.needs().hunger(), stock.bread()));
        if (data.assigned(home)) ConstructionCommands.describeDepot(player, data.depot(home));
        return 1;
    }

    private static int fail(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(KEY + key));
        return 0;
    }

    static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !(event.getEntity() instanceof Villager v) || !level.getServer().isSameThread()) return;
        // Tracking can end before the chunk manager sets UNLOADED_TO_CHUNK.
        var reason = v.getRemovalReason();
        boolean away = reason == Entity.RemovalReason.UNLOADED_TO_CHUNK || (reason == null && v.isAlive());
        SettlementData.get(level.getServer()).ifPresent(data -> data.presence(v.getUUID(), away));
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0 || !AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return;
        var data = SettlementData.get(server).orElse(null);
        if (data == null) return;
        var level = server.overworld();
        long now = level.getGameTime();
        for (var id : data.due(now)) {
            var entity = level.getEntity(id);
            if (entity instanceof Villager v && v.isAlive()) {
                data.simulate(id, now, true, !v.isNoAi() && !v.isInWall() && LocalResponders.safe(level, v));
            } else if (entity == null) {
                var site = data.civilianHome(id);
                var depot = data.depot(site);
                boolean distant = depot != null && depot.worker().filter(id::equals).isPresent()
                        && !level.hasChunkAt(CivilianDelivery.position(depot))
                        && !level.hasChunkAt(new BlockPos(site.x(), 0, site.z()))
                        && unloaded(level, site.queue().getFirst());
                data.simulate(id, now, false, false, distant);
            }
        }
    }

    private static boolean unloaded(ServerLevel level, Construction.Order order) {
        int radius = order.plan().depth / 2;
        for (int dx : new int[]{-1, 1}) {
            for (int dz : new int[]{-radius, radius}) {
                if (level.hasChunkAt(new BlockPos(order.x() + dx, order.y(), order.z() + dz))) return false;
            }
        }
        return true;
    }
}
