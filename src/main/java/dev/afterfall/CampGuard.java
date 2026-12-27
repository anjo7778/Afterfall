package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/** Camp membership is the assignment. Never synthesize a player issuer or spawn personnel. */
final class CampGuard {
    private CampGuard() {}

    static boolean vacancy(Settlement site, CampStock stock, List<Survivor> people) {
        if (site.kind() != Owner.FACTION) return false;
        long uniformed = people.stream().filter(p -> p.role() != Role.CIVILIAN
                && p.settlement().filter(site.id()::equals).isPresent()).count();
        return uniformed < 1L + stock.growth().count(Construction.Plan.GUARD_STATION_V1);
    }

    private static BlockPos post(ServerLevel level, Settlement site) {
        var column = new BlockPos(site.x(), 0, site.z());
        if (!level.isPositionEntityTicking(column)) return null;
        return level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
    }

    static Role role(Responder guard) {
        return switch (guard.role) {
            case POLICE -> Role.POLICE;
            case SOLDIER -> Role.MILITARY;
            default -> null;
        };
    }

    static boolean assigned(ServerLevel level, Responder guard) {
        if (level.dimension() != Level.OVERWORLD || !SquadOrder.enabled() || !CampExpansion.enabled(level)
                || !guard.availableForOrders()) return false;
        var data = SettlementData.get(level.getServer()).orElse(null);
        if (data == null) return false;
        var site = data.memberHome(guard.getUUID());
        if (site == null || site.kind() != Owner.FACTION || !data.camps.contains(site)
                || SettlementData.resolve(guard).filter(p -> p.role() == role(guard)).isEmpty()) return false;
        var center = post(level, site);
        if (center == null || !center.closerToCenterThan(guard.position(), 24)) {
            guard.stopOrderActions();
            return true;
        }
        SquadOrder.guardPost(level, guard, center,
                SquadOrder.duty(SquadOrder.Mode.PATROL, data.canWorkAway(guard.getUUID())));
        return true;
    }

    static void watch(ServerLevel level, SettlementData data, long now) {
        if (now % Ration.INTERVAL >= 20 && level.getServer().getTickCount() % 80 != 0) return;
        var people = data.survivors();
        for (var site : data.settlements()) {
            if (site.kind() != Owner.FACTION || !data.camps.contains(site)) continue;
            var center = post(level, site);
            if (center == null) continue;
            var stock = data.camps.get(site);
            if (now % Ration.INTERVAL < 20 && Responder.enabled() && stock.safe(now)
                    && vacancy(site, stock, people) && recruit(level, data, site, center, now)) continue;
            boolean staffed = people.stream().anyMatch(p -> p.role() != Role.CIVILIAN
                    && p.settlement().filter(site.id()::equals).isPresent()
                    && Responder.enabled() && level.getEntity(p.id()) instanceof Responder guard && guard.availableForOrders()
                    && data.canWorkAway(p.id()));
            if (staffed || !stock.safe(now)) continue;
            var depot = data.depot(site);
            UUID worker = depot == null ? null : depot.worker().orElse(null);
            // A civilian watches the approaches. Vanilla flight and shelter behavior still take priority.
            people.stream().filter(p -> lookout(site, p, worker) && data.canWorkAway(p.id()))
                    .sorted(Comparator.comparing(Survivor::id))
                    .map(p -> level.getEntity(p.id())).filter(Villager.class::isInstance).map(Villager.class::cast)
                    .filter(v -> !v.isNoAi() && !v.isPassenger() && !v.isInWall() && LocalResponders.safe(level, v)
                            && CampExpansion.freeForWork(v) && center.closerToCenterThan(v.position(), 16))
                    .findFirst().ifPresent(v -> GuardPatrol.step(level, v, center, 8));
        }
    }

    static boolean lookout(Settlement site, Survivor person, UUID worker) {
        return site.kind() == Owner.FACTION && person.role() == Role.CIVILIAN
                && person.settlement().filter(site.id()::equals).isPresent()
                && !person.id().equals(site.owner()) && !person.id().equals(worker)
                && person.needs().hunger() < Ration.MEAL;
    }

    private static boolean recruit(ServerLevel level, SettlementData data, Settlement site, BlockPos center, long now) {
        for (var guard : level.getEntitiesOfClass(Responder.class, new AABB(center).inflate(16, 6, 16))) {
            var role = role(guard);
            if (role == null || guard.hasCustomName() || guard.isInWall() || guard.order() != null || !guard.canTransfer()
                    || !center.closerToCenterThan(guard.position(), 16) || !level.isPositionEntityTicking(guard.blockPosition())
                    || level.players().stream().anyMatch(player -> guard.distanceToSqr(player) < 32 * 32)
                    || SettlementData.resolve(guard).isPresent()) continue;
            if (!data.joinCamp(site, guard.getUUID(), now, role)) return false;
            guard.leavePost();
            return true;
        }
        return false;
    }
}
