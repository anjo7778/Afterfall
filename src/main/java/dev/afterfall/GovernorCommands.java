// Colony Autopilot - Copyright (C) 2026 Backwards - GPL-3.0
// Modified 2026-12-26 for Afterfall. Private world controls and native worksite preflight.
// Modified 2026-12-29 for optional weather shelter delegation.
package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.EventHooks;

final class GovernorCommands {
    private GovernorCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("governor").requires(source -> source.getEntity() instanceof ServerPlayer
                && AfterfallConfig.ALPHA4_SETTLEMENTS.get());
        root.executes(c -> run(c.getSource().getPlayerOrException(), "status"));
        for (String action : new String[]{"appoint", "dismiss", "auto", "advisory", "paused", "status", "rainplot", "unmark"}) {
            root.then(Commands.literal(action).executes(c -> run(c.getSource().getPlayerOrException(), action)));
        }
        var warehouse=Commands.literal("warehouse").executes(c->run(c.getSource().getPlayerOrException(),"warehouse status"));
        for (String option:new String[]{"mark","bread","stone","log","plank","recall"}) {
            warehouse.then(Commands.literal(option).executes(c->run(c.getSource().getPlayerOrException(),"warehouse "+option)));
        }
        root.then(warehouse);
        for(String action:new String[]{"decline","reconsider"}) {
            var choice=Commands.literal(action);
            for(String type:new String[]{"barricade","shelter"})
                choice.then(Commands.literal(type).executes(c->run(c.getSource().getPlayerOrException(),action+" "+type)));
            root.then(choice);
        }
        PaidCellResolution.register(root);
        return root;
    }

    static boolean founder(ServerLevel level, UUID owner) {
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
        if (action.startsWith("warehouse ")) return data.warehouse.command(player,site,action.substring(10));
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
            if(action.equals("status") && data.disputed(site))
                return fail(player,"No governor. Construction supplies are on hold. Use /afterfall build status.");
            return fail(player, "Look at a recruited civilian and use /afterfall governor appoint.");
        } else if(action.equals("rainplot")) {
            if(!gov.markRain(player,site,player.blockPosition()))
                return fail(player,"Stand on clear ground within 32 blocks of your idle settlement. Check existing plots and shelter vetoes.");
            player.sendSystemMessage(Component.literal("One 3x3 shelter allowed here if a builder is caught in rain. Supply 8 oak logs and 9 oak planks at the depot. Auto required. Revoke with /afterfall governor unmark."));
            return 1;
        } else if(action.equals("unmark")) {
            if(!gov.revokeRain(site,owner)) return fail(player,data.disputed(site)
                    ?"No unused rain plot. Supplies remain on hold."
                    :"No unused rain plot. For queued work use /afterfall build cancel 1.");
            player.sendSystemMessage(Component.literal(data.disputed(site)
                    ?"Rain plot revoked. Supplies remain on hold."
                    :"Rain plot revoked. Depot supplies kept."));
            return 1;
        } else if(action.startsWith("decline ") || action.startsWith("reconsider ")) {
            boolean decline=action.startsWith("decline ");
            String type=action.substring(action.indexOf(' ')+1);
            var plan=type.equals("shelter")?Construction.Plan.SHELTER_V1:Construction.Plan.BARRICADE_V1;
            if(!gov.preference(site,owner,plan,decline)) return fail(player,"No change to recommendations.");
            player.sendSystemMessage(Component.literal(decline
                    ?"Suggestions stopped. Resume with /afterfall governor reconsider "+type+"."
                    :"Suggestions enabled. You still choose the plot."));
            return 1;
        } else if (action.equals("dismiss")) {
            if (!gov.dismiss(site, owner)) return fail(player, "Cannot dismiss during delivery.");
            player.sendSystemMessage(Component.literal("Governor dismissed."));
            return 1;
        } else if (!action.equals("status") && !gov.setMode(site, owner, Governor.Mode.parse(action))) {
            return fail(player, "Cannot change orders during delivery.");
        }
        if (action.equals("auto")) dispatch(level, data, site);
        if(data.settlement(site.id())!=site) return 1;
        var office = gov.office(site);
        var review = gov.review(site, id -> available(level, data, site, id));
        String detail = review.reason();
        boolean held=data.disputed(site);
        if(held) detail="Construction supplies are on hold. The listed stock cannot be spent. Use /afterfall build status.";
        else if(gov.rainPlot(site)!=null && office.mode()!=Governor.Mode.PAUSED) detail="Conditional rain shelter marked.";
        if (review.builder() != null) {
            detail += " • " + site.queue().getFirst().plan().key + " • builder " + label(level, review.builder());
            if (!CampExpansion.enabled(level)) detail += " • mob griefing disabled";
            else if (!level.hasChunkAt(CivilianDelivery.position(data.depot(site)))) detail += " • depot unloaded";
            else if (!clear(level,data,site,player,false)) detail += " • check plot, access route or unloaded terrain";
        }
        player.sendSystemMessage(Component.literal("Governor " + label(level, office.citizen()) + " • "
                + office.mode().key + " • " + detail + " • " + gov.modeEvidence(site)));
        var rain=gov.rainPlot(site);
        if(held) {
            if(rain!=null) player.sendSystemMessage(Component.literal("Revoke the unused plot with /afterfall governor unmark. This will not release supplies."));
        } else if(rain!=null) player.sendSystemMessage(Component.literal("Rain shelter allowed once at "+rain.x()+", "+rain.y()+", "+rain.z()+". Auto needs rain on a builder, clear access, 8 oak logs and 9 oak planks. /afterfall governor unmark"));
        else if(action.equals("status")) player.sendSystemMessage(Component.literal("Optional rain shelter on idle land. Stand at its center and use /afterfall governor rainplot."));
        ConstructionCommands.describeDepot(player, data.depot(site));
        PaidCellResolution.describe(player,data,site);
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

    static boolean available(ServerLevel level, SettlementData data, Settlement site, UUID id) {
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

    static void notifyFounder(ServerLevel level, SettlementData data, Settlement site) {
        if(!data.governors.pendingNotice(site) || !CampExpansion.enabled(level) || !founder(level,site.owner())
                || !(level.getPlayerByUUID(site.owner()) instanceof ServerPlayer player)) return;
        data.governors.takeNotice(site,id->available(level,data,site,id),
                        level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT))
                .ifPresent(plan->player.sendSystemMessage(Component.literal(Governor.suggestionText(plan))));
    }

    static void dispatch(ServerLevel level, SettlementData data, Settlement site) {
        if(data.governors.shelterIfExposed(level,site)) {
            level.getPlayerByUUID(site.owner()).sendSystemMessage(Component.literal("Governor queued a rain shelter on your marked plot."));
            return;
        }
        notifyFounder(level,data,site);
        var office = data.governors.office(site);
        if (office != null && office.mode()==Governor.Mode.AUTO && !data.assigned(site) && !data.warehouse.busy(site) && !site.queue().isEmpty()
                && data.depot(site)!=null && CampExpansion.enabled(level) && founder(level, site.owner())
                && level.getPlayerByUUID(site.owner()) instanceof ServerPlayer player
                && clear(level,data,site,player,false)) {
            data.governors.dispatch(site, id -> available(level, data, site, id));
        }
    }

    static boolean permitted(ServerLevel level, SettlementData data, Settlement site) {
        return CampExpansion.enabled(level) && founder(level, site.owner())
                && data.governors.permitted(site, id -> available(level, data, site, id));
    }

    static boolean canDeliver(ServerLevel level, SettlementData data, Settlement site, Villager worker, ServerPlayer player) {
        return player != null && permitted(level, data, site) && EventHooks.canEntityGrief(level, worker)
                && level.isPositionEntityTicking(CivilianDelivery.position(data.depot(site))) && clear(level,data,site,player,false);
    }

    static boolean clear(ServerLevel level, SettlementData data, Settlement site, ServerPlayer player, boolean placed) {
        return GovernorSurvey.check(level,data,site,player,null,null,placed) == GovernorSurvey.Result.CLEAR;
    }
}
