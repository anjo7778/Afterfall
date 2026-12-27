package dev.afterfall;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Copied only into the hosted GameTest source set. No player connection or real world files. */
@GameTestHolder(Afterfall.MOD_ID)
public final class SettlementRestartProof {
    private static final UUID OWNER = new UUID(733, 1), BUILDER = new UUID(733, 2), FOUNDER = new UUID(733, 3);
    private static final int FAR = 900008;

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }

    private static CompoundTag read(Path path) throws IOException {
        return NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
    }

    private static SettlementData restore(CompoundTag raw, Path dir) {
        var data = SettlementData.load(raw.copy(), null);
        check(data.survivors().size() == 2 && data.settlements().size() == 2, "census");
        data.openReceipts(dir.resolve("receipts"));
        return data;
    }

    private static CompoundTag snapshot(SettlementData data) {
        return data.save(new CompoundTag(), null);
    }

    private static void advance(SettlementData data, long tick) {
        check(data.simulate(BUILDER, tick, false, false, true, true, null), "no distant work");
        check(!data.simulate(BUILDER, tick, false, false, true, true, null), "repeated work");
    }

    private static SettlementData seed(Path dir, boolean retired) {
        var d = new SettlementData();
        d.openReceipts(dir.resolve("receipts"));
        check(d.foundIndependent(BUILDER, FAR, FAR, 0) && d.foundIndependent(FOUNDER, 0, 0, 0), "found");
        var far = d.memberHome(BUILDER);
        d.camps.put(far, new CampStock(8, 5, 0, 0, false, 0, 24000, 0));
        check(d.expand(far, new Construction.Order(new UUID(733, 4), Construction.Plan.BARRICADE_V1,
                FAR + 4, 70, FAR), 70, 0), "independent reservation");
        d.presence(BUILDER, true);
        advance(d, 200);
        advance(d, 400);
        var near = d.memberHome(FOUNDER);
        d.camps.put(near, new CampStock(8, 1, 0, 0, false, 0, 24000, 0));
        var stock = new Depot(0, 70, 0, 3, 0, 0, Optional.of(FOUNDER), false, 0, Optional.of(OWNER));
        check(d.fundWall(near, new Construction.Order(new UUID(733, 5), Construction.Plan.BARRICADE_V1,
                8, 70, 0), stock), "sponsor");
        if (!retired) return d;
        var site = d.memberHome(FOUNDER);
        check(d.update(site, stock, stock.pickup(Construction.Material.COBBLESTONE)), "pickup");
        try {
            d.deliver(site, d.depot(site), () -> { throw new IllegalStateException("cut"); });
            throw new IllegalStateException("missing cut");
        } catch (IllegalStateException ex) {
            if (!"cut".equals(ex.getMessage())) throw ex;
        }
        var recovery = restore(snapshot(d), dir);
        check(recovery.simulate(FOUNDER, 200, true, true, false, true, 0), "salvage");
        return recovery;
    }

    private static void verify(SettlementData d, CompoundTag ids, int done, int prepared) {
        var far = d.memberHome(BUILDER);
        var near = d.memberHome(FOUNDER);
        check(d.survivors().size() == 2 && d.settlements().size() == 2 && far.owner().equals(BUILDER)
                && near.owner().equals(FOUNDER) && far.id().equals(ids.getUUID("Far"))
                && near.id().equals(ids.getUUID("Near")) && !far.id().equals(near.id()), "identity");
        check(d.camps.get(near).stone() == 1 && d.camps.get(far).stone() == 2, "stock");
        check(d.camps.get(far).food() == 7 && d.ration(BUILDER).bread() == 1, "food");
        if (done == 3) {
            check(far.queue().isEmpty() && d.depot(far) == null && d.camps.get(far).built() == 1, "completion");
        } else {
            check(far.queue().size() == 1 && Construction.completed(far) == done && d.camps.get(far).built() == 0
                    && d.depot(far).stone() == 3 - done && d.depot(far).prepared() == prepared, "reservation");
        }
    }

    private static void scenario(GameTestHelper h, Path dir, int stage, boolean retired, boolean playerFirst)
            throws IOException {
        var player = new Player(h.getLevel(), BlockPos.ZERO, 0, new GameProfile(OWNER, "TestOwner")) {
            public boolean isSpectator() { return false; }
            public boolean isCreative() { return false; }
        };
        int due = retired ? 2 : 3;
        Path ledger = dir.resolve("camp.dat"), inventory = dir.resolve("owner.dat"), census = dir.resolve("ids.dat");
        if (stage == 1) {
            Files.createDirectory(dir);
            var d = seed(dir, retired);
            var ids = new CompoundTag();
            ids.putUUID("Far", d.memberHome(BUILDER).id());
            ids.putUUID("Near", d.memberHome(FOUNDER).id());
            NbtIo.writeCompressed(ids, census);
            verify(d, ids, 0, 2);
            player.setPos(0.5, 70, 0.5);
            player.getInventory().setItem(9, new ItemStack(Items.COBBLESTONE, 11));
            var other = new CompoundTag();
            other.putInt("Other", 41);
            player.getPersistentData().put(Player.PERSISTED_NBT_TAG, other);
            var before = snapshot(d);
            var empty = player.saveWithoutId(new CompoundTag()).copy();
            check(ConstructionCommands.claimCamp(player, d, d.memberHome(FOUNDER)) == due, "initial payout");
            NbtIo.writeCompressed(playerFirst ? before : snapshot(d), ledger);
            NbtIo.writeCompressed(playerFirst ? player.saveWithoutId(new CompoundTag()) : empty, inventory);
            return;
        }
        var ids = read(census);
        player.load(read(inventory));
        check(OWNER.equals(player.getUUID()) && player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG)
                .getInt("Other") == 41, "player data");
        var d = restore(read(ledger), dir);
        verify(d, ids, stage == 2 ? 0 : 1, 2);
        var home = d.memberHome(FOUNDER);
        check(!d.disputed(home) && d.pendingReturn(home, OWNER) == null && d.depot(home) == null, "stale claim");
        int already = stage == 3 || playerFirst ? due : 0;
        check(player.getInventory().countItem(Items.COBBLESTONE) == 11 + already, "wrong surviving inventory");
        if (stage == 2 && playerFirst) {
            check(player.getMainHandItem().getCount() == due, "hand not restored");
            player.getInventory().setItem(10, player.getInventory().removeItemNoUpdate(0));
        }
        check(player.getMainHandItem().isEmpty(), "retry with occupied hand");
        check(ConstructionCommands.claimCamp(player, d, home) == due - already, "refund replay");
        check(player.getInventory().countItem(Items.COBBLESTONE) == 11 + due, "net payout");
        if (!player.getMainHandItem().isEmpty())
            player.getInventory().setItem(10, player.getInventory().removeItemNoUpdate(0));
        check(d.ration(BUILDER).unloaded() == (stage == 2), "presence");
        if (stage == 2) {
            check(d.ration(BUILDER).lastTick() == 400, "offline progress");
            advance(d, 600);
            d.presence(BUILDER, false);
            verify(d, ids, 0, 3);
            NbtIo.writeCompressed(snapshot(d), ledger);
            NbtIo.writeCompressed(player.saveWithoutId(new CompoundTag()), inventory);
            // Only the receipt of the first successful placement survives this second cut.
            var far = d.memberHome(BUILDER);
            check(d.deliver(far, d.depot(far), () -> true), "first delivery");
            verify(d, ids, 1, 2);
        } else {
            for (int i = 2; i <= 3; i++) {
                var far = d.memberHome(BUILDER);
                var stock = d.depot(far);
                check(d.deliver(far, stock, () -> true), "remaining delivery");
                check(!d.deliver(far, stock, () -> { throw new IllegalStateException("duplicate"); }), "stale trip");
                verify(d, ids, i, 3 - i);
            }
            NbtIo.writeCompressed(snapshot(d), ledger);
            verify(restore(read(ledger), dir), ids, 3, 0);
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void survivingInventory(GameTestHelper h) throws IOException {
        check(h.getLevel().getServer() instanceof GameTestServer, "isolated server only");
        Path root = Path.of(System.getenv("A4_RESTART_DIR"));
        int stage = Integer.parseInt(System.getenv("A4_RESTART_STAGE"));
        check(stage >= 1 && stage <= 3 && (stage == 1 || Files.exists(root.resolve("pass" + (stage - 1)))), "sequence");
        var far = new BlockPos(FAR, 70, FAR);
        check(!h.getLevel().hasChunkAt(far), "expected distant chunk");
        for (boolean retired : new boolean[]{false, true})
            for (boolean first : new boolean[]{false, true})
                scenario(h, root.resolve("retired-" + retired + "-player-" + first), stage, retired, first);
        check(!h.getLevel().hasChunkAt(far), "forced chunk");
        Files.createFile(root.resolve("pass" + stage));
        h.succeed();
    }
}
