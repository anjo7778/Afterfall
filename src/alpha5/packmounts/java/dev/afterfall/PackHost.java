package dev.afterfall;

import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * The only connection to the equipment around the pack. The trial implements it with vanilla slots, a private build with its own.
 * No slot number, weapon class or other mod appears anywhere else.
 *
 * <p>Slot numbers belong to the implementation. The nine hotbar slots have to be 0 to 8, because the gun is always taken from and
 * given to the selected one.
 */
interface PackHost {
    /** The pack this entity wears, or an empty stack. Called on both sides, on the client for every frame. Never changed. */
    ItemStack worn(LivingEntity wearer);

    /** Whether something else already draws the pack itself. */
    boolean drawsPack();

    /** The slot of the worn pack for {@link #read} and {@link #write}. */
    int packSlot();

    /** May return the stack itself or a copy. The caller changes neither. */
    ItemStack read(ServerPlayer player, int slot);

    /** Takes over the stack. A slot that refuses or cuts it is noticed, and then every slot of the step is written back. */
    void write(ServerPlayer player, int slot, ItemStack stack);

    /** Once after the last write of a step. */
    void sync(ServerPlayer player);

    /** Empty for everything that is no pack. */
    Optional<PackMounts.Pack> kind(ItemStack pack);

    /** Empty for everything that is no gun and for a gun whose size nobody has checked. */
    Optional<PackMounts.Size> size(ItemStack gun);

    /** Reloading, bolting, loading loose rounds, swapping a rig: anything that already moves a gun or rounds. */
    boolean locked(ServerPlayer player);

    /** The slowest rig swap. Stowing and drawing take longer than this whatever the settings say. */
    int rigSwapTicks();

    /** Every slot that may hold a box or a magazine, each once. Not the pack itself. */
    IntStream storage(ServerPlayer player);

    /** Loose rounds of a supported weapon mod. */
    boolean round(ItemStack stack);

    boolean magazine(ItemStack stack);

    /**
     * Moves exactly one round from the loose stack, which holds one, into the magazine. If it does not fit, both stay as they are.
     * Both are copies, and nothing is written unless the loose stack is empty afterwards.
     */
    void load(ItemStack magazine, ItemStack loose);

    /** Weight of the stack without what {@link PackWeight#hidden} adds. */
    long grams(ItemStack stack);

    static PackHost current() {
        return Active.host;
    }

    static void install(PackHost host) {
        if (Active.host != null) throw new IllegalStateException("AF5 pack: two hosts, " + Active.host + " and " + host);
        Active.host = host;
    }

    final class Active {
        private static volatile PackHost host;

        private Active() {}
    }
}
