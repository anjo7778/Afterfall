package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.Level;

/** One order per guard. The ledger remains authoritative for ownership, including after reload. */
record SquadOrder(Mode mode, UUID issuer, BlockPos anchor, UUID dutyRevision) {
    SquadOrder(Mode mode, UUID issuer, BlockPos anchor) { this(mode,issuer,anchor,null); }
    enum Mode { FOLLOW, HOLD, DEFEND, PATROL }

    private static final String KEY = "AfterfallSquadV1";
    private static final String MESSAGE = "message.afterfall.squad.";

    private static boolean accessible(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer && enabled();
    }

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("squad").requires(SquadOrder::accessible)
                .executes(context -> {
                    if (!accessible(context.getSource())) return 0;
                    context.getSource().getPlayerOrException().sendSystemMessage(Component.translatable(MESSAGE + "help"));
                    return 1;
                });
        for (Mode mode : Mode.values()) {
            String id = mode.name().toLowerCase(Locale.ROOT);
            root.then(Commands.literal(id).requires(SquadOrder::accessible).executes(context -> {
                var player = context.getSource().getPlayerOrException();
                int count = issue(player, mode);
                player.sendSystemMessage(count == 0 ? Component.translatable(MESSAGE + "none")
                        : Component.translatable(MESSAGE + id, count));
                return count;
            }));
        }
        return root;
    }

    static boolean enabled() {
        return AfterfallConfig.ALPHA4_SETTLEMENTS.get() && Responder.enabled();
    }

    static int issue(ServerPlayer player, Mode mode) {
        var level = player.serverLevel();
        if (!enabled() || level.dimension() != Level.OVERWORLD || !player.isAlive() || player.isSpectator()) return 0;
        int count = 0;
        for (var guard : level.getEntitiesOfClass(Responder.class, player.getBoundingBox().inflate(16))) {
            if (guard.distanceToSqr(player) > 256 || !guard.availableForOrders()
                    || !ResidentGuardDuty.permitsSquad(player.getUUID(), guard)) continue;
            guard.order(new SquadOrder(mode, player.getUUID(), guard.blockPosition(), ResidentGuardDuty.revision(guard)));
            count++;
        }
        return count;
    }

    void tick(ServerLevel level, Responder guard) {
        if (!enabled() || level.dimension() != Level.OVERWORLD || !guard.availableForOrders()
                || !ResidentGuardDuty.permitsSquad(issuer, guard)) {
            guard.stopOrderActions();
            return;
        }
        // An older entity save may still carry a squad instruction from before guard duty.
        if (!java.util.Objects.equals(dutyRevision, ResidentGuardDuty.revision(guard))) {
            guard.order(null);
            return;
        }
        if (mode == Mode.FOLLOW) {
            var leader = level.getPlayerByUUID(issuer);
            if (leader == null || leader.isSpectator() || !leader.isAlive()
                    || guard.distanceToSqr(leader) > 24 * 24 || guard.distanceToSqr(leader) <= 4) {
                guard.stopOrderActions();
            } else if ((guard.tickCount + guard.getId()) % 10 == 0) {
                guard.getNavigation().moveTo(leader, 1.1);
            }
            return;
        }

        boolean ready = mode != Mode.PATROL || SettlementData.get(level.getServer())
                .filter(data -> data.canWorkAway(guard.getUUID())).isPresent();
        guardPost(level, guard, anchor, duty(mode, ready));
    }

    static Mode duty(Mode requested, boolean ready) {
        return requested == Mode.PATROL && !ready ? Mode.DEFEND : requested;
    }

    static void guardPost(ServerLevel level, Responder guard, BlockPos anchor, Mode mode) {
        boolean defend = mode == Mode.DEFEND || mode == Mode.PATROL;
        if (mode == Mode.PATROL && (!level.isPositionEntityTicking(anchor)
                || !level.isPositionEntityTicking(guard.blockPosition()))) {
            guard.stopOrderActions();
            return;
        }
        int range = guard.role.defenseRange;
        var target = guard.getTarget();
        if (target != null && (!defend || !(target instanceof Zombie) || !target.isAlive()
                || !anchor.closerToCenterThan(target.position(), range)
                || !anchor.closerToCenterThan(guard.position(), range + 1) || !guard.hasLineOfSight(target))) {
            guard.stopOrderActions();
        }
        if (guard.getTarget() != null || (guard.tickCount + guard.getId()) % 20 != 0) return;
        if (!level.hasChunkAt(anchor) || !anchor.closerToCenterThan(guard.position(), 24)) {
            guard.stopOrderActions();
            return;
        }
        if (defend && anchor.closerToCenterThan(guard.position(), range)) {
            var threat = LocalResponders.threat(level, guard, range, anchor);
            if (threat != null) {
                guard.setTarget(threat);
                return;
            }
        }
        if (mode == Mode.PATROL) {
            GuardPatrol.step(level, guard, anchor);
            return;
        }
        if (!anchor.closerToCenterThan(guard.position(), 1.25)) {
            guard.getNavigation().moveTo(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5, 1.0);
        } else guard.getNavigation().stop();
    }

    void save(CompoundTag tag) {
        var order = new CompoundTag();
        order.putString("Mode", mode.name());
        order.putUUID("Issuer", issuer);
        order.putLong("Anchor", anchor.asLong());
        if (dutyRevision != null) order.putUUID("DutyRevision", dutyRevision);
        tag.put(KEY, order);
    }

    static SquadOrder load(CompoundTag tag) {
        var order = tag.getCompound(KEY);
        if (!order.hasUUID("Issuer") || !order.contains("Anchor", Tag.TAG_LONG)) return null;
        for (Mode mode : Mode.values()) {
            if (mode.name().equals(order.getString("Mode"))) {
                if (order.contains("DutyRevision") && !order.hasUUID("DutyRevision")) return null;
                return new SquadOrder(mode, order.getUUID("Issuer"), BlockPos.of(order.getLong("Anchor")),
                        order.hasUUID("DutyRevision") ? order.getUUID("DutyRevision") : null);
            }
        }
        return null;
    }
}
