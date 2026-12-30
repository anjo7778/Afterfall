package dev.afterfall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Disposable hosted GameTest only. One chunk, one settlement and one pre-authorized test request. */
@GameTestHolder(Afterfall.MOD_ID)
public final class LiveFoodTransfer {
    private static final UUID SITE = new UUID(714,1), OWNER = new UUID(714,2);
    private static final UUID SOURCE = new UUID(714,3), DEST = new UUID(714,4), MOVE = new UUID(714,5);
    private static final BlockPos A = new BlockPos(-95992,180,-95992), B = A.east(2);
    private static final int FOOD = 2, RESERVED = 3, DROP = 4;
    private static final String ID = "test_custody", REQUEST = "test_request", DONE = "test_delivery";

    private static void check(boolean ok, String step) {
        if (!ok) throw new IllegalStateException("AF_TRANSFER_FAIL " + step);
    }

    private static CompoundTag binding(UUID store, BlockPos pos) {
        var tag = new CompoundTag();
        tag.putUUID("Site", SITE);
        tag.putUUID("Owner", OWNER);
        tag.putUUID("Store", store);
        tag.putLong("Position", pos.asLong());
        return tag;
    }

    private static CompoundTag request() {
        var tag = new CompoundTag();
        tag.putUUID("Id", MOVE);
        tag.put("From", binding(SOURCE,A));
        tag.put("To", binding(DEST,B));
        tag.putInt("ReservedSlot", RESERVED);
        tag.putInt("TargetSlot", DROP);
        tag.putInt("Quantity", 3);
        return tag;
    }

    private static boolean local(BlockPos p, BlockPos q) {
        return !p.equals(q) && new ChunkPos(p).equals(new ChunkPos(q));
    }

    private static boolean attached(ServerLevel l, BarrelBlockEntity block, BlockPos pos, UUID store) {
        var chunk = l.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && !block.isRemoved() && block.getLevel() == l
                && block.getBlockPos().equals(pos) && chunk.getBlockEntity(pos) == block
                && binding(store,pos).equals(block.getPersistentData().get(ID));
    }

    private static void pantry(SettlementData d) {
        var s = d.settlement(SITE);
        check(s != null && s.kind() == SettlementRoster.Owner.PLAYER && OWNER.equals(s.owner())
                && d.mutable(s) && !d.disputed(s) && d.camps.bread(s) == 1 && d.warehouse.get(s) == null
                && d.settlements().size() == 1, "settlement");
    }

    private static void seed(ServerLevel l, SettlementData d) {
        check(l.isEmptyBlock(A) && l.isEmptyBlock(B) && d.settlements().isEmpty(), "fresh");
        check(d.found(SITE, SettlementRoster.Owner.PLAYER, OWNER, B.getX(), B.getZ(), Optional.empty())
                && d.deposit(d.settlement(SITE), OWNER, l.getGameTime()), "found");
        var block = FridgeBlock.INSTANCE;
        check(l.setBlockAndUpdate(A, block.defaultBlockState())
                && l.setBlockAndUpdate(B, Blocks.BARREL.defaultBlockState()), "place");
        block.setPlacedBy(l,A,block.defaultBlockState(),null,new ItemStack(block));
        var source = (BarrelBlockEntity) l.getBlockEntity(A);
        var dest = (BarrelBlockEntity) l.getBlockEntity(B);
        source.getPersistentData().put(ID, binding(SOURCE,A));
        dest.getPersistentData().put(ID, binding(DEST,B));
        dest.setChanged();
        long now = l.getGameTime();
        check(now > 0 && source.isEmpty() && dest.isEmpty(), "new-cabinets");
        // Prepare an already chilled sample. Subsequent cooling must use the registered energy port and ticker.
        new FridgeAging.Sensor(now-1,40).save(source);
        var food = new ItemStack(Items.BEEF,7);
        CustomData.update(DataComponents.CUSTOM_DATA,food,t -> t.putString("trace","lot-a"));
        FridgeAging.enroll(food,10,now-1);
        source.setItem(FOOD,food);
    }

