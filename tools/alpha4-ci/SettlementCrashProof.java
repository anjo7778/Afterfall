package dev.afterfall;

import com.mojang.authlib.GameProfile;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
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

/** CI-only disposable GameTest child. Never included in a mod build or run in a client. */
@GameTestHolder(Afterfall.MOD_ID)
public final class SettlementCrashProof {
    private static final UUID OWNER = new UUID(791,1), NPC = new UUID(791,2), BUILDER = new UUID(791,3);

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }

    private static CompoundTag read(Path path) throws IOException {
        return NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
    }

    private static SettlementData reopen(Path dir, CompoundTag snapshot) {
        var d = SettlementData.load(snapshot, null);
        d.openReceipts(dir.resolve("receipts"));
        return d;
    }

    private static void place(SettlementData d) {
        var site = d.memberHome(BUILDER);
        var trip = d.depot(site);
        require(d.deliver(site, trip, () -> true), "delivery");
        require(!d.deliver(site, trip, () -> { throw new AssertionError("charged twice"); }), "stale delivery");
    }

    private static SettlementData seed(Path dir, boolean retired) {
        var d = new SettlementData();
        d.openReceipts(dir.resolve("receipts"));
        require(d.foundIndependent(BUILDER, 64008, 64008, 0) && d.foundIndependent(NPC, 0, 0, 0), "founders");
        var far = d.memberHome(BUILDER);
        d.camps.put(far, new CampStock(8,5,0,0,false,0,24000,0));
        require(d.expand(far, new Construction.Order(new UUID(791,4), Construction.Plan.BARRICADE_V1,
                64012,70,64008),70,0), "reserve");
        d.presence(BUILDER,true);
        for (long tick = 200; tick <= 600; tick += 200)
            require(d.simulate(BUILDER,tick,false,false,true,true,null), "prepare");
        var near = d.memberHome(NPC);
        d.camps.put(near,new CampStock(8,1,0,0,false,0,24000,0));
        var stock = new Depot(0,70,0,3,0,0,Optional.of(NPC),false,0,Optional.of(OWNER));
        require(d.fundWall(near,new Construction.Order(new UUID(791,5), Construction.Plan.BARRICADE_V1,
                8,70,0),stock), "sponsor");
        if (!retired) return d;
        var active = d.memberHome(NPC);
        require(d.update(active,stock,stock.pickup(Construction.Material.COBBLESTONE)), "pickup");
        try {
            d.deliver(active,d.depot(active),() -> { throw new IllegalStateException("uncertain"); });
            throw new AssertionError("missing interruption");
        } catch (IllegalStateException e) {
            if (!"uncertain".equals(e.getMessage())) throw e;
        }
        var recovered = reopen(dir,d.save(new CompoundTag(),null));
        require(recovered.simulate(NPC,200,true,true,false,true,0), "retirement");
        return recovered;
    }

    private static void verify(SettlementData d, CompoundTag ids, int done) {
        var far = d.memberHome(BUILDER);
        var near = d.memberHome(NPC);
        require(d.survivors().size()==2 && d.settlements().size()==2 && !far.id().equals(near.id())
                && far.id().equals(ids.getUUID("Far")) && near.id().equals(ids.getUUID("Near"))
                && far.owner().equals(BUILDER) && near.owner().equals(NPC), "citizens");
        require(!d.disputed(near) && !d.disputed(far) && d.depot(near)==null
                && d.pendingReturn(near,OWNER)==null && near.queue().isEmpty(), "stale entitlement");
        require(d.camps.get(near).stone()==1 && d.camps.get(far).stone()==2 && d.camps.get(far).food()==7
                && d.ration(BUILDER).bread()==1 && d.ration(BUILDER).lastTick()==600, "balance or elapsed time");
        if (done==3) require(far.queue().isEmpty() && d.depot(far)==null && d.camps.get(far).built()==1, "wall");
        else require(far.queue().size()==1 && Construction.completed(far)==done && d.camps.get(far).built()==0
                && d.depot(far).stone()==3-done && d.depot(far).prepared()==3-done, "paid prefix");
    }

    private static void scenario(GameTestHelper h, Path dir, String phase, boolean retired, boolean playerFirst,
                                 ArrayList<FileChannel> writers) throws IOException {
        var player = new Player(h.getLevel(),BlockPos.ZERO,0,new GameProfile(OWNER,"CrashOwner")) {
            public boolean isSpectator() { return false; }
            public boolean isCreative() { return false; }
        };
        int due = retired ? 2 : 3;
        Path ledger = dir.resolve("camp.dat"), inventory = dir.resolve("owner.dat"), census = dir.resolve("ids.dat");
        Path newer = playerFirst ? inventory : ledger;
        Path older = playerFirst ? ledger : inventory;
        Path draft = dir.resolve(older.getFileName() + ".writing");
        if (phase.equals("cut")) {
            Files.createDirectory(dir);
            var d = seed(dir,retired);
            player.setPos(0.5,70,0.5);
            player.getInventory().setItem(9,new ItemStack(Items.COBBLESTONE,11));
            var ids = new CompoundTag();
            ids.putUUID("Far",d.memberHome(BUILDER).id());
            ids.putUUID("Near",d.memberHome(NPC).id());
            NbtIo.writeCompressed(ids,census);
            NbtIo.writeCompressed(d.save(new CompoundTag(),null),ledger);
            NbtIo.writeCompressed(player.saveWithoutId(new CompoundTag()),inventory);
            require(read(ledger).equals(d.save(new CompoundTag(),null)) && read(inventory).getUUID("UUID").equals(OWNER),
                    "checkpoint");
            place(d);
            require(ConstructionCommands.claimCamp(player,d,d.memberHome(NPC))==due, "refund");
            verify(d,ids,1);
            var camp = d.save(new CompoundTag(),null);
            var pack = player.saveWithoutId(new CompoundTag());
            NbtIo.writeCompressed(playerFirst ? pack : camp,newer);
            require(read(newer).equals(playerFirst ? pack : camp), "first write");
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(playerFirst ? camp : pack,bytes);
            var channel = FileChannel.open(draft,StandardOpenOption.WRITE,StandardOpenOption.CREATE_NEW);
            writers.add(channel);
            var half = ByteBuffer.wrap(bytes.toByteArray(),0,bytes.size()/2);
            while (half.hasRemaining()) channel.write(half);
            channel.force(true);
            Files.writeString(dir.resolve("length"),Integer.toString(bytes.size()),StandardOpenOption.CREATE_NEW);
            return;
        }

        require(Files.size(draft)==Integer.parseInt(Files.readString(dir.resolve("length")))/2, "missing partial write");
        try (var stream = new java.util.zip.GZIPInputStream(Files.newInputStream(draft))) {
            stream.transferTo(java.io.OutputStream.nullOutputStream());
            throw new AssertionError("draft unexpectedly valid");
        } catch (java.io.EOFException expected) {
            // Only the last published file is eligible for recovery.
        }
        var ids = read(census);
        var saved = read(ledger);
        boolean first = phase.equals("recover");
        if (first) {
            var before = SettlementData.load(saved.copy(),null);
            require(Construction.completed(before.memberHome(BUILDER))==(playerFirst ? 0 : 1), "wrong ledger cut");
        }
        var d = reopen(dir,saved);
        verify(d,ids,first ? 1 : 3);
        player.load(read(inventory));
        int paid = !first || playerFirst ? due : 0;
        require(player.getUUID().equals(OWNER) && player.getInventory().countItem(Items.COBBLESTONE)==11+paid,
                "wrong player cut");
        if (!player.getMainHandItem().isEmpty())
            player.getInventory().setItem(10,player.getInventory().removeItemNoUpdate(0));
        require(player.getMainHandItem().isEmpty() && ConstructionCommands.claimCamp(player,d,d.memberHome(NPC))==due-paid,
                "refund replay");
        require(player.getInventory().countItem(Items.COBBLESTONE)==11+due, "net refund");
        if (first) {
            place(d);
            verify(d,ids,2);
            place(d);
            verify(d,ids,3);
            NbtIo.writeCompressed(d.save(new CompoundTag(),null),ledger);
            NbtIo.writeCompressed(player.saveWithoutId(new CompoundTag()),inventory);
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void abruptRecovery(GameTestHelper h) throws IOException {
        require(h.getLevel().getServer() instanceof GameTestServer && "true".equals(System.getenv("GITHUB_ACTIONS"))
                && "github-hosted".equals(System.getenv("A4_RUNNER")), "isolated hosted GameTest only");
        Path root = Path.of(System.getenv("A4_CRASH_DIR")).toRealPath();
        require(root.getParent().equals(Path.of(System.getenv("RUNNER_TEMP")).toRealPath())
                && root.getFileName().toString().startsWith("a4-crash-"), "wrong fixture directory");
        String phase = System.getenv("A4_PHASE");
        require("cut".equals(phase) || "recover".equals(phase) || "verify".equals(phase), "phase");
        if (!phase.equals("cut")) require(Files.exists(root.resolve(phase.equals("recover") ? "armed" : "recover"))
                && !Files.exists(root.resolve("graceful")), "missing cut or graceful shutdown");
        var writers = new ArrayList<FileChannel>();
        for (boolean retired : new boolean[]{false,true})
            for (boolean first : new boolean[]{false,true})
                scenario(h,root.resolve("retired-"+retired+"-player-"+first),phase,retired,first,writers);
        if (phase.equals("cut")) {
            require(writers.size()==4 && writers.stream().allMatch(FileChannel::isOpen), "open drafts");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try { Files.createFile(root.resolve("graceful")); }
                catch (IOException error) { throw new IllegalStateException(error); }
            }));
            Files.createFile(root.resolve("armed"));
            // Only this disposable GameTest child stops. No PID selection or external process control.
            Runtime.getRuntime().halt(86);
        }
        Files.createFile(root.resolve(phase));
        h.succeed();
    }
}
