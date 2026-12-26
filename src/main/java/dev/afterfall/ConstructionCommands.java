package dev.afterfall;

import static dev.afterfall.Construction.*;
import static dev.afterfall.SettlementRoster.*;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.UUID;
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

/** Manual authorization for a single crew placement, with the player's own stack and permissions. */
final class ConstructionCommands {
    private static final String KEY = "message.afterfall.build.";

    private ConstructionCommands() {}

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var build = Commands.literal("build").requires(source -> AfterfallConfig.ALPHA4_SETTLEMENTS.get());
        build.executes(c -> run(c.getSource().getPlayerOrException(), null, 0));
        build.then(Commands.literal("status").executes(c -> run(c.getSource().getPlayerOrException(), null, 0)));
        build.then(Commands.literal("work").executes(c -> run(c.getSource().getPlayerOrException(), null, -1)));
        build.then(Commands.literal("cancel").then(Commands.argument("slot", IntegerArgumentType.integer(1, LIMIT))
                .executes(c -> run(c.getSource().getPlayerOrException(), null, IntegerArgumentType.getInteger(c, "slot")))));
        var queue = Commands.literal("queue");
        queue.then(Commands.literal("shelter").executes(c -> run(c.getSource().getPlayerOrException(), Plan.SHELTER_V1, 0)));
        queue.then(Commands.literal("barricade").executes(c -> run(c.getSource().getPlayerOrException(), Plan.BARRICADE_V1, 0)));
        return build.then(queue);
    }

    private static int run(ServerPlayer player, Plan plan, int action) {
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get() || !player.isAlive() || player.isSpectator()
                || player.level().dimension() != Level.OVERWORLD) return fail(player, "unavailable");
        var data = SettlementData.get(player.getServer()).orElse(null);
        if (data == null) return fail(player, "unavailable");
        var owned = data.settlements().stream().filter(s -> s.kind() == Owner.PLAYER
                && s.owner().equals(player.getUUID())).limit(2).toList();
        if (owned.size() != 1) return fail(player, "owner");
        var site = owned.getFirst();
        if (site.queue().isEmpty() && site.project().isPresent()) return fail(player, "legacy");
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

    private static void describe(ServerPlayer player, Order order, int slot, int done) {
        var plan = order.plan();
        var cell = plan.cells.get(done);
        player.sendSystemMessage(Component.translatable(KEY + "status", slot, plan.key, order.x(), order.y(), order.z(),
                done, plan.cells.size(), plan.remaining(Material.OAK_LOG, done), plan.remaining(Material.OAK_PLANKS, done),
                plan.remaining(Material.COBBLESTONE, done), block(cell.material()).getName(), position(order, cell).toShortString()));
    }

    private static int queue(ServerPlayer player, SettlementData data, Settlement site, Plan plan) {
        if (!(player.pick(player.blockInteractionRange(), 1, false) instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) return fail(player, "aim");
        BlockPos center = hit.getBlockPos().above();
        if (Math.hypot((double) center.getX() - site.x(), (double) center.getZ() - site.z()) > 32) {
            return fail(player, "distance");
        }
        var level = player.serverLevel();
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
        var order = new Order(UUID.randomUUID(), plan, center.getX(), center.getY(), center.getZ());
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
        for (int i = 0; i <= done; i++) {
            var step = order.plan().cells.get(i);
            var prior = position(order, step);
            if (!level.hasChunkAt(prior) || (step.dy() == 0
                    && !level.getBlockState(prior.below()).isFaceSturdy(level, prior.below(), Direction.UP))
                    || (i < done && !level.getBlockState(prior).is(block(step.material())))) {
                return fail(player, "repair", prior.toShortString());
            }
        }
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

    private static BlockPos position(Order order, Cell cell) {
        return new BlockPos(order.x() + cell.dx(), order.y() + cell.dy(), order.z() + cell.dz());
    }

    private static Block block(Material material) {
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