    private static void sample(ServerLevel l, BarrelBlockEntity source, int cycle) {
        var before = FridgeAging.sensor(source);
        var old = FridgeAging.read(source.getItem(FOOD));
        long now = l.getGameTime();
        check(old.history().throughTick() == before.tick(), "clock-history");
        check(now > before.tick(), "clock-current");
        var port = l.getCapability(Capabilities.EnergyStorage.BLOCK,A,Direction.NORTH);
        int cost = FridgeEnergy.COST;
        check(port != null && port.getEnergyStored() == 0 && port.receiveEnergy(cost,true) == cost
                && port.receiveEnergy(cost,false) == cost, "power");
        var tick = FridgeBlock.INSTANCE.getTicker(l,source.getBlockState(),BlockEntityType.BARREL);
        check(tick != null, "ticker");
        tick.tick(l,A,source.getBlockState(),source);
        var lot = FridgeAging.read(source.getItem(FOOD));
        check(FridgeAging.sensor(source).equals(new FridgeAging.Sensor(now,before.temperature()-2))
                && FridgeEnergy.read(source).equals(new FridgeEnergy.State(false,0,cycle*cost))
                && lot.entryAge() == old.entryAge() && lot.history().equals(old.history().observe(
                        now-1,now,ColdStorageExposure.Condition.COLD))
                && lot.age().status() == StorageAging.Status.BELOW_LIMIT, "cooling");
    }

    private static ListTag observation(ServerLevel l, ItemStack stack) {
        var row = binding(SOURCE,A);
        row.remove("Owner");
        row.remove("Position");
        row.putInt("Version",1);
        row.putInt("Slot",RESERVED);
        row.put("Stack",stack.save(l.registryAccess()));
        var rows = new ListTag();
        rows.add(row);
        return rows;
    }

    private static boolean ready(ServerLevel l, SettlementData d, BarrelBlockEntity from,
                                 BarrelBlockEntity to, UUID owner, ListTag evidence) {
        var site = d.settlement(SITE);
        if (site == null || !site.owner().equals(owner) || !owner.equals(OWNER) || !d.mutable(site)
                || d.disputed(site) || !local(from.getBlockPos(),to.getBlockPos())
                || !attached(l,from,A,SOURCE) || !attached(l,to,B,DEST)
                || !from.getBlockState().is(FridgeBlock.INSTANCE) || !to.getBlockState().is(Blocks.BARREL)
                || !request().equals(from.getPersistentData().get(REQUEST))
                || to.getPersistentData().contains(DONE) || !to.isEmpty()) return false;
        var stack = from.getItem(RESERVED);
        return stack.getCount() == 3 && stack.is(Items.BEEF)
                && FridgeAging.sensor(from).tick() == l.getGameTime()
                && FridgeAging.read(stack).history().throughTick() == l.getGameTime()
                && FridgeAging.read(stack).age().status() == StorageAging.Status.BELOW_LIMIT
                && SettlementLotEvidence.uniqueSnapshotAgreement(evidence,SITE,SOURCE,RESERVED,stack,l.registryAccess());
    }

    private static void counts(BarrelBlockEntity from, BarrelBlockEntity to, boolean delivered) {
        var left = from.getItem(FOOD);
        var moved = delivered ? to.getItem(DROP) : from.getItem(RESERVED);
        check(left.getCount() == 4 && moved.getCount() == 3 && left.is(Items.BEEF)
                && moved.is(Items.BEEF) && left != moved, "quantity");
        for (int i=0; i<27; i++) {
            if (i != FOOD && (delivered || i != RESERVED)) check(from.getItem(i).isEmpty(), "source-extra");
            if (!delivered || i != DROP) check(to.getItem(i).isEmpty(), "target-extra");
        }
        check(request().equals(from.getPersistentData().get(REQUEST))
                && (delivered ? request().equals(to.getPersistentData().get(DONE))
                        : !to.getPersistentData().contains(DONE)), "receipt");
        for (var stack : new ItemStack[]{left,moved})
            check("lot-a".equals(stack.get(DataComponents.CUSTOM_DATA).copyTag().getString("trace"))
                    && FridgeAging.read(stack).entryAge() == 10, "components");
    }

