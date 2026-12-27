// Colony Autopilot - Copyright (C) 2026 Backwards - GPL-3.0
// Modified 2026-12-26 for Afterfall. Private world controls and native worksite preflight.
package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.EventHooks;

final class GovernorCommands {
    private GovernorCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("governor").requires(source -> source.getEntity() instanceof ServerPlayer
                && AfterfallConfig.ALPHA4_SETTLEMENTS.get());
        root.executes(c -> run(c.getSource().getPlayerOrException(), "status"));
        for (String action : new String[]{"appoint", "dismiss", "auto", "advisory", "paused", "status"}) {
            root.then(Commands.literal(action).executes(c -> run(c.getSource().getPlayerOrException(), action)));
        }
        return root;
    }

    private static boolean founder(ServerLevel level, UUID owner) {
        var server = level.getServer();
        return server.isSingleplayer() && !server.isPublished()
                && level.getPlayerByUUID(owner) instanceof ServerPlayer p && p.isAlive() && p.mayBuild()
                && server.isSingleplayerOwner(p.getGameProfile()) && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL;
    }

    private static int run(ServerPlayer player, String action) {
        var level = player.serverLevel();
        var owner = player.getUUID();
        if (level.dimension() != Level.OVERWORLD || !founder(level, owner)) {
            return fail(player, "Use in a private Survival Overworld.");
        }
        var data = SettlementData.get(level.getServer()).orElse(null);
        if (data == null) return fail(player, "Settlement data unavailable.");
        var sites = data.settlements().stream().filter(s -> s.kind() == SettlementRoster.Owner.PLAYER
                && s.owner().equals(owner)).limit(2).toList();
        if (sites.size() != 1) return fail(player, "You need one settlement of your own.");
        var site = sites.getFirst();
        var gov = data.governors;
        if (action.equals("appoint")) {
            var eye = player.getEyePosition();
            double reach = player.entityInteractionRange();
            var ray = player.getViewVector(1).scale(reach);
            var hit = ProjectileUtil.getEntityHitResult(player, eye, eye.add(ray),
                    player.getBoundingBox().expandTowards(ray).inflate(1), Entity::isPickable, reach * reach);
            if (hit == null || !(hit.getEntity() instanceof Villager v) || !player.canInteractWithEntity(v, 0)
                    || !player.hasLineOfSight(v) || !available(level, data, site, v.getUUID())
                    || !gov.appoint(site, owner, v.getUUID(), level.getGameTime())) {
                return fail(player, "Look at a safe adult civilian you recruited near home.");
            }
        } else if (gov.office(site) == null) {
            return fail(player, "Look at a recruited civilian and use /afterfall governor appoint.");
        } else if (action.equals("dismiss")) {
            if (!gov.dismiss(site, owner)) return fail(player, "Cannot dismiss during delivery.");
            player.sendSystemMessage(Component.literal("Governor dismissed."));
            return 1;
        } else if (!action.equals("status") && !gov.setMode(site, owner, Governor.Mode.parse(action))) {
            return fail(player, "Cannot change orders during delivery.");
        }
        if (action.equals("auto")) dispatch(level, data, site);
        var office = gov.office(site);
        var review = gov.review(site, id -> available(level, data, site, id));
        String detail = review.reason();
        if (review.builder() != null) {
            detail += " • " + site.queue().getFirst().plan().key + " • builder " + label(level, review.builder());
            if (!CampExpansion.enabled(level)) detail += " • mob griefing disabled";
            else if (!level.hasChunkAt(CivilianDelivery.position(data.depot(site)))) detail += " • depot unloaded";
            else if (!clear(level, site, player)) detail += " • check clearance, permissions or unloaded plot";
        }
        player.sendSystemMessage(Component.literal("Governor " + label(level, office.citizen()) + " • "
                + office.mode().key + " • " + detail));
        ConstructionCommands.describeDepot(player, data.depot(site));
        return 1;
    }

    private static String label(ServerLevel level, UUID id) {
        var entity = level.getEntity(id);
        return (entity == null ? "" : entity.getName().getString() + " ") + id.toString().substring(0, 8);
    }

    private static int fail(ServerPlayer player, String reason) {
        player.sendSystemMessage(Component.literal(reason));
        return 0;
    }

    private static boolean available(ServerLevel level, SettlementData data, Settlement site, UUID id) {
        var entity = level.getEntity(id);
        if (entity == null) {
            var food = data.ration(id);
            return food != null && food.unloaded() && !level.hasChunkAt(new BlockPos(site.x(), 0, site.z()));
        }
        return entity instanceof Villager v && v.getType() == EntityType.VILLAGER && v.isAlive()
                && !v.isBaby() && !v.isPassenger() && !v.isNoAi() && !v.isInWall() && !v.isTrading()
                && Math.hypot(v.getX() - site.x(), v.getZ() - site.z()) <= 48
                && level.isPositionEntityTicking(v.blockPosition()) && CampExpansion.freeForWork(v)
                && LocalResponders.safe(level, v);
    }

    static void dispatch(ServerLevel level, SettlementData data, Settlement site) {
        if (data.governors.office(site) != null && CampExpansion.enabled(level) && founder(level, site.owner())) {
            data.governors.dispatch(site, id -> available(level, data, site, id));
        }
    }

    static boolean permitted(ServerLevel level, SettlementData data, Settlement site) {
        return CampExpansion.enabled(level) && founder(level, site.owner())
                && data.governors.permitted(site, id -> available(level, data, site, id));
    }

    static boolean canDeliver(ServerLevel level, SettlementData data, Settlement site, Villager worker, ServerPlayer player) {
        return player != null && permitted(level, data, site) && EventHooks.canEntityGrief(level, worker)
                && level.isPositionEntityTicking(CivilianDelivery.position(data.depot(site))) && clear(level, site, player);
    }

    // No replacement, clearing, inventory access or equipment installation. Inspect the whole shell and a margin.
    private static boolean clear(ServerLevel level, Settlement site, ServerPlayer player) {
        var order = site.queue().getFirst();
        var plan = order.plan();
        if (!Governor.shell(plan)) return false;
        int done = Construction.completed(site);
        var center = new BlockPos(order.x(), order.y(), order.z());
        int x = plan.width / 2, z = plan.depth / 2;
        for (var pos : BlockPos.betweenClosed(center.offset(-x - 1, -1, -z - 1), center.offset(x + 1, plan.height, z + 1))) {
            if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos) || !level.isPositionEntityTicking(pos)
                    || !level.getWorldBorder().isWithinBounds(pos)) return false;
            var state = level.getBlockState(pos);
            if (state.hasBlockEntity() || state.isSignalSource() || state.is(Blocks.REDSTONE_WIRE)
                    || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().equals("minecraft")) return false;
            if (Math.abs(pos.getX() - order.x()) > x || Math.abs(pos.getZ() - order.z()) > z
                    || pos.getY() == order.y() + plan.height) continue;
            if (pos.getY() < order.y()) {
                if (!state.isFaceSturdy(level, pos, Direction.UP)) return false;
                continue;
            }
            if (!level.mayInteract(player, pos)) return false;
            if (state.is(Blocks.AIR) || state.is(Blocks.CAVE_AIR)) continue;
            boolean built = false;
            for (int i = 0; i < done; i++) {
                if (ConstructionCommands.position(order, plan.cells.get(i)).equals(pos)) built = true;
            }
            if (!built) return false;
        }
        return ConstructionCommands.damaged(level, order, done) == null;
    }
}
