package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.afterfall.CampStock.Good;
import dev.afterfall.SettlementRoster.Settlement;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.AbstractVillager;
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
        var root = Commands.literal("camp").requires(source -> source.getEntity() instanceof ServerPlayer
                && AfterfallConfig.ALPHA4_SETTLEMENTS.get());
        for (String action : new String[]{"sponsor", "supply", "status", "pantry", "history"}) {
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
        if (action.equals("history")) {
            if (data == null) return fail(player, "no_history");
            var record = data.origins.nearby(player.getX(), player.getZ(), 48);
            if (record == null) return fail(player, "no_history");
            var condition = Component.translatable(KEY + "history." + record.condition().name().toLowerCase(java.util.Locale.ROOT));
            player.sendSystemMessage(Component.translatable(KEY + "history", record.day(), condition, record.people(),
                    record.buildings(), record.trades()));
            if (record.lost() > 0) player.sendSystemMessage(Component.translatable(KEY + "lost", record.lost()));
            return 1;
        }
        if (action.equals("pantry")) {
            if (data == null) return fail(player, "pantry_missing");
            var nearby = data.settlements().stream().filter(site -> site.kind() == SettlementRoster.Owner.PLAYER
                    && site.owner().equals(player.getUUID())
                    && Math.hypot(site.x() - player.getX(), site.z() - player.getZ()) <= 16).toList();
            if (nearby.size() != 1) return fail(player, "pantry_missing");
            var site = nearby.getFirst();
            var held = player.getMainHandItem();
            if (!held.isEmpty()) {
                if (!held.is(Items.BREAD) || !held.getComponentsPatch().isEmpty()
                        || !data.deposit(site, player.getUUID(), level.getGameTime())) return fail(player, "pantry_full");
                held.shrink(1);
            }
            player.sendSystemMessage(Component.translatable(KEY + "pantry", data.camps.bread(site)));
            return 1;
        }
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
        if (action.equals("status") && home.kind() == SettlementRoster.Owner.FACTION && data.assigned(home)) {
            var order = home.queue().getFirst();
            player.sendSystemMessage(Component.translatable(KEY + "progress", order.plan().key,
                    Construction.completed(home), order.plan().cells.size()));
        }
        if (action.equals("status") && home.kind() == SettlementRoster.Owner.FACTION && CampExpansion.enabled(level)) {
            var stores = data.camps.get(home);
            player.sendSystemMessage(Component.translatable(KEY + "stores", stores.food(), stores.stone(),
                    stores.timber(), stores.built(), stores.trades(),
                    Component.translatable(KEY + (stores.safe(level.getGameTime()) ? "gathering" : "sheltering"))));
            var kits = data.camps.workshop.kits(home);
            if (!kits.isEmpty()) {
                var next = kits.getFirst();
                player.sendSystemMessage(Component.translatable(KEY + "kits", kits.size(), next.plan().key,
                        next.prepared(), next.plan().cells.size()));
            }
            if (!stores.salvage().isEmpty()) {
                player.sendSystemMessage(Component.translatable(KEY + "salvage",
                        stores.count(Good.WATER), stores.count(Good.SEEDS), stores.count(Good.FIBER),
                        stores.count(Good.HERBS), stores.count(Good.FUEL), stores.count(Good.METAL),
                        stores.count(Good.SAND), stores.count(Good.CLAY)));
            }
        }
        if (data.assigned(home)) ConstructionCommands.describeDepot(player, data.depot(home));
        return 1;
    }

    private static int fail(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.translatable(KEY + key));
        return 0;
    }

    // Final world save can precede the normal entity leave events. Only hand off known live residents.
    static void stopping(net.neoforged.neoforge.event.server.ServerStoppingEvent event) {
        var server = event.getServer();
        if (!server.isSameThread() || !server.isSingleplayer() || server.isPublished()
                || !AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return;
        var level = server.overworld();
        var data = SettlementData.fromStorage(level.getDataStorage()).orElse(null);
        if (data == null) return;
        for (var person : data.survivors()) {
            var id = person.id();
            var food = data.ration(id);
            if (food == null || food.unloaded() || data.memberHome(id) == null) continue;
            var entity = level.getEntity(id);
            if (!(entity instanceof AbstractVillager v) || !v.isAlive() || v.isRemoved() || v.level() != level) continue;
            if (v instanceof Villager && person.role() == SettlementRoster.Role.CIVILIAN
                    || v instanceof Responder guard && person.role() == CampGuard.role(guard)) data.presence(id, true);
        }
    }

    static void leave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !(event.getEntity() instanceof AbstractVillager v) || !level.getServer().isSameThread()) return;
        // Tracking can end before the chunk manager sets UNLOADED_TO_CHUNK.
        var reason = v.getRemovalReason();
        boolean away = reason == Entity.RemovalReason.UNLOADED_TO_CHUNK || (reason == null && v.isAlive());
        SettlementData.get(level.getServer()).ifPresent(data -> {
            if (reason == Entity.RemovalReason.KILLED) data.residentKilled(v.getUUID(), level.getGameTime());
            data.presence(v.getUUID(), away);
            if (!away) data.stopTrading(v.getUUID(), level.getGameTime());
        });
    }

    // Only a private world's own funded camp may keep working beyond the normal attendance radius.
    // Use the same decision for ration ticks and placement ticks so work cannot advance twice.
    enum Activity { LOCAL, REMOTE, PREPARE }

    static Activity activity(ServerLevel level, Settlement site, Depot depot, Villager worker) {
        var server = level.getServer();
        if (depot == null || depot.sponsor().isEmpty() || site.kind() != SettlementRoster.Owner.FACTION
                || !server.isSingleplayer() || server.isPublished()) return Activity.LOCAL;
        var player = server.getPlayerList().getPlayer(depot.sponsor().orElseThrow());
        if (player == null || !server.isSingleplayerOwner(player.getGameProfile()) || !player.isAlive()
                || !player.mayBuild() || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) return Activity.LOCAL;
        if (player.serverLevel() != level) return Activity.PREPARE;
        var origin = CivilianDelivery.position(depot);
        var order = site.queue().getFirst();
        var cell = ConstructionCommands.position(order, order.plan().cells.get(Construction.completed(site)));
        if (origin.closerToCenterThan(player.position(), 48) && cell.closerToCenterThan(player.position(), 48)) {
            return Activity.LOCAL;
        }
        return worker != null && level.isPositionEntityTicking(worker.blockPosition())
                && level.isPositionEntityTicking(origin) && level.isPositionEntityTicking(cell)
                ? Activity.REMOTE : Activity.PREPARE;
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0 || !AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return;
        var data = SettlementData.get(server).orElse(null);
        if (data == null) return;
        var level = server.overworld();
        long now = level.getGameTime();
        boolean independent = CampExpansion.enabled(level);
        if (independent) {
            CampRecovery.tick(level, data);
            data.warehouse.tick(level);
            CampGuard.watch(level, data, now);
            CampExpansion.discover(level, data);
        }
        if (independent && server.getTickCount() % Governor.CADENCE == 0) {
            for (var home : data.settlements()) GovernorCommands.dispatch(level, data, home);
        }
        // Pre-ration recruits retain their existing UUID and needs. Do not backdate food consumption.
        if (now % Ration.INTERVAL < 20 && Responder.enabled()) {
            for (var person : data.survivors()) {
                if (person.role() != SettlementRoster.Role.CIVILIAN && data.ration(person.id()) == null
                        && level.getEntity(person.id()) instanceof Responder guard && CampGuard.role(guard) == person.role()) {
                    data.enroll(person.id(), now);
                }
            }
        }
        for (var id : data.due(now)) {
            var entity = level.getEntity(id);
            var site = data.memberHome(id);
            if (site == null) continue;
            boolean autonomous = independent && site.kind() == SettlementRoster.Owner.FACTION;
            if (data.uniformed(id) && (!Responder.enabled()
                    || (site.kind() == SettlementRoster.Owner.FACTION && !independent))) continue;
            boolean founder = autonomous && site.owner().equals(id);
            var depot = data.depot(site);
            boolean assigned = depot != null && depot.worker().filter(id::equals).isPresent();
            if (entity instanceof Responder guard && guard.isAlive()) {
                if (SettlementData.resolve(guard).filter(p -> p.role() == CampGuard.role(guard)).isEmpty()) continue;
                boolean safe = guard.availableForOrders() && guard.getTarget() == null && !guard.alerted()
                        && !guard.isInWall();
                data.simulate(id, now, true, safe, false, autonomous, null);
            } else if (entity instanceof Villager v && v.isAlive()) {
                boolean safe = !v.isNoAi() && !v.isInWall() && LocalResponders.safe(level, v);
                boolean prepare = assigned && !v.isPassenger() && activity(level, site, depot, v) == Activity.PREPARE;
                Integer sources = founder ? CampExpansion.survey(level, site, v) : null;
                if (data.simulate(id, now, true, safe, prepare, autonomous, sources) && founder && safe) {
                    CampExpansion.plan(level, data, site, v);
                }
            } else if (entity == null) {
                if (independent) data.warehouse.feedAway(level, site, id, now);
                boolean distant = assigned && (!data.governors.managed(site) || GovernorCommands.permitted(level, data, site))
                        && (activity(level, site, depot, null) == Activity.PREPARE
                        || (!level.hasChunkAt(CivilianDelivery.position(depot))
                        && !level.hasChunkAt(new BlockPos(site.x(), 0, site.z()))
                        && unloaded(level, site.queue().getFirst())));
                boolean workshop = founder && depot == null && site.queue().isEmpty()
                        && !level.hasChunkAt(new BlockPos(site.x(), 0, site.z()));
                data.simulate(id, now, false, false, distant || workshop, autonomous, null);
            }
        }
    }

    private static boolean unloaded(ServerLevel level, Construction.Order order) {
        int radius = order.plan().depth / 2;
        int halfWidth = order.plan().width / 2;
        for (int dx : new int[]{-halfWidth, halfWidth}) {
            for (int dz : new int[]{-radius, radius}) {
                if (level.hasChunkAt(new BlockPos(order.x() + dx, order.y(), order.z() + dz))) return false;
            }
        }
        return true;
    }
}
