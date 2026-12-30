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

/** Disposable hosted GameTest only. One explicit settlement request. Separate, normally saved chunks. */
@GameTestHolder(Afterfall.MOD_ID)
public final class LiveFoodTransfer {
    private static final UUID SITE = new UUID(714,1), OWNER = new UUID(714,2);
    private static final UUID SOURCE = new UUID(714,3), DEST = new UUID(714,4), MOVE = new UUID(714,5);
    private static final BlockPos A = new BlockPos(-95992,180,-95992), B = A.east(64);
    private static final UUID GOVERNOR = new UUID(714,6);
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

    private static BarrelBlockEntity loaded(ServerLevel l, BlockPos p) {
        var chunk = l.getChunkSource().getChunkNow(p.getX() >> 4,p.getZ() >> 4);
        return chunk != null && chunk.getBlockEntities().get(p) instanceof BarrelBlockEntity b ? b : null;
    }

    // Instantaneous probes in one callback. These cannot rule out a later ticket.
    private static void absent(ServerLevel l) {
        check(!l.getForcedChunks().contains(new ChunkPos(A).toLong())
                && !l.getForcedChunks().contains(new ChunkPos(B).toLong()) && !l.hasChunkAt(B)
                && l.getChunkSource().getChunkNow(B.getX() >> 4,B.getZ() >> 4) == null, "destination-loaded");
    }

    private static boolean attached(ServerLevel l, BarrelBlockEntity block, BlockPos pos, UUID store) {
        var chunk = l.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && block != null && !block.isRemoved() && block.getLevel() == l
                && block.getBlockPos().equals(pos) && chunk.getBlockEntities().get(pos) == block
                && binding(store,pos).equals(block.getPersistentData().get(ID));
    }

    private static void pantry(SettlementData d) {
        var s = d.settlement(SITE);
        check(s != null && s.kind() == SettlementRoster.Owner.PLAYER && OWNER.equals(s.owner())
                && d.mutable(s) && !d.disputed(s) && d.camps.bread(s) == 1 && d.warehouse.get(s) == null
                && d.settlements().size() == 1 && d.survivors().size() == 1 && d.memberHome(GOVERNOR) == s
                && new Governor.Office(GOVERNOR,Governor.Mode.ADVISORY,null).equals(d.governors.office(s)),
                "settlement");
    }

    private static void seed(ServerLevel l, SettlementData d) {
        check(l.isEmptyBlock(A) && l.isEmptyBlock(B) && d.settlements().isEmpty(), "fresh");
        check(d.found(SITE, SettlementRoster.Owner.PLAYER, OWNER, A.getX()+32, A.getZ(), Optional.empty())
                && d.register(GOVERNOR, SettlementRoster.Role.CIVILIAN, new SettlementRoster.Skills(3,2,1),
                        new SettlementRoster.Needs(0,0,0), SettlementRoster.Personality.BOLD)
                && d.recruit(GOVERNOR,SITE) && d.governors.appoint(d.settlement(SITE),OWNER,GOVERNOR,l.getGameTime())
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
                && port.getEnergyStored() == 0 && FridgeEnergy.read(source).spent() == (cycle-1)*cost
                && port.receiveEnergy(cost,false) == cost && port.getEnergyStored() == cost, "power");
        var tick = FridgeBlock.INSTANCE.getTicker(l,source.getBlockState(),BlockEntityType.BARREL);
        check(tick != null, "ticker");
        tick.tick(l,A,source.getBlockState(),source);
        var lot = FridgeAging.read(source.getItem(FOOD));
        check(FridgeAging.sensor(source).equals(new FridgeAging.Sensor(now,before.temperature()-2))
                && FridgeEnergy.read(source).equals(new FridgeEnergy.State(false,0,cycle*cost))
                && lot.entryAge() == old.entryAge() && lot.history().equals(old.history().observe(
                        now-1,now,ColdStorageExposure.Condition.COLD)), "cooling");
        check(lot.age().status() == StorageAging.Status.BELOW_LIMIT, "age-refusal");
    }

    // Both slots are measured independently against the observed game ticks.
    private static void history(ItemStack stack, int count, long start, long through, boolean second) {
        var lot = FridgeAging.read(stack);
        long gap = second ? through-start-1 : 0;
        long age = second ? 12 : 11;
        check(start > 0 && gap >= 0 && stack.getCount() == count && (second || through == start)
                && lot.entryAge() == 10 && lot.history().startTick() == start-1
                && lot.history().throughTick() == through && lot.history().warmTicks() == 0
                && lot.history().unknownTicks() == gap && lot.history().coldTicks() == (second ? 2 : 1)
                && lot.age().minimumAge() == Math.min(500,age+gap)
                && lot.age().maximumAge() == Math.min(500,age+4*gap)
                && "lot-a".equals(stack.get(DataComponents.CUSTOM_DATA).copyTag().getString("trace")),
                count == 3 ? "reserved-history" : "source-history");
    }

