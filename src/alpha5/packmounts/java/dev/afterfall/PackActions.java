package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Stowing, drawing and repacking on the server. While an action runs, nothing has moved: a gun changes its place in one step at the
 * end, a round in one step of its own. So an interruption, a death or a save in between has nothing to undo.
 *
 * <p>Jobs are not saved. Whoever leaves the world starts the action again.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class PackActions {
    enum Action { STOW, DRAW, REFILL_HELD, REFILL_ALL, STOP }

    /** One round each. The pace of the existing loose loading. */
    static final int REFILL_TICKS = 5;
    /** How much slower than a rig swap a gun on the pack always is. */
    static final int SLOWER = 10;

    private static final class Job {
        final Action action;
        final int mount, selected, need;
        final ItemStack held, pack;
        int age, moved;

        Job(ServerPlayer player, PackHost host, Action action, int mount) {
            this.action = action;
            this.mount = mount;
            selected = player.getInventory().selected;
            need = ticks(host, action);
            held = player.getMainHandItem();
            pack = host.read(player, host.packSlot()).copy();
        }

        boolean refills() {
            return action == Action.REFILL_HELD || action == Action.REFILL_ALL;
        }

        /** Another slot, another gun or another pack than at the start. */
        boolean broken(ServerPlayer player, PackHost host) {
            if (action != Action.REFILL_ALL && player.getInventory().selected != selected) return true;
            if (refills()) return false;
            // The gun may change while it cools down, so its own stack is compared and not its data.
            boolean hand = action == Action.STOW ? player.getMainHandItem() == held : player.getMainHandItem().isEmpty();
            return !hand || !ItemStack.matches(host.read(player, host.packSlot()), pack);
        }
    }

    // Server thread only.
    private static final Map<UUID, Job> JOBS = new HashMap<>();

    private PackActions() {}

    static int ticks(PackHost host, Action action) {
        int wanted = switch (action) {
            case STOW -> PackConfig.STOW_TICKS.get();
            case DRAW -> PackConfig.DRAW_TICKS.get();
            default -> 0;
        };
        return Math.max(wanted, host.rigSwapTicks() + SLOWER);
    }

    static boolean active(ServerPlayer player) {
        return JOBS.containsKey(player.getUUID());
    }

    /** The only entrance. Everything the client sends is checked here again. */
    static void request(ServerPlayer player, Action action, int mount) {
        var host = PackHost.current();
        if (host == null || !AfterfallConfig.ALPHA5_LOGISTICS.get()) return;
        if (action == Action.STOP) {
            stop(player, "stopped");
            return;
        }
        // One at a time. A second press neither restarts nor speeds it up.
        if (active(player)) return;
        var refusal = blocked(player, host);
        if (refusal == null) refusal = refusal(player, host, action, mount);
        if (refusal != null) {
            tell(player, refusal);
            return;
        }
        JOBS.put(player.getUUID(), new Job(player, host, action, mount));
        tell(player, action == Action.STOW ? "stowing" : action == Action.DRAW ? "drawing" : "refilling", 0);
    }

    private static String refusal(ServerPlayer player, PackHost host, Action action, int mount) {
        var pack = host.read(player, host.packSlot());
        return switch (action) {
            case STOW -> {
                var gun = player.getMainHandItem();
                var kind = host.kind(pack);
                yield kind.isEmpty() ? "no_pack" : PackMounts.refusal(pack, kind.get(), gun, host.size(gun));
            }
            // Only into an empty hand. No other slot is searched, so nothing can be replaced.
            case DRAW -> host.kind(pack).isEmpty() ? "no_pack" : PackMounts.gun(pack, mount).isEmpty() ? "mount_empty"
                    : player.getMainHandItem().isEmpty() ? null : "hand_full";
            case REFILL_HELD -> !host.magazine(player.getMainHandItem()) ? "no_magazine"
                    : nextRound(player, host, player.getInventory().selected).isEmpty() ? "nothing_to_refill" : null;
            case REFILL_ALL -> nextRound(player, host, -1).isEmpty() ? "nothing_to_refill" : null;
            case STOP -> null;
        };
    }

    /** What stops every action, before it starts and in each tick. */
    private static String blocked(ServerPlayer player, PackHost host) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) return "interrupted";
        if (host.locked(player)) return "busy";
        if (player.isSprinting() || player.isSleeping() || player.isUsingItem()) return "interrupted";
        // The inventory screen of the player itself is unknown to the server. Moving the gun or the pack in it is noticed.
        return player.containerMenu != player.inventoryMenu ? "interrupted" : null;
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) tick(player);
    }

    static void tick(ServerPlayer player) {
        var job = JOBS.get(player.getUUID());
        var host = PackHost.current();
        if (job == null || host == null) return;
        var reason = !AfterfallConfig.ALPHA5_LOGISTICS.get() ? "stopped" : blocked(player, host);
        if (reason == null && job.broken(player, host)) reason = "interrupted";
        if (reason != null) {
            stop(player, reason);
            return;
        }
        job.age++;
        if (job.refills()) {
            if (job.age % REFILL_TICKS == 0) refill(player, host, job);
            return;
        }
        if (job.age < job.need) {
            if (job.age % 10 == 0) tell(player, job.action == Action.STOW ? "stowing" : "drawing", job.age * 100 / job.need);
            return;
        }
        JOBS.remove(player.getUUID());
        tell(player, move(player, host, job) ? job.action == Action.STOW ? "stowed" : "drawn" : "failed");
    }

    private static boolean move(ServerPlayer player, PackHost host, Job job) {
        var pack = host.read(player, host.packSlot()).copy();
        var kind = host.kind(pack);
        var hand = host.read(player, job.selected).copy();
        if (kind.isEmpty()) return false;
        if (job.action == Action.STOW) {
            if (!PackMounts.stow(pack, kind.get(), hand, host.size(hand))) return false;
            hand = ItemStack.EMPTY;
        } else {
            if (!hand.isEmpty()) return false;
            hand = PackMounts.draw(pack, job.mount);
            if (hand.isEmpty()) return false;
        }
        var after = new LinkedHashMap<Integer, ItemStack>();
        after.put(host.packSlot(), pack);
        after.put(job.selected, hand);
        return commit(player, host, after);
    }

    private static void refill(ServerPlayer player, PackHost host, Job job) {
        if (job.action == Action.REFILL_HELD && !host.magazine(host.read(player, job.selected))) {
            stop(player, "interrupted");
            return;
        }
        // Looked up again for every round. A box or magazine that was moved, emptied or dropped is simply found or not found.
        var after = nextRound(player, host, job.action == Action.REFILL_HELD ? job.selected : -1);
        if (after.isEmpty()) {
            JOBS.remove(player.getUUID());
            tell(player, "refilled", job.moved);
        } else if (commit(player, host, after)) {
            tell(player, "refilling", ++job.moved);
        } else {
            stop(player, "failed");
        }
    }

    /** The box and the magazine as they are after one more round, or nothing if no round fits. Changes no slot. */
    private static Map<Integer, ItemStack> nextRound(ServerPlayer player, PackHost host, int only) {
        int[] slots = host.storage(player).toArray();
        for (int target : only >= 0 ? new int[] {only} : slots) {
            var there = host.read(player, target);
            if (there.getCount() != 1 || !host.magazine(there)) continue;
            for (int source : slots) {
                if (source == target || ReserveBox.count(host.read(player, source)) == 0) continue;
                var box = host.read(player, source).copy();
                var magazine = there.copy();
                var loose = ReserveBox.take(box, 1);
                if (loose.isEmpty()) continue;
                host.load(magazine, loose);
                if (!loose.isEmpty()) continue;
                var after = new LinkedHashMap<Integer, ItemStack>();
                after.put(source, box);
                after.put(target, magazine);
                return after;
            }
        }
        return Map.of();
    }

    /** Writes every slot or none, and looks whether each one really holds what it was given. */
    static boolean commit(ServerPlayer player, PackHost host, Map<Integer, ItemStack> after) {
        var before = new LinkedHashMap<Integer, ItemStack>();
        after.keySet().forEach(slot -> before.put(slot, host.read(player, slot).copy()));
        boolean done = false;
        try {
            after.forEach((slot, stack) -> host.write(player, slot, stack.copy()));
            done = after.entrySet().stream().allMatch(each ->
                    ItemStack.matches(host.read(player, each.getKey()), each.getValue()));
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("AF5 pack: slots {} not written, putting them back", after.keySet(), failure);
        }
        if (!done) before.forEach((slot, stack) -> host.write(player, slot, stack));
        host.sync(player);
        return done;
    }

    /** Also for a private stop key. Does nothing without a running action. */
    static void stop(ServerPlayer player, String reason) {
        var job = JOBS.remove(player.getUUID());
        if (job != null) tell(player, reason);
    }

    private static void tell(ServerPlayer player, String key, Object... values) {
        player.displayClientMessage(Component.translatable("message.afterfall.pack." + key, values), true);
    }

    @SubscribeEvent
    public static void hurt(LivingDamageEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) stop(player, "interrupted");
    }

    @SubscribeEvent
    public static void left(PlayerEvent.PlayerLoggedOutEvent event) {
        JOBS.remove(event.getEntity().getUUID());
    }

    /** The game lives on after a single-player world. Its jobs must not. */
    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        JOBS.clear();
    }
}
