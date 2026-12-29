package dev.afterfall;

import static dev.afterfall.Construction.*;
import static dev.afterfall.SettlementRoster.*;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.UUID;
import java.util.Optional;
import net.minecraft.world.item.ItemStack;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Only an unambiguous settlement owner can authorize work or transfer supplies. */
final class ConstructionCommands {
    private static final String KEY = "message.afterfall.build.";

    private ConstructionCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var build = Commands.literal("build").requires(source -> source.getEntity() instanceof ServerPlayer
                && AfterfallConfig.ALPHA4_SETTLEMENTS.get());
        build.executes(c -> run(c.getSource().getPlayerOrException(), null, 0));
        build.then(Commands.literal("status").executes(c -> run(c.getSource().getPlayerOrException(), null, 0)));
        for (var action : Action.values()) {
            build.then(Commands.literal(action.name().toLowerCase(java.util.Locale.ROOT))
                    .executes(c -> manage(c.getSource().getPlayerOrException(), action)));
        }
        build.then(Commands.literal("work").executes(c -> run(c.getSource().getPlayerOrException(), null, -1)));
        build.then(Commands.literal("cancel").then(Commands.argument("slot", IntegerArgumentType.integer(1, LIMIT))
                .executes(c -> run(c.getSource().getPlayerOrException(), null, IntegerArgumentType.getInteger(c, "slot")))));
        var queue = Commands.literal("queue");
        queue.then(Commands.literal("shelter").executes(c -> run(c.getSource().getPlayerOrException(), Plan.SHELTER_V1, 0)));
        queue.then(Commands.literal("barricade").executes(c -> run(c.getSource().getPlayerOrException(), Plan.BARRICADE_V1, 0)));
        return build.then(queue);
    }

    private enum Action { SUPPLY, DELEGATE, PAUSE, WITHDRAW }

    private static int manage(ServerPlayer player, Action operation) {
        return run(player, null, 0, operation);
    }

    private static int run(ServerPlayer player, Plan plan, int action) {
        return run(player, plan, action, null);
    }

    private static int run(ServerPlayer player, Plan plan, int action, Action operation) {
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get() || !player.isAlive() || player.isSpectator()
                || player.level().dimension() != Level.OVERWORLD) return fail(player, "unavailable");
        var data = SettlementData.get(player.getServer()).orElse(null);
        if (data == null) return fail(player, "unavailable");
        var owned = data.settlements().stream().filter(s -> s.kind() == Owner.PLAYER
                && s.owner().equals(player.getUUID())).limit(2).toList();
        if (owned.size() != 1) return fail(player, "owner");
        var site = owned.getFirst();
        if (data.disputed(site)) {
            player.sendSystemMessage(Component.literal("Construction paused after an interrupted save. Stock is held because a delivery could not be verified."));
            return 0;
        }
        if (site.queue().isEmpty() && site.project().isPresent()) return fail(player, "legacy");
        if (operation != null) return transfer(player, data, site, operation);
        if (action == 0 && plan == null) describeDepot(player, data.depot(site));
        if (data.assigned(site) && (plan != null || action < 0)) return fail(player, "active");
        if (plan != null) return queue(player, data, site, plan);
        if (action > 0) {
            if (!data.cancel(site, action - 1)) return fail(player, "slot");
            player.sendSystemMessage(Component.translatable(KEY + "cancel", action));
            return 1;
        }
        if (site.queue().isEmpty()) return fail(player, "empty");
        if (action < 0) return work(player, data, site);
        for (int i = 0; i < site.queue().size(); i++) {
            describe(player, site.queue().get(i), i + 1, i == 0 ? completed(site) : 0);
        }
        return site.queue().size();
    }

    static void describeDepot(ServerPlayer player, Depot depot) {
        if (depot == null) return;
        String state = depot.worker().isEmpty() ? "paused" : depot.prepared() > 0 ? "prepared"
                : depot.carrying() ? "carrying" : "collecting";
        player.sendSystemMessage(Component.translatable(KEY + "stock", CivilianDelivery.position(depot).toShortString(),
                depot.stone(), depot.logs(), depot.planks(), Component.translatable(KEY + state, depot.prepared())));
    }

    private static int transfer(ServerPlayer player, SettlementData data, Settlement site, Action operation) {
        var before = data.depot(site);
        var held = player.getMainHandItem();
        var level = player.serverLevel();
        if (operation == Action.PAUSE) {
            if (!data.assigned(site) && data.governors.setMode(site, player.getUUID(), Governor.Mode.PAUSED)) {
                player.sendSystemMessage(Component.literal("Governor paused."));
                return 1;
            }
            if (!data.assigned(site) || !data.update(site, before, before.assign(Optional.empty()))) {
                return fail(player, "depot");
            }
        } else {
            if (player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || !player.mayBuild()) {
                return fail(player, "depot");
            }
            var pos = before == null ? player.blockPosition() : CivilianDelivery.position(before);
            var permit = operation == Action.SUPPLY && site.queue().isEmpty() ? data.governors.rainPlot(site) : null;
            boolean atCenter = permit != null && player.blockPosition().equals(new BlockPos(permit.x(),permit.y(),permit.z()));
            if (atCenter && before == null) pos = GovernorSurvey.approach(site.x(), site.z(), permit);
            boolean atApproach = atCenter && pos.equals(GovernorSurvey.approach(site.x(), site.z(), permit));
            boolean nearby = atApproach ? pos.closerToCenterThan(player.getEyePosition(), player.blockInteractionRange())
                    : pos.closerToCenterThan(player.position(), 3);
            if (!nearby || (atApproach && !level.hasChunkAt(pos)) || !level.mayInteract(player, pos)
                    || !level.getWorldBorder().isWithinBounds(pos)) return fail(player, "depot");
            if (operation == Action.DELEGATE) {
                if (before == null || data.assigned(site) || site.queue().isEmpty()) return fail(player, "depot");
                var worker = builder(level, site, pos);
                if (worker == null || !data.update(site, before, before.assign(Optional.of(worker.getUUID())))) {
                    return fail(player, "crew");
                }
            } else if (operation == Action.SUPPLY) {
                if (held.isEmpty() || !held.getComponentsPatch().isEmpty()) return fail(player, "depot");
                var rain=permit;
                if(rain!=null && !GovernorCommands.founder(level,site.owner())) return fail(player,"depot");
                if ((rain!=null || GovernorSurvey.required(data,site)) && GovernorSurvey.check(level,data,site,player,rain,pos,false)
                        != GovernorSurvey.Result.CLEAR) return 0;
                var stock = before == null ? new Depot(pos.getX(), pos.getY(), pos.getZ(), 0, 0, 0,
                        Optional.empty(), false) : before;
                for (var material : Material.values()) {
                    if (!held.is(block(material).asItem())) continue;
                    int room=rain==null?0:rain.plan().remaining(material,0)-stock.count(material);
                    var after=rain==null?stock.supply(site,material,held.getCount())
                            :room<=0?stock:stock.change(material,Math.min(room,held.getCount()));
                    if (after == stock || !data.update(site, before, after)) return fail(player, "depot");
                    held.shrink(after.count(material) - stock.count(material));
                    describeDepot(player, after);
                    return 1;
                }
                return fail(player, "depot");
            } else {
                if (before == null || !held.isEmpty() || data.assigned(site)) return fail(player, "depot");
                for (var material : Material.values()) {
                    if (before.count(material) == 0) continue;
                    if (!data.update(site, before, before.withdraw(material))) return fail(player, "depot");
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(block(material), before.count(material)));
                    break;
                }
            }
        }
        if (data.depot(site) == null) player.sendSystemMessage(Component.translatable(KEY + "cleared"));
        else describeDepot(player, data.depot(site));
        return 1;
    }

    private static void describe(ServerPlayer player, Order order, int slot, int done) {
        var plan = order.plan();
        var cell = plan.cells.get(done);
        player.sendSystemMessage(Component.translatable(KEY + "status", slot, plan.key, order.x(), order.y(), order.z(),
                done, plan.cells.size(), plan.remaining(Material.OAK_LOG, done), plan.remaining(Material.OAK_PLANKS, done),
                plan.remaining(Material.COBBLESTONE, done), block(cell.material()).getName(), position(order, cell).toShortString()));
    }

    static int claimCamp(net.minecraft.world.entity.player.Player player, SettlementData data, Settlement site) {
        if (data.disputed(site) || data.settlement(site.id()) != site) return 0;
        if (!player.getMainHandItem().isEmpty()) return 0;
        UUID owner = player.getUUID();
        var root = player.getPersistentData();
        String key = net.minecraft.world.entity.player.Player.PERSISTED_NBT_TAG;
        if (root.contains(key) && !root.contains(key, net.minecraft.nbt.Tag.TAG_COMPOUND))
            return 0;
        var markers = root.getCompound(key);
        java.util.function.Predicate<RefundJournal.Credit> near = c ->
                new BlockPos(c.x(), c.y(), c.z()).closerToCenterThan(player.position(), 4);
        java.util.function.IntPredicate give = amount -> {
            if (!player.getMainHandItem().isEmpty()) return false;
            var grant = new ItemStack(Blocks.COBBLESTONE, amount);
            player.setItemInHand(InteractionHand.MAIN_HAND, grant);
            if (player.getMainHandItem() == grant && grant.getCount() == amount
                    && grant.is(Blocks.COBBLESTONE.asItem())) return true;
            if (player.getMainHandItem() == grant) player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            return false;
        };
        // Retry older unpaid returns before cancelling any new job.
        int amount = data.refunds.redeem(site, owner, markers, near, give);
        if (amount == 0) {
            var released = data.pendingReturn(site, owner);
            if (released != null && new BlockPos(released.x(), released.y(), released.z())
                    .closerToCenterThan(player.position(), 4)) {
                if (!data.reclaimReturn(site, owner, released)) return 0;
            } else {
                var depot = data.depot(site);
                if (depot == null || !CivilianDelivery.position(depot).closerToCenterThan(player.position(), 4)
                        || !data.reclaim(site, owner, depot)) return 0;
            }
            amount = data.refunds.redeem(site, owner, markers, near, give);
        }
        if (amount <= 0) return 0;
        root.put(key, markers);
        return amount;
    }

    static int camp(ServerPlayer player, boolean reclaim) {
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get() || !player.isAlive() || player.level().dimension() != Level.OVERWORLD
                || player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || !player.mayBuild()) return 0;
        var data = SettlementData.get(player.getServer()).orElse(null);
        if (data == null) return fail(player, "unavailable");
        var nearby = data.settlements().stream().filter(s -> s.kind() == Owner.FACTION
                && Math.hypot(player.getX() - s.x(), player.getZ() - s.z()) < 12).limit(2).toList();
        if (nearby.size() != 1) return fail(player, "camp");
        var site = nearby.getFirst();
        if (data.disputed(site)) {
            player.sendSystemMessage(Component.literal("Construction paused after an interrupted save. Stock is held because a delivery could not be verified."));
            return 0;
        }
        var stack = player.getMainHandItem();
        if (reclaim) {
            int amount = claimCamp(player, data, site);
            if (amount <= 0) return fail(player, "return");
            player.sendSystemMessage(Component.translatable(KEY + "returned", amount));
            return 1;
        }
        var level = player.serverLevel();
        var origin = player.blockPosition();
        if (!site.queue().isEmpty() || !stack.is(Blocks.COBBLESTONE.asItem()) || stack.getCount() < 3
                || !stack.getComponentsPatch().isEmpty() || !level.mayInteract(player, origin)
                || !(level.getEntity(site.owner()) instanceof Villager founder) || founder.isNoAi()
                || !origin.closerToCenterThan(founder.position(), 8) || !LocalResponders.safe(level, founder)
                || founder.isInWall()) return fail(player, "camp");
        return queue(player, data, site, Plan.BARRICADE_V1);
    }

    private static int queue(ServerPlayer player, SettlementData data, Settlement site, Plan plan) {
        if (!(player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) return fail(player, "aim");
        BlockPos center = hit.getBlockPos().above();
        if (Math.hypot((double) center.getX() - site.x(), (double) center.getZ() - site.z()) > 32) {
            return fail(player, "distance");
        }
        var level = player.serverLevel();
        var order = new Order(UUID.randomUUID(), plan, center.getX(), center.getY(), center.getZ());
        if (GovernorSurvey.required(data,site)) {
            var survey = GovernorSurvey.approve(level,data,site,player,order);
            if (survey == GovernorSurvey.Result.WAIT) return 0;
            if (survey != GovernorSurvey.Result.CLEAR) return fail(player,"ground");
            describe(player,order,site.queue().size()+1,0);
            return 1;
        }
        for (int x = -1; x <= 1; x++) {
            for (int z = -plan.depth / 2; z <= plan.depth / 2; z++) {
                var pos = center.offset(x, 0, z);
                if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                        || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
                    return fail(player, "ground");
                }
                for (int y = 0; y < plan.height; y++) {
                    var cell = pos.above(y);
                    if (level.isOutsideBuildHeight(cell) || !level.isEmptyBlock(cell)
                            || !level.mayInteract(player, cell)) return fail(player, "ground");
                }
            }
        }
        if (site.kind() == Owner.FACTION) {
            var origin = player.blockPosition();
            var stock = new Depot(origin.getX(), origin.getY(), origin.getZ(), 3, 0, 0,
                    Optional.of(site.owner()), false, 0, Optional.of(player.getUUID()));
            if (!data.fundWall(site, order, stock)) return fail(player, "conflict");
            player.getMainHandItem().shrink(3);
            describeDepot(player, stock);
            return 1;
        }
        if (!data.enqueue(site, order)) return fail(player, "conflict");
        describe(player, order, site.queue().size() + 1, 0);
        return 1;
    }

    private static int work(ServerPlayer player, SettlementData data, Settlement site) {
        var level = player.serverLevel();
        var order = site.queue().getFirst();
        int done = completed(site);
        var cell = order.plan().cells.get(done);
        var pos = position(order, cell);
        var block = block(cell.material());
        var stack = player.getMainHandItem();
        if (player.gameMode.getGameModeForPlayer() != GameType.SURVIVAL || !player.mayBuild()
                || !stack.is(block.asItem()) || !stack.getComponentsPatch().isEmpty()) {
            return fail(player, "material", block.getName());
        }
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !player.canInteractWithBlock(pos, 0) || !level.mayInteract(player, pos)
                || !player.mayUseItemAt(pos, Direction.UP, stack) || !level.isEmptyBlock(pos)
                || level.clip(new ClipContext(player.getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE, player)).getType() != HitResult.Type.MISS) {
            return fail(player, "blocked", pos.toShortString());
        }
        var damaged = damaged(level, site, data.depot(site), done);
        if (damaged != null) return fail(player, "repair", damaged.toShortString());
        var builder = builder(level, site, pos);
        if (builder == null) return fail(player, "crew");
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        int count = stack.getCount();
        if (!data.work(site, cell.material(), () -> stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit))
                .consumesAction() && level.getBlockState(pos).is(block) && stack.getCount() == count - 1)) {
            return fail(player, "blocked", pos.toShortString());
        }
        builder.swing(InteractionHand.MAIN_HAND, true);
        if (done + 1 == order.plan().cells.size()) player.sendSystemMessage(Component.translatable(KEY + "done", order.plan().key));
        else describe(player, order, 1, done + 1);
        return 1;
    }

    static BlockPos damaged(ServerLevel level, Settlement site, Depot depot, int done) {
        var order=site.queue().getFirst();
        for (int i = 0; i <= done; i++) {
            var step = order.plan().cells.get(i);
            var prior = position(order, step);
            if (!level.hasChunkAt(prior) || (step.dy() == 0
                    && !level.getBlockState(prior.below()).isFaceSturdy(level, prior.below(), Direction.UP))
                    || (i < done && !level.getBlockState(prior).is(block(step))
                    && !(level.isEmptyBlock(prior) && PaidCellResolution.left(level,site,i,depot)))) {
                return prior;
            }
        }
        return null;
    }

    private static Villager builder(ServerLevel level, Settlement site, BlockPos pos) {
        for (var worker : level.getEntitiesOfClass(Villager.class, new AABB(pos).inflate(8))) {
            if (worker.isNoAi() || !pos.closerToCenterThan(worker.position(), 8)) continue;
            var person = SettlementData.resolve(worker).orElse(null);
            if (person != null && person.role() == Role.CIVILIAN && person.skills().construction() > 0
                    && person.settlement().filter(site.id()::equals).isPresent() && LocalResponders.safe(level, worker)) {
                return worker;
            }
        }
        return null;
    }

    static BlockPos position(Order order, Cell cell) {
        return new BlockPos(order.x() + cell.dx(), order.y() + cell.dy(), order.z() + cell.dz());
    }

    static Block block(Cell cell) {
        return switch (cell.symbol()) {
            case 'V' -> Blocks.GLASS_PANE;
            case 'B' -> Blocks.BARREL;
            case 'S' -> Blocks.SMOKER;
            case 'H' -> Blocks.HAY_BLOCK;
            case 'K' -> Blocks.PUMPKIN;
            case 'M' -> Blocks.MELON;
            case 'D' -> Blocks.COMPOSTER;
            case 'W' -> Blocks.WATER_CAULDRON;
            case 'I' -> Blocks.IRON_BARS;
            case 'U' -> Blocks.FURNACE;
            case 'A' -> Blocks.ANVIL;
            case 'T' -> Blocks.CRAFTING_TABLE;
            case 'J' -> Blocks.LADDER;
            case 'F' -> Blocks.OAK_FENCE;
            case 'G' -> Blocks.OAK_FENCE_GATE;
            case 'N' -> Blocks.WHITE_WOOL;
            case 'R' -> Blocks.RED_WOOL;
            case 'Q' -> Blocks.CARTOGRAPHY_TABLE;
            default -> block(cell.material());
        };
    }

    static Block block(Material material) {
        return switch (material) {
            case COBBLESTONE -> Blocks.COBBLESTONE;
            case OAK_LOG -> Blocks.OAK_LOG;
            case OAK_PLANKS -> Blocks.OAK_PLANKS;
        };
    }

    private static int fail(ServerPlayer player, String message, Object... args) {
        player.sendSystemMessage(Component.translatable(KEY + message, args));
        return 0;
    }
}
