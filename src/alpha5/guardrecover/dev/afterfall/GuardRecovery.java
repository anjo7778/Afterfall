package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;

/**
 * Lets the owner of a single-player world settle a depot that {@link GuardHold} has blocked, without cheats. The owner looks
 * into the barrel, reads a summary and confirms it. If anything has changed since, all of that starts again.
 *
 * <p>It only calls the settling that operators already have. It never moves, creates or deletes a round, and gives nobody a
 * permission.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardRecovery {
    enum Answer {
        DONE(""),
        NOT_HERE("Stand at the depot's barrel, within reach"),
        NOT_BLOCKED("This depot is not blocked"),
        NOT_CHECKED("Open the barrel, count and remove any surplus, close it, then try again"),
        CHANGED("The depot or its guards have changed since. Open the barrel and count again"),
        NOT_REVIEWED("Read the summary first, with the same command without confirm"),
        NOT_LOADED("The surroundings are not loaded yet. Wait, then open the barrel and count again");

        final String text;

        Answer(String text) { this.text = text; }
    }

    /** In ticks, for each of the two steps. */
    static final int FRESH = 1200;
    /** As in GuardHold. */
    private static final int REACH = 32;
    private static final String COMMAND = "afterfall_depot_recover";

    /** What the owner has seen: every slot, every receipt of the depot and the last receipt of each of its guards. */
    private record Evidence(List<Tag> slots, List<GuardDepot.Entry> receipts, Map<UUID, UUID> guards) {}

    /** The barrel itself, not its position, so that a replaced or reloaded barrel and another world never match. */
    private record Check(WeakReference<BarrelBlockEntity> barrel, UUID player, Evidence evidence, long until, boolean reviewed) {}

    /** One is enough for one owner. Never saved. */
    private static Check check;

    private GuardRecovery() {}

    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal(COMMAND)
                .requires(source -> AfterfallConfig.ALPHA5_LOGISTICS.get() && direct(source) && local(source.getPlayer()))
                .then(Commands.argument("depot", BlockPosArgument.blockPos())
                        .executes(context -> {
                            var pos = BlockPosArgument.getLoadedBlockPos(context, "depot");
                            var player = context.getSource().getPlayerOrException();
                            var answer = review(player, pos);
                            if (answer == Answer.DONE) player.sendSystemMessage(summary(player.serverLevel(), pos));
                            return tell(player, answer);
                        })
                        .then(Commands.literal("confirm").executes(context -> {
                            var pos = BlockPosArgument.getLoadedBlockPos(context, "depot");
                            var player = context.getSource().getPlayerOrException();
                            var answer = confirm(player, pos);
                            if (answer == Answer.DONE) player.sendSystemMessage(Component.literal("Depot " + pos.toShortString()
                                    + " serves its guards again, with the stock it has now"));
                            return tell(player, answer);
                        }))));
    }

    private static int tell(ServerPlayer player, Answer answer) {
        if (answer == Answer.DONE) return 1;
        player.sendSystemMessage(Component.literal(answer.text).withStyle(ChatFormatting.RED));
        return 0;
    }

    /** Typed by this player. Not a command block, a sign, a function, an advancement or a command run as the player. */
    static boolean direct(CommandSourceStack source) {
        var player = source.getPlayer();
        return player != null && source.source == player && !source.isSilent() && source.getLevel() == player.level();
    }

    /** The owner in the running game itself, and only while the world is closed to others. */
    static boolean local(ServerPlayer player) {
        return !player.isFakePlayer() && player.server.isSingleplayerOwner(player.getGameProfile()) && !player.server.isPublished()
                && player.connection != null && player.connection.getConnection().isMemoryConnection();
    }

    /** Opening again starts over. */
    @SubscribeEvent
    public static void opened(PlayerContainerEvent.Open event) {
        if (check != null && event.getEntity().getUUID().equals(check.player())
                && barrel(event) == check.barrel().get()) check = null;
    }

    /** Only a note of what was seen. It gives no right to anything. */
    @SubscribeEvent
    public static void closed(PlayerContainerEvent.Close event) {
        var barrel = barrel(event);
        if (barrel == null || !(event.getEntity() instanceof ServerPlayer player) || !(barrel.getLevel() instanceof ServerLevel level)
                || !AfterfallConfig.ALPHA5_LOGISTICS.get() || !blocked(GuardGoal.ledger(barrel))) return;
        check = new Check(new WeakReference<>(barrel), player.getUUID(), evidence(level, barrel), level.getGameTime() + FRESH, false);
    }

    private static BarrelBlockEntity barrel(PlayerContainerEvent event) {
        return event.getContainer() instanceof ChestMenu menu && menu.getContainer() instanceof BarrelBlockEntity barrel ? barrel : null;
    }

    /** The first step. Changes nothing in the world. */
    static Answer review(ServerPlayer player, BlockPos pos) {
        var answer = examine(player, pos);
        if (answer == Answer.DONE) check = new Check(check.barrel(), check.player(), check.evidence(),
                player.level().getGameTime() + FRESH, true);
        return answer;
    }

    /** The second step. Works once for each review. */
    static Answer confirm(ServerPlayer player, BlockPos pos) {
        var answer = examine(player, pos);
        if (answer != Answer.DONE) return answer;
        if (!check.reviewed()) return Answer.NOT_REVIEWED;
        check = null;
        if (!GuardHold.settle(player.serverLevel(), pos)) return Answer.NOT_LOADED;
        LogUtils.getLogger().info("Depot {} settled by the owner of this world, stock unchanged", pos.toShortString());
        return Answer.DONE;
    }

    private static Answer examine(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        // The barrel's own rule for how far away its inventory can stay open.
        if (!player.isAlive() || player.isSpectator() || !level.hasChunkAt(pos)
                || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) || !barrel.stillValid(player)) return Answer.NOT_HERE;
        if (!blocked(GuardGoal.ledger(barrel))) return Answer.NOT_BLOCKED;
        if (check == null || check.barrel().get() != barrel || !check.player().equals(player.getUUID())
                || level.getGameTime() > check.until()) return Answer.NOT_CHECKED;
        if (check.evidence().equals(evidence(level, barrel))) return Answer.DONE;
        check = null;
        return Answer.CHANGED;
    }

    /** As in GuardHold, whose block belongs to nobody and has no end. */
    private static boolean blocked(GuardDepot ledger) {
        return ledger.save().stream().anyMatch(entry -> entry.guard().equals(new UUID(0, 0)) && entry.until() == Long.MAX_VALUE);
    }

    /** Without reservations, which come and go while guards ask and have moved nothing. */
    private static Evidence evidence(ServerLevel level, BarrelBlockEntity barrel) {
        var slots = new ArrayList<Tag>();
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            slots.add(barrel.getItem(slot).saveOptional(level.registryAccess()));
        var guards = new HashMap<UUID, UUID>();
        for (var guard : guards(level, barrel.getBlockPos())) guards.put(guard.getUUID(), last(guard));
        return new Evidence(slots, GuardGoal.ledger(barrel).save().stream().filter(GuardDepot.Entry::collected).toList(), guards);
    }

    /** The guards of this depot that have a receipt. */
    private static List<Responder> guards(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(Responder.class, new AABB(pos).inflate(REACH), guard -> guard.isAlive() && last(guard) != null
                && guard.getPersistentData().getCompound(GuardGoal.GUARD).getLong("depot") == pos.asLong());
    }

    private static UUID last(Responder guard) {
        var tag = guard.getPersistentData().getCompound(GuardGoal.GUARD);
        return tag.hasUUID("last") ? tag.getUUID("last") : null;
    }

    private static Component summary(ServerLevel level, BlockPos pos) {
        var barrel = (BarrelBlockEntity) level.getBlockEntity(pos);
        var stock = new TreeMap<String, Integer>();
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) {
            var stack = barrel.getItem(slot);
            GuardWeapon.KNOWN.stream().map(weapon -> weapon.ammo(stack)).filter(ammo -> !ammo.isEmpty()).findFirst()
                    .ifPresent(ammo -> stock.merge(ammo, stack.getCount(), Integer::sum));
        }
        var text = new StringBuilder("Depot ").append(pos.toShortString())
                .append(" may still hold rounds that one of its guards already has.\nRounds in the barrel: ")
                .append(stock.isEmpty() ? "none" : stock);
        var ledger = GuardGoal.ledger(barrel);
        int unknown = 0;
        for (var guard : guards(level, pos)) {
            if (last(guard).equals(ledger.receipt(guard.getUUID()))) continue;
            unknown++;
            text.append("\nGuard at ").append(guard.blockPosition().toShortString()).append(" with an unknown receipt: ")
                    .append(GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).map(GuardWeapon.Gun::loaded).orElse(0))
                    .append(" in the magazine, ").append(guard.getOffhandItem().getCount()).append(" in the other hand");
        }
        if (unknown == 0) text.append("\nThe guard with the unknown receipt is gone. Its rounds may have been dropped nearby.");
        text.append("\nTake any surplus out yourself first. Confirming removes and adds nothing, and lets guards draw what is left.\n");
        var command = "/" + COMMAND + " " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " confirm";
        // Only puts the command into the chat line. The owner still has to send it.
        return Component.literal(text.toString()).append(Component.literal(command).withStyle(style -> style.withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))));
    }
}
