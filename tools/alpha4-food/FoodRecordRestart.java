package dev.afterfall;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Hosted synthetic saves only. Independent physical inventory, pantry and disputed evidence. */
@GameTestHolder(Afterfall.MOD_ID)
public final class FoodRecordRestart {
    private static final UUID SITE = new UUID(92, 1), STORE = new UUID(92, 2), OWNER = new UUID(92, 3);
    private static final int SLOT = 4;
    private enum Case { SINGLE, DUPLICATE, CONFLICT, REVERSED, MALFORMED, WRONG_COUNT, MISSING }

    private static void require(boolean ok, String stage) {
        if (!ok) throw new AssertionError("AF_FOOD_FAIL " + stage);
    }

    private static ItemStack beef(boolean alternate) {
        var stack = new ItemStack(Items.BEEF, 7);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putLongArray("afterfall:trial_food_v1", alternate
                    ? new long[]{40,103,260,64,20} : new long[]{40,100,260,63,20});
            tag.putString("other", "preserve");
        });
        return stack;
    }

    private static CompoundTag row(ItemStack stack, HolderLookup.Provider lookup) {
        var row = new CompoundTag();
        row.putInt("Version", 1);
        row.putUUID("Site", SITE);
        row.putUUID("Store", STORE);
        row.putInt("Slot", SLOT);
        row.put("Stack", stack.save(lookup));
        return row;
    }

    private static ListTag evidence(Case kind, HolderLookup.Provider lookup) {
        var rows = new ListTag();
        var a = row(beef(false), lookup);
        var b = row(beef(true), lookup);
        if (kind == Case.REVERSED) rows.add(b);
        if (kind != Case.MISSING && kind != Case.WRONG_COUNT) rows.add(a);
        switch (kind) {
            case DUPLICATE -> rows.add(a.copy());
            case CONFLICT -> rows.add(b);
            case MALFORMED -> {
                var bad = a.copy();
                bad.remove("Store");
                rows.add(bad);
            }
            case WRONG_COUNT -> rows.add(row(beef(false).copyWithCount(6), lookup));
            default -> {}
        }
        return rows;
    }

    private static CompoundTag inventory(NonNullList<ItemStack> slots, HolderLookup.Provider lookup) {
        var container = new CompoundTag();
        ContainerHelper.saveAllItems(container, slots, lookup);
        return container;
    }

    private static CompoundTag seed(HolderLookup.Provider lookup) {
        var ledger = new SettlementData();
        require(ledger.found(SITE, SettlementRoster.Owner.PLAYER, OWNER, 0, 0, Optional.empty())
                && ledger.deposit(ledger.settlement(SITE), OWNER, 260), "seed");
        var slots = NonNullList.withSize(9, ItemStack.EMPTY);
        slots.set(SLOT, beef(false));
        var snapshot = new CompoundTag();
        snapshot.put("Ledger", ledger.save(new CompoundTag(), lookup));
        snapshot.put("Inventory", inventory(slots, lookup));
        // Alternative evidence sets for the same slot. None is an inventory.
        for (Case kind : Case.values()) snapshot.put(kind.name(), evidence(kind, lookup));
        return snapshot;
    }

    private static CompoundTag inspect(CompoundTag snapshot, HolderLookup.Provider lookup) {
        var before = snapshot.copy();
        var ledger = SettlementData.load(snapshot.getCompound("Ledger").copy(), lookup);
        var site = ledger.settlement(SITE);
        require(site != null && OWNER.equals(site.owner()) && ledger.camps.bread(site) == 1
                && ledger.warehouse.get(site) == null && !ledger.isDirty(), "pantry");
        var slots = NonNullList.withSize(9, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(snapshot.getCompound("Inventory").copy(), slots, lookup);
        var actual = slots.get(SLOT);
        require(ItemStack.matches(actual, beef(false)) && actual.getCount() == 7
                && slots.stream().filter(s -> !s.isEmpty()).count() == 1, "physical");
        var history = FridgeAging.read(actual);
        var other = FridgeAging.read(beef(true));
        require(!history.equals(other) && history.age().equals(other.age()), "history");

        var next = new CompoundTag();
        for (Case kind : Case.values()) {
            var raw = snapshot.get(kind.name());
            require(evidence(kind, lookup).equals(raw), "evidence");
            var retained = new ListTag();
            int matches = 0;
            for (var tag : (ListTag) raw) {
                var record = SettlementLotStore.load(tag).orElseThrow();
                if (record.matchesSnapshot(SITE, STORE, SLOT, actual, lookup)) matches++;
                retained.add(record.savedCopy());
            }
            int expected = switch (kind) {
                case DUPLICATE -> 2;
                case WRONG_COUNT, MISSING -> 0;
                default -> 1;
            };
            require(matches == expected && retained.equals(raw), "retained");
            for (int i = 0; i < 2; i++) {
                boolean agrees = SettlementLotEvidence.uniqueSnapshotAgreement(raw, SITE, STORE, SLOT, actual, lookup);
                require(agrees == (kind == Case.SINGLE), "agreement");
            }
            next.put(kind.name(), retained);
        }
        require(!SettlementLotEvidence.uniqueSnapshotAgreement(null, SITE, STORE, SLOT, actual, lookup)
                && !SettlementLotEvidence.uniqueSnapshotAgreement(snapshot.get("SINGLE"), SITE, OWNER, SLOT, actual, lookup),
                "unavailable");
        require(!ledger.isDirty() && ledger.camps.bread(site) == 1 && ledger.warehouse.get(site) == null
                && SupplyWarehouse.Good.values().length == 4 && SupplyWarehouse.Good.BREAD.ordinal() == 0, "credit");
        next.put("Ledger", ledger.save(new CompoundTag(), lookup));
        next.put("Inventory", inventory(slots, lookup));
        require(before.equals(snapshot) && before.equals(next), "rewrite");
        return next;
    }

    private static CompoundTag read(Path file) throws IOException {
        return NbtIo.readCompressed(file, NbtAccounter.create(1048576L));
    }

    private static byte[] partial(CompoundTag snapshot) throws IOException {
        var draft = snapshot.copy();
        draft.putInt("NextGeneration", 2);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(draft, bytes);
        return Arrays.copyOf(bytes.toByteArray(), bytes.size() / 2);
    }

    private static FileChannel writeNew(Path path, byte[] bytes) throws IOException {
        var out = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        var buf = ByteBuffer.wrap(bytes);
        while (buf.hasRemaining()) out.write(buf);
        out.force(true);
        return out;
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void heldFood(GameTestHelper h) throws IOException {
        require("true".equals(System.getenv("GITHUB_ACTIONS"))
                && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && h.getLevel().getServer() instanceof GameTestServer, "scope");
        var root = Path.of(System.getenv("FOOD_DIR")).toRealPath();
        require(root.getParent().equals(Path.of(System.getenv("RUNNER_TEMP")).toRealPath())
                && root.getFileName().toString().startsWith("food-proof-"), "scope");
        var lookup = h.getLevel().registryAccess();
        var saved = root.resolve("saved.dat");
        var torn = root.resolve("next.tmp");
        var reopened = root.resolve("reopened.dat");
        var graceful = root.resolve("graceful");
        String stage = System.getenv("FOOD_STAGE");
        if ("cut".equals(stage)) {
            var original = inspect(seed(lookup), lookup);
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(original, bytes);
            writeNew(saved, bytes.toByteArray()).close();
            require(read(saved).equals(original), "checkpoint");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try { Files.createFile(graceful); }
                catch (IOException error) { throw new IllegalStateException(error); }
            }));
            var writer = writeNew(torn, partial(original));
            require(writer.isOpen() && Files.size(torn) > 0, "partial");
            Files.createFile(root.resolve("armed"));
            // Stop only this disposable GameTest child with its draft still open.
            Runtime.getRuntime().halt(86);
        }
        require(("recover".equals(stage) || "verify".equals(stage))
                && Files.exists(root.resolve("armed")) && !Files.exists(graceful), "interruption");
        var checkpoint = read(saved);
        require(Files.size(torn) > 0 && Files.size(torn) < Files.size(saved), "draft");
        try (var stream = new java.util.zip.GZIPInputStream(Files.newInputStream(torn))) {
            stream.transferTo(java.io.OutputStream.nullOutputStream());
            throw new AssertionError("AF_FOOD_FAIL complete-draft");
        } catch (java.io.EOFException truncated) {
            // The incomplete file must never be treated as a second source of stock.
        }
        if ("recover".equals(stage)) {
            require(!Files.exists(reopened), "fresh");
            NbtIo.writeCompressed(inspect(checkpoint, lookup), reopened);
            require(read(reopened).equals(checkpoint), "resave");
        } else {
            require(Files.exists(root.resolve("recover")), "order");
            var finalSave = read(reopened);
            require(checkpoint.equals(finalSave), "reload");
            inspect(finalSave, lookup);
        }
        Files.createFile(root.resolve(stage));
        h.succeed();
    }
}
