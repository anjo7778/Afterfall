package dev.afterfall;

import static dev.afterfall.ConstructionCommands.*;

import dev.afterfall.SettlementRoster.Settlement;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Local construction under the approving player’s current permissions. Never acquire chunk tickets or access nearby inventories. */
final class CivilianDelivery {
    private CivilianDelivery() {}

    static BlockPos position(Depot depot) {
        return new BlockPos(depot.x(), depot.y(), depot.z());
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        int tick = server.getTickCount();
        if (tick % 10 != 0 || !AfterfallConfig.ALPHA4_SETTLEMENTS.get()) return;
        var data = SettlementData.get(server).orElse(null);
        if (data == null) return;
        var ids = data.deliverySites();
        for (int i = 0; i < Math.min(8, ids.size()); i++) {
            var site = data.settlement(ids.get(Math.floorMod(tick / 10 * 8 + i, ids.size())));
            if (!data.disputed(site) && data.assigned(site)) step(server.overworld(), data, site, data.depot(site));
        }
    }

    private static void step(ServerLevel level, SettlementData data, Settlement site, Depot depot) {
        var origin = position(depot);
        boolean autonomous = data.camps.get(site).building();
        ServerPlayer player = level.getPlayerByUUID(depot.sponsor().orElse(site.owner())) instanceof ServerPlayer p ? p : null;
        if (!level.hasChunkAt(origin)
                || !(level.getEntity(depot.worker().orElseThrow()) instanceof Villager worker)
                || worker.isNoAi() || worker.isPassenger() || !CampExpansion.freeForWork(worker)
                || !LocalResponders.safe(level, worker)) return;
        var order = site.queue().getFirst();
        int done = Construction.completed(site);
        var cell = order.plan().cells.get(done);
        var pos = ConstructionCommands.position(order, cell);
        if (!level.hasChunkAt(pos) || depot.count(cell.material()) == 0) return;
        boolean governed = data.governors.managed(site);
        if (governed && !GovernorCommands.canDeliver(level, data, site, worker, player)) return;
        if (autonomous) {
            if (!CampExpansion.canBuild(level, data, site, worker, pos)) return;
        } else {
            if (player == null || !player.isAlive() || !player.mayBuild()
                    || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) return;
            if (!origin.closerToCenterThan(player.position(), 48) || !pos.closerToCenterThan(player.position(), 48)) {
                if ((!governed && CampLife.activity(level, site, depot, worker) != CampLife.Activity.REMOTE)
                        || worker.isInWall() || !data.canWorkAway(worker.getUUID())) return;
            }
        }

        if (!depot.ready()) {
            if (!origin.closerToCenterThan(worker.position(), 2) || !visible(level, worker, origin)) walk(worker, origin);
            else data.update(site, depot, depot.pickup(cell.material()));
            return;
        }

        // Upper courses are assembled from the edge of the NPC worksite.
        boolean upper = (autonomous || governed) && cell.dy() >= 2;
        if (!pos.closerToCenterThan(worker.position(), upper ? 6.0 : 3.5)
                || worker.getBoundingBox().intersects(new AABB(pos)) || (!upper && !visible(level, worker, pos))) {
            // Approach from outside the footprint, alternating sides if a finished post blocks the view.
            int edge = order.plan().depth / 2 + 1;
            int side = cell.dz() < 0 ? -1 : 1;
            int across = order.plan().width / 2 + 1;
            var approach = switch ((int) ((level.getGameTime() / 100) % 4)) {
                case 0 -> new BlockPos(order.x() - across, order.y(), pos.getZ());
                case 1 -> new BlockPos(pos.getX(), order.y(), order.z() + side * edge);
                case 2 -> new BlockPos(order.x() + across, order.y(), pos.getZ());
                default -> new BlockPos(pos.getX(), order.y(), order.z() - side * edge);
            };
            if (level.hasChunkAt(approach)) walk(worker, approach);
            return;
        }

        if (!level.getWorldBorder().isWithinBounds(pos) || !level.isEmptyBlock(pos)
                || damaged(level, site, depot, done) != null) return;
        if (autonomous) {
            if (data.deliver(site, depot, () -> CampExpansion.place(level, worker, pos, cell))) {
                worker.swing(InteractionHand.MAIN_HAND, true);
            }
            return;
        }
        var block = block(cell.material());
        var stack = new ItemStack(block);
        if (!level.mayInteract(player, pos) || !player.mayUseItemAt(pos, Direction.UP, stack)) return;
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        var context = new UseOnContext(level, player, InteractionHand.MAIN_HAND, stack, hit);
        if (data.deliver(site, depot, () -> {
            if (governed && !GovernorCommands.canDeliver(level,data,site,worker,player)) return false;
            boolean used = stack.useOn(context).consumesAction();
            // Placement callbacks can edit the road or a protected block. Never roll back player edits.
            if (governed && !level.hasChunkAt(pos)) throw new DeliveryReceipts.UncertainPlacement();
            if (governed && (used || !level.isEmptyBlock(pos))
                    && (!used || !stack.isEmpty() || !GovernorCommands.clear(level,data,site,player,true)
                    || !GovernorCommands.permitted(level,data,site))) throw new DeliveryReceipts.UncertainPlacement();
            return used && level.getBlockState(pos).is(block) && stack.isEmpty();
        })) {
            worker.swing(InteractionHand.MAIN_HAND, true);
            if (done + 1 == order.plan().cells.size()) {
                if (site.kind() == SettlementRoster.Owner.FACTION) {
                    player.sendSystemMessage(Component.translatable("message.afterfall.camp.done",
                            site.x(), site.z(), order.plan().key));
                } else {
                    player.sendSystemMessage(Component.translatable("message.afterfall.build.done", order.plan().key));
                    if(governed) GovernorCommands.notifyFounder(level,data,data.settlement(site.id()));
                }
            }
        }
    }

    static boolean visible(ServerLevel level, Villager worker, BlockPos pos) {
        return level.clip(new ClipContext(worker.getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, worker)).getType() == HitResult.Type.MISS;
    }

    static void walk(Villager worker, BlockPos pos) {
        // Vanilla rewrites WALK_TARGET every tick while seeking a prospective workstation.
        // Yield only that reservation during active delivery. Leave established jobs and homes intact.
        var brain = worker.getBrain();
        brain.getMemory(MemoryModuleType.POTENTIAL_JOB_SITE).ifPresent(job -> {
            if (job.dimension() == worker.level().dimension() && worker.level().hasChunkAt(job.pos())) {
                worker.releasePoi(MemoryModuleType.POTENTIAL_JOB_SITE);
                brain.eraseMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
            }
        });
        brain.setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(pos, 0.65F, 0));
    }
}