    private static void pending(BarrelBlockEntity from, long s) {
        check(FridgeAging.sensor(from).equals(new FridgeAging.Sensor(s,38))
                && FridgeEnergy.read(from).equals(new FridgeEnergy.State(false,0,10))
                && request().equals(from.getPersistentData().get(REQUEST)), "reservation");
        history(from.getItem(FOOD),4,s,s,false);
        history(from.getItem(RESERVED),3,s,s,false);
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
                || d.disputed(site) || new ChunkPos(A).equals(new ChunkPos(B))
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
        check(!from.getPersistentData().contains(DONE) && !to.getPersistentData().contains(REQUEST)
                && request().equals(from.getPersistentData().get(REQUEST))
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
        if (to != null) tag.put("Target", to.saveWithFullMetadata(l.registryAccess()));
        // Detach nested item components and persistent block data before any attempt.
        return tag.copy();
    }

    private static void checkpoint(ServerLevel l, SettlementData d, BarrelBlockEntity from, BarrelBlockEntity to,
                                   Path root, String phase, CompoundTag frozen) throws IOException {
        pantry(d);
        var expected = frozen.copy();
        check(expected.equals(image(l,d,from,to)), "before-save");
        l.getServer().saveEverything(false,true,true);
        check(!d.isDirty() && expected.equals(image(l,d,from,to)), "save");
        expected.putLong("SampleTick",FridgeAging.sensor(from).tick());
        // Independent comparison only. No path can reconstruct either cabinet from this file.
        NbtIo.writeCompressed(expected,root.resolve(phase+".dat"));
    }

    private enum Result { UNLOADED, REFUSED, DELIVERED }

    private static Result attempt(ServerLevel l, SettlementData d, BarrelBlockEntity from,
                                  UUID owner, ListTag evidence) {
        // No block lookup, entity creation, slot access or chunk ticket for an unavailable destination.
        var target = l.getChunkSource().getChunkNow(B.getX() >> 4,B.getZ() >> 4);
        if (target == null) return Result.UNLOADED;
        var to = loaded(l,B);
        if (to == null || !ready(l,d,from,to,owner,evidence)
                || l.getChunkSource().getChunkNow(B.getX() >> 4,B.getZ() >> 4) != target) return Result.REFUSED;
        var moving = from.removeItem(RESERVED,3);
        check(moving.getCount()==3 && from.getItem(RESERVED).isEmpty() && to.isEmpty(), "mid-move");
        to.setItem(DROP,moving);
        to.getPersistentData().put(DONE,request());
        to.setChanged();
        return Result.DELIVERED;
    }

    private static void refused(ServerLevel l, SettlementData d, BarrelBlockEntity from, BarrelBlockEntity to,
                                UUID owner, ListTag evidence, CompoundTag frozen, String step) {
        var input = evidence.copy();
        check(!d.isDirty() && frozen.equals(image(l,d,from,to)), step+"-before");
        check(attempt(l,d,from,owner,evidence) == Result.REFUSED, step+"-result");
        check(!d.isDirty() && frozen.equals(image(l,d,from,to)) && input.equals(evidence), step+"-change");
    }

    private static CompoundTag witness(Path root, String phase) throws IOException {
        return NbtIo.readCompressed(root.resolve(phase+".dat"),NbtAccounter.create(1048576));
    }

    // World opening belongs to fixture setup only. The absence stage never opens B.
    private static void openForFixture(ServerLevel l, BlockPos p) {
        l.getChunk(p.getX() >> 4,p.getZ() >> 4);
        l.getBlockEntity(p);
    }

    private static void run(ServerLevel l) throws IOException {
        var root = Path.of(System.getenv("FOOD_DIR")).toRealPath();
        check(l.getServer() instanceof GameTestServer && "true".equals(System.getenv("GITHUB_ACTIONS"))
                && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && root.getParent().equals(Path.of(System.getenv("RUNNER_TEMP")).toRealPath())
                && root.getFileName().toString().startsWith("food-proof-")
                && l.getServer().getWorldPath(LevelResource.ROOT).toRealPath()
                    .startsWith(Path.of(System.getenv("FOOD_RUN")).toRealPath())
                && l.getServer().isSameThread() && l == l.getServer().overworld(), "scope");
        String phase = System.getenv("FOOD_STAGE");
        Files.createFile(root.resolve("process-"+ProcessHandle.current().pid()));
        boolean away = "away".equals(phase), reserve = "reserve".equals(phase);
        boolean verify = "verify".equals(phase);
        check(reserve || away || "deliver".equals(phase) || verify, "stage");
        check(!new ChunkPos(A).equals(new ChunkPos(B)), "same-chunk");
        if (away) absent(l);
        openForFixture(l,A);
        if (!away) openForFixture(l,B);
        var d = SettlementData.fromStorage(l.getDataStorage()).orElseThrow();
        if (reserve) seed(l,d);
        var from = loaded(l,A);
        var to = loaded(l,B);
        check(attached(l,from,A,SOURCE) && from.getBlockState().is(FridgeBlock.INSTANCE), "fridge");
        if (away) {
            absent(l);
            check(to == null, "target-instance");
        } else {
            check(attached(l,to,B,DEST) && to.getBlockState().is(Blocks.BARREL), "destination");
        }
        pantry(d);
        if (reserve) {
            sample(l,from,1);
            var part = from.removeItem(FOOD,3);
            check(part.getCount()==3 && from.getItem(RESERVED).isEmpty(), "split");
            from.setItem(RESERVED,part);
            from.getPersistentData().put(REQUEST,request());
            from.setChanged();
            pending(from,l.getGameTime());
            counts(from,to,false);
            checkpoint(l,d,from,to,root,phase,image(l,d,from,to));
            return;
        }

        var initial = witness(root,"reserve");
        check(initial.contains("SampleTick",net.minecraft.nbt.Tag.TAG_LONG), "missing-clock");
        long s = initial.getLong("SampleTick");
        var expected = verify ? witness(root,"deliver") : initial;
        var prior = image(l,d,from,to);
        check(!d.isDirty() && expected.getCompound("Source").equals(prior.getCompound("Source"))
                && initial.getCompound("Ledger").equals(prior.getCompound("Ledger")), "source-reopen");
        if (!away) {
            check(expected.getCompound("Target").equals(prior.getCompound("Target")), "target-reopen");
            counts(from,to,verify);
        }
        if (verify) {
            long t = expected.getLong("SampleTick");
            check(expected.contains("SampleTick",net.minecraft.nbt.Tag.TAG_LONG) && t > s
                    && FridgeAging.sensor(from).equals(new FridgeAging.Sensor(t,36))
                    && FridgeEnergy.read(from).equals(new FridgeEnergy.State(false,0,20)), "meter-reopen");
            history(from.getItem(FOOD),4,s,t,true);
            history(to.getItem(DROP),3,s,t,true);
            check(expected.getCompound("Ledger").equals(initial.getCompound("Ledger")), "delivery-ledger");
            check(ItemStack.matches(from.getItem(FOOD).copyWithCount(3),to.getItem(DROP)), "reload-components");
            var stale = observation(l,to.getItem(DROP));
            refused(l,d,from,to,OWNER,stale,prior,"reload-first");
            refused(l,d,from,to,OWNER,stale,prior,"reload-second");
            counts(from,to,true);
            return;
        }

        pending(from,s);
        if (away) {
            var raw = observation(l,from.getItem(RESERVED));
            for (int i=0; i<2; i++) {
                absent(l);
                check(attempt(l,d,from,OWNER,raw) == Result.UNLOADED, "absence-result");
                absent(l);
                check(!d.isDirty() && prior.equals(image(l,d,from,null)), "absence-write");
            }
            checkpoint(l,d,from,null,root,phase,prior);
            absent(l);
            return;
        }

        var deferred = witness(root,"away");
        check(!deferred.contains("Target") && deferred.getCompound("Source").equals(prior.getCompound("Source"))
                && deferred.getCompound("Ledger").equals(prior.getCompound("Ledger"))
                && deferred.contains("SampleTick",net.minecraft.nbt.Tag.TAG_LONG)
                && deferred.getLong("SampleTick") == s, "deferred-reopen");
        sample(l,from,2);
        long t = l.getGameTime();
        history(from.getItem(FOOD),4,s,t,true);
        history(from.getItem(RESERVED),3,s,t,true);
        var reservedStack = from.getItem(RESERVED).save(l.registryAccess()).copy();
        var observed = observation(l,from.getItem(RESERVED));
        var duplicate = observed.copy();
        duplicate.add(observed.get(0).copy());
        var conflict = observed.copy();
        conflict.add(observation(l,from.getItem(FOOD)).get(0).copy());
        var before = image(l,d,from,to);
        refused(l,d,from,to,SITE,observed,before,"wrong-owner");
        refused(l,d,from,to,OWNER,duplicate,before,"duplicate");
        refused(l,d,from,to,OWNER,conflict,before,"conflict");
        check(attempt(l,d,from,OWNER,observed) == Result.DELIVERED, "permission");
        counts(from,to,true);
        history(to.getItem(DROP),3,s,t,true);
        check(ItemStack.matches(from.getItem(FOOD).copyWithCount(3),to.getItem(DROP))
                && reservedStack.equals(to.getItem(DROP).save(l.registryAccess())), "delivered-components");
        var delivered = image(l,d,from,to);
        check(delivered.getCompound("Ledger").equals(initial.getCompound("Ledger")), "ledger-after-move");
        refused(l,d,from,to,OWNER,observed,delivered,"immediate-retry");
        check(!d.isDirty() && initial.getCompound("Ledger").equals(d.save(new CompoundTag(),l.registryAccess())),
                "ledger-before-save");
        // The witness must describe the delivery before the first retry.
        checkpoint(l,d,from,to,root,phase,delivered);
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=3800)
    public static void crossChunkTransfer(GameTestHelper h) throws IOException {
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
            try {
                run(h.getLevel());
                Files.createFile(Path.of(System.getenv("FOOD_DIR"),phase));
            }
            catch (IOException error) { throw new IllegalStateException("AF_TRANSFER_FAIL io",error); }
            h.succeed();
        });
    }
}
