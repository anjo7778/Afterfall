package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** One ambiguous request. No persisted consumption proof, so no automatic release or refund. */
final class PendingBottle {
    private final OwnerDelivery.Trial t;

    PendingBottle(OwnerDelivery.Trial trial) { t = trial; }

    private void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("AF_OWNER failed pending " + message);
    }

    private ItemStack marked() {
        var stack = t.bottle.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putUUID("TrialMeter", t.id());
            tag.putInt("TrialRequest", 1);
        });
        return stack;
    }

    private void swap(int a, int b) {
        var inv = t.player.getInventory();
        var prior = inv.getItem(a);
        inv.setItem(a, inv.getItem(b));
        inv.setItem(b, prior);
        inv.setChanged();
    }

    private String observation() {
        var inv = t.player.getInventory();
        int position = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (ItemStack.matches(marked(), inv.getItem(i))) {
                if (position >= 0) return "duplicate";
                position = i;
            }
        }
        if (position < 0) return "missing";
        if (position == 1) return "original";
        return ItemStack.matches(inv.getItem(1), t.bottle) ? "replacement" : "moved";
    }

    private void check(String state) {
        var inv = t.player.getInventory();
        boolean moved = state.equals("moved");
        boolean missing = state.equals("missing");
        var stone = new ItemStack(Items.STONE, 64);
        require(observation().equals(state), "wrong evidence " + state);
        require(t.data().getUUID("Owner").equals(t.player.getUUID()) && t.data().getUUID("Meter").equals(t.id())
                && t.data().getInt("Requested") == 1 && t.data().contains("Applied", 3)
                && t.data().getInt("Applied") == 0 && t.receipt.getInt("Delivered") == 1, "receipt");
        require(t.inlet.getEnergyStored() == 125 && t.ledger.remaining(t.district) == 7250
                && t.inlet.saveWithFullMetadata(t.player.registryAccess()).getInt("PureMb") == 750, "held balance");
        require(ItemStack.matches(inv.getItem(0), new ItemStack(Items.GLASS_BOTTLE, 2))
                && ItemStack.matches(inv.getItem(1), moved ? stone : t.bottle)
                && ItemStack.matches(inv.getItem(2), new ItemStack(Items.IRON_INGOT))
                && ItemStack.matches(inv.getItem(3), new ItemStack(Items.IRON_INGOT, 63))
                && ItemStack.matches(inv.getItem(4), missing ? new ItemStack(Items.GLASS_BOTTLE) : marked())
                && ItemStack.matches(inv.getItem(5), moved ? t.bottle : stone), "inventory");
        for (int i = 6; i < 36; i++) require(ItemStack.matches(inv.getItem(i), stone), "filler");
        for (int i = 36; i < inv.getContainerSize(); i++) require(inv.getItem(i).isEmpty(), "unexpected extra");
        require(t.player.serverLevel().getEntitiesOfClass(ItemEntity.class, new AABB(t.pos).inflate(6)).isEmpty(), "spill");
    }

    private void replay(String expected) {
        check(expected);
        require(!t.repair(UUID.randomUUID(), 1) && !t.repair(t.id(), 1) && !t.repair(t.id(), 1)
                && !t.repair(t.id(), 2), "accepted ambiguous claim");
        require(t.data().getBoolean("Held") && !t.inlet.canReceive(), "unfenced");
        var port = t.player.serverLevel().getCapability(Capabilities.FluidHandler.BLOCK, t.pos, Direction.DOWN);
        require(port.drain(1, IFluidHandler.FluidAction.EXECUTE).isEmpty(), "held withdrawal");
        check(expected);
        System.out.println("AF_OWNER held " + expected + " reserved=250 stock=750 fe=125");
    }

    boolean authorize() {
        if (t.data().getBoolean("Held") || !observation().equals("original")) {
            t.data().putBoolean("Held", true);
            t.inlet.setChanged();
            AfterfallConfig.ALPHA2_UTILITIES.set(false);
            return false;
        }
        return true;
    }

    private void consume() {
        var inv = t.player.getInventory();
        inv.selected = 4;
        var glass = t.player.getMainHandItem().finishUsingItem(t.player.serverLevel(), t.player);
        require(glass.is(Items.GLASS_BOTTLE) && glass.getCount() == 1, "consumption");
        inv.setItem(4, glass);
        inv.selected = 0;
        inv.setChanged();
    }

    void run(String phase) {
        var inv = t.player.getInventory();
        String first = System.getenv("AF_OBSERVATION");
        if (first != null && !phase.equals("debit")) {
            boolean held = t.data().getBoolean("Held");
            require(held == phase.equals("verify"), "unexpected prior decision");
            System.out.println("AF_OWNER first " + first + " held=" + held);
            replay(first);
            t.flush();
            if (phase.equals("credit")) t.finish(87);
            System.out.println("AF_OWNER PASS verify " + first + " persisted");
            t.finish(0);
            return;
        }
        if (!phase.equals("debit")) {
            require(t.data().getBoolean("Held"), "lost hold");
            AfterfallConfig.ALPHA2_UTILITIES.set(false);
        }
        switch (phase) {
            case "debit" -> {
                t.check(1, 0, 0, 0);
                // One independently supplied, unmarked control bottle, identical to the native product.
                inv.setItem(5, t.bottle.copy());
                t.open(1);
                t.flush();
                var before = t.inlet.saveWithFullMetadata(t.player.registryAccess()).copy();
                t.use();
                require(ItemStack.matches(inv.getItem(1), t.bottle)
                        && t.inlet.saveWithFullMetadata(t.player.registryAccess()).getInt("PureMb") == 500, "native output");
                inv.setItem(1, marked());
                t.receipt.putInt("Delivered", 1);
                t.inlet.loadWithComponents(before, t.player.registryAccess());
                t.inlet.setChanged();
                require(observation().equals("original"), "initial identity");
                swap(1, 4);
                if (first == null) replay("moved");
                else {
                    swap(1, 5);
                    if (first.equals("missing")) consume();
                    check(first);
                    require(!t.data().contains("Held"), "premature decision");
                }
                t.flush();
                t.finish(86);
            }
            case "credit" -> {
                replay("moved");
                swap(1, 5);
                replay("replacement");
                t.flush();
                t.finish(87);
            }
            case "resume" -> {
                replay("replacement");
                consume();
            }
            case "verify" -> { }
            default -> throw new IllegalArgumentException(phase);
        }
        replay("missing");
        t.flush();
        System.out.println("AF_OWNER PASS " + phase + " pending held=1 control=1 glass=3 stock=750 fe=125 reserve=7250");
        t.finish(0);
    }
}