    private static CompoundTag image(ServerLevel l, SettlementData d, BarrelBlockEntity from, BarrelBlockEntity to) {
        var tag = new CompoundTag();
        tag.put("Ledger", d.save(new CompoundTag(),l.registryAccess()));
        tag.put("Source", from.saveWithFullMetadata(l.registryAccess()));
        tag.put("Target", to.saveWithFullMetadata(l.registryAccess()));
        return tag;
    }

    private static void checkpoint(ServerLevel l, SettlementData d, BarrelBlockEntity from, BarrelBlockEntity to,
                                   Path root, String phase) throws IOException {
        pantry(d);
        var expected = image(l,d,from,to);
        l.getServer().saveEverything(false,true,true);
        check(!d.isDirty() && expected.equals(image(l,d,from,to)), "save");
        expected.putLong("SampleTick",FridgeAging.sensor(from).tick());
        // Independent comparison only. No path can reconstruct either cabinet from this file.
        NbtIo.writeCompressed(expected,root.resolve(phase+".dat"));
    }

    private static void interrupt(Path root, String phase) throws IOException {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { Files.createFile(root.resolve("graceful")); }
            catch (IOException error) { throw new IllegalStateException(error); }
        }));
        Files.createFile(root.resolve(phase+"-armed"));
        Runtime.getRuntime().halt(86);
    }

    private static boolean move(ServerLevel l, SettlementData d, BarrelBlockEntity from,
                                BarrelBlockEntity to, UUID owner, ListTag evidence, Path root,
                                boolean cutAfterRemoval) throws IOException {
        if (!ready(l,d,from,to,owner,evidence)) return false;
        var moving = from.removeItem(RESERVED,3);
        check(moving.getCount()==3 && from.getItem(RESERVED).isEmpty() && to.isEmpty(), "mid-move");
        if (cutAfterRemoval) interrupt(root,"reserve");
        to.setItem(DROP,moving);
        to.getPersistentData().put(DONE,request());
        to.setChanged();
        return true;
    }

    private static void run(ServerLevel l) throws IOException {
        var root = Path.of(System.getenv("FOOD_DIR")).toRealPath();
        check(l.getServer() instanceof GameTestServer && "true".equals(System.getenv("GITHUB_ACTIONS"))
                && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && root.getParent().equals(Path.of(System.getenv("RUNNER_TEMP")).toRealPath())
                && root.getFileName().toString().startsWith("food-proof-")
                && l.getServer().getWorldPath(LevelResource.ROOT).toRealPath()
                    .startsWith(Path.of(System.getenv("FOOD_RUN")).toRealPath())
                && !Files.exists(root.resolve("graceful")), "scope");
        String phase = System.getenv("FOOD_STAGE");
        Files.createFile(root.resolve("process-"+ProcessHandle.current().pid()));
        // Open the fixed disposable test chunk once. The transfer itself never requests a chunk.
        l.getChunk(A.getX() >> 4,A.getZ() >> 4);
        var d = SettlementData.fromStorage(l.getDataStorage()).orElseThrow();
        if ("reserve".equals(phase)) seed(l,d);
        var from = (BarrelBlockEntity) l.getBlockEntity(A);
        var to = (BarrelBlockEntity) l.getBlockEntity(B);
        check(from != null && to != null && attached(l,from,A,SOURCE) && attached(l,to,B,DEST)
                && from.getBlockState().is(FridgeBlock.INSTANCE) && to.getBlockState().is(Blocks.BARREL)
                && local(A,B) && !local(A,A) && !local(A,A.east(16)), "identity");
        pantry(d);
        if (!"reserve".equals(phase)) {
            String previous = switch (phase) {
                case "deliver" -> "reserve";
                case "recover" -> "deliver";
                case "verify" -> "recover";
                default -> throw new IllegalStateException("AF_TRANSFER_FAIL phase");
            };
            var expected = NbtIo.readCompressed(root.resolve(previous+".dat"),NbtAccounter.create(1048576));
            var observed = image(l,d,from,to);
            for (String part : new String[]{"Source","Target","Ledger"})
                check(expected.getCompound(part).equals(observed.getCompound(part)), "reopen-"+part);
            check(expected.contains("SampleTick",net.minecraft.nbt.Tag.TAG_LONG)
                    && expected.getLong("SampleTick") == FridgeAging.sensor(from).tick(), "sample-witness");
            counts(from,to,!"deliver".equals(phase));
        }
        if ("reserve".equals(phase)) {
            sample(l,from,1);
            var part = from.removeItem(FOOD,3);
            check(part.getCount()==3 && from.getItem(RESERVED).isEmpty(), "split");
            from.setItem(RESERVED,part);
            from.getPersistentData().put(REQUEST,request());
            from.setChanged();
            counts(from,to,false);
            checkpoint(l,d,from,to,root,phase);
        } else if ("deliver".equals(phase)) {
            sample(l,from,2);
        } else {
            // Retry with the prior request after reopening. Never regenerate an item from a receipt.
            var intact = image(l,d,from,to);
            var prior = observation(l,to.getItem(DROP));
            for (int i=0; i<2; i++)
                check(!move(l,d,from,to,OWNER,prior,root,false), "replay");
            check(intact.equals(image(l,d,from,to)) && !d.isDirty(), "replay-write");
            counts(from,to,true);
            if ("recover".equals(phase)) checkpoint(l,d,from,to,root,phase);
            Files.createFile(root.resolve(phase));
            return;
        }
        var observed = observation(l,from.getItem(RESERVED));
        var duplicate = observed.copy();
        duplicate.add(observed.get(0).copy());
        var conflict = observed.copy();
        conflict.add(observation(l,from.getItem(FOOD)).get(0).copy());
        var prior = image(l,d,from,to);
        check(!move(l,d,from,to,SITE,observed,root,false) && !move(l,d,from,to,OWNER,duplicate,root,false)
                && !move(l,d,from,to,OWNER,conflict,root,false) && prior.equals(image(l,d,from,to)), "refusal");
        check(move(l,d,from,to,OWNER,observed,root,"reserve".equals(phase)), "permission");
        counts(from,to,true);
        check(ItemStack.matches(from.getItem(FOOD).copyWithCount(3),to.getItem(DROP))
                && !move(l,d,from,to,OWNER,observed,root,false), "delivered");
        checkpoint(l,d,from,to,root,phase);
        interrupt(root,phase);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=3800)
    public static void liveTransfer(GameTestHelper h) throws IOException {
        String phase = System.getenv("FOOD_STAGE");
        int delay = "reserve".equals(phase) ? 12 : 45;
        if ("deliver".equals(phase)) {
            // Different GameTest JVMs may start at different ticks. Wait before opening the chunk.
            var previous = NbtIo.readCompressed(Path.of(System.getenv("FOOD_DIR"),"reserve.dat"),
                    NbtAccounter.create(1048576));
            check(previous.contains("SampleTick",net.minecraft.nbt.Tag.TAG_LONG), "missing-tick");
            long last = previous.getLong("SampleTick");
            long now = h.getLevel().getGameTime();
            check(last >= 0 && last <= now + 3600, "clock-bound");
            delay = Math.toIntExact(Math.max(1L,last - now + 2L));
        }
        h.runAfterDelay(delay, () -> {
            try { run(h.getLevel()); }
            catch (IOException error) { throw new IllegalStateException("AF_TRANSFER_FAIL io",error); }
            h.succeed();
        });
    }
}
