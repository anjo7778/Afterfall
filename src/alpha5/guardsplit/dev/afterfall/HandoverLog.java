package dev.afterfall;

import dev.afterfall.Settlement.Side;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/**
 * A proposal, compiled for GuardSplitCheck only. Writes one handover of GuardHandover to a file before Minecraft can save the
 * owner or the guard, so that a side missing from the save can be finished later.
 *
 * <p>TransferJournal itself only knows barrels and a soldier's other hand. This uses the same rules with the same parts:
 * FrameLog for the file, Settlement for the decision, a number next to each saved side, and a replay only onto exactly the
 * recorded stock. Never compacts its file. Server thread only.
 */
final class HandoverLog {
    /** Test data, not a save format. Saved with the owner and with the guard. */
    private static final String STAMP = "AfterfallHandoverTest";

    private final FrameLog log;
    private final List<CompoundTag> records = new ArrayList<>();

    HandoverLog(Path path) throws IOException {
        log = new FrameLog(path);
        for (var frame : log.open()) {
            try (var in = new DataInputStream(new ByteArrayInputStream(frame))) {
                records.add(NbtIo.read(in));
            }
        }
    }

    int size() {
        return records.size();
    }

    /** The record is the last step that can fail. If it does, GuardHandover undoes everything and the exception goes on. */
    GuardHandover.Answer handOver(ServerPlayer owner, Responder guard, BlockPos depot) {
        var record = new CompoundTag();
        long sequence = Math.max(records.size(), Math.max(stamp(owner), stamp(guard))) + 1;
        record.putLong("sequence", sequence);
        record.putUUID("owner", owner.getUUID());
        record.putInt("slot", owner.getInventory().selected);
        record.putUUID("guard", guard.getUUID());
        record.putLong("depot", depot.asLong());
        record.put("gun", owner.getMainHandItem().saveOptional(owner.registryAccess()));
        record.put("sword", guard.getMainHandItem().saveOptional(owner.registryAccess()));
        var writes = new int[1];
        GuardHandover.afterWrite = () -> {
            if (++writes[0] == GuardHandover.WRITES) append(record);
        };
        try {
            var answer = GuardHandover.handOver(owner, guard, depot);
            if (answer == GuardHandover.Answer.DONE) {
                records.add(record);
                stamp(owner, sequence);
                stamp(guard, sequence);
            }
            return answer;
        } finally {
            GuardHandover.afterWrite = () -> {};
        }
    }

    /** Settles the latest handover. The guard is null while it is not loaded. Anything but REPLAY has changed nothing. */
    Settlement recover(ServerPlayer owner, Responder guard) {
        var record = records.getLast();
        long sequence = record.getLong("sequence");
        int slot = record.getInt("slot");
        var gun = stack(owner, record, "gun");
        var sword = stack(owner, record, "sword");
        var barrel = owner.serverLevel().getBlockEntity(BlockPos.of(record.getLong("depot"))) instanceof BarrelBlockEntity found
                ? found : null;

        var one = !owner.getUUID().equals(record.getUUID("owner")) ? Side.AWAY
                : stamp(owner) >= sequence ? Side.CURRENT
                : ItemStack.matches(owner.getInventory().getItem(slot), gun) ? Side.LAGGING : Side.CHANGED;
        var other = guard == null || !guard.isAlive() || !guard.getUUID().equals(record.getUUID("guard")) ? Side.AWAY
                : stamp(guard) >= sequence ? Side.CURRENT
                : barrel != null && ItemStack.matches(guard.getMainHandItem(), sword)
                        && !guard.getPersistentData().contains(GuardGoal.GUARD, Tag.TAG_COMPOUND) ? Side.LAGGING : Side.CHANGED;
        var decision = Settlement.of(List.of(one, other), false);
        if (decision != Settlement.REPLAY) return decision;

        if (one == Side.LAGGING) {
            owner.getInventory().setItem(slot, sword);
            stamp(owner, sequence);
        }
        if (other == Side.LAGGING) {
            // Everything that GuardHandover leaves behind on a guard.
            guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
            guard.setDropChance(EquipmentSlot.MAINHAND, 2);
            GuardHandover.withdraw(guard);
            GuardGoal.assign(guard, barrel);
            stamp(guard, sequence);
        }
        return decision;
    }

    static long stamp(Entity side) {
        return side.getPersistentData().getLong(STAMP);
    }

    private static void stamp(Entity side, long sequence) {
        side.getPersistentData().putLong(STAMP, sequence);
    }

    /** An unreadable item is a failure and never an empty hand. */
    private static ItemStack stack(ServerPlayer owner, CompoundTag record, String key) {
        return ItemStack.parse(owner.registryAccess(), record.getCompound(key)).orElseThrow();
    }

    private void append(CompoundTag record) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            NbtIo.write(record, out);
            log.append(bytes.toByteArray());
        } catch (IOException failure) {
            throw new UncheckedIOException("Handover not recorded", failure);
        }
    }
}
