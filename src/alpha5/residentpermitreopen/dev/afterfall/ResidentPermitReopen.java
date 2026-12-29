package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Test only, and only reads the world. Compares what ResidentPermitProbe leaves in the resident and at its depot with what comes back from
 * the disk after Phase 4 has closed and opened the world. Two ends are possible, and it sees by itself which one it has:
 *
 * <ul><li>cleaned: after the probe's close. Everything has to be as before the probe.
 * <li>left: without the probe's close. Gun, rounds, receipt and barrel stay in the disposable world, under a grant that is revoked.</ul>
 *
 * <p>Gives, moves, approves, switches and cleans nothing. Compared as saved data, because an enchanted item of another opening never equals
 * the old one as an object. All calls on the server thread and outside of goals, both openings in one launch. The first thing that is wrong
 * is logged with a fixed reason and without values, nothing is read any more, and every later call throws the same exception.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ResidentPermitReopen {
    /**
     * What Phase 4 still knows about this resident's settlement when there is no grant any more.
     *
     * @param revision whatever Phase 4 counts or names a change of its record by, and never blank
     */
    record Identity(UUID home, BlockPos bell, UUID bellIdentity, String revision) {}

    /** From memory, without loading or changing anything. Asked in every tick. */
    interface Records {
        Identity read(ServerLevel level, UUID resident);
    }

    /** The probe's own key for the item that the resident held before. */
    private static final String OWN = "AfterfallPermitProbeHand";
    private static final int LEFT = 91, CARRIED = 31, CALM = 200;

    private static ResidentPermitReopen current;

    private final MinecraftServer first;
    private final ServerPlayer firstFounder;
    private final Path root;
    private final BlockPos depot;
    private final ResidentGuardDuty.Grant grant;
    /** Copies that nobody else holds. */
    private final CompoundTag original;
    private CompoundTag saved, savedBell;
    private Identity savedIdentity;
    private Records records;
    private ServerLevel level;
    private Responder resident;
    private String end = "original";
    private int start, calm;
    private long time;
    private boolean stopped, reopened, done, reported, broken;
    /** Before the probe switches logistics on. Its close puts this back, without its close logistics stay on. */
    private final boolean initial = AfterfallConfig.ALPHA5_LOGISTICS.get();

    private ResidentPermitReopen(ServerLevel level, Responder resident, BlockPos depot, ResidentGuardDuty.Grant grant) {
        this.level = level;
        this.resident = resident;
        this.depot = depot.immutable();
        this.grant = grant;
        first = level.getServer();
        world();
        root = root(first);
        firstFounder = founder();
        loaded();
        original = read();
    }

    /** Right before ResidentPermitProbe.begin, with the same arguments and the grant live. */
    static ResidentPermitReopen before(ServerLevel level, Responder resident, BlockPos depot) {
        try {
            return create(level, resident, depot);
        } catch (RuntimeException | LinkageError found) {
            LogUtils.getLogger().error("AF5 permit reopen FAILED before the probe");
            throw unhealthy();
        }
    }

    private static ResidentPermitReopen create(ServerLevel level, Responder resident, BlockPos depot) {
        if (current != null) throw new IllegalStateException("AF5 permit reopen: begun twice in one launch");
        var grant = ResidentGuardDuty.liveBell(level, resident.getUUID())
                .orElseThrow(() -> new IllegalStateException("AF5 permit reopen: no live grant before the probe"));
        var check = new ResidentPermitReopen(level, resident, depot, grant);
        check.require(grant.member().equals(resident.getUUID()), "a grant for somebody else");
        check.require(!check.original.contains("guard") && !check.original.contains("own") && !check.original.contains("barrel")
                && check.chunk(check.depot).getBlockState(check.depot).isAir(), "something of a probe is there already");
        current = check;
        check.log("before");
        return check;
    }

    /** Once, between before and leaving. Without it nothing here can name the home or the revision, and leaving fails. */
    void records(Records source) {
        attempt(() -> {
            onThread();
            require(records == null && source != null && saved == null, "records at the wrong time");
            records = source;
        });
    }

    /** After the probe's observed has said yes, and either after its close or without it. Then Phase 4 leaves the world normally. */
    void leaving() {
        attempt(this::leave);
    }

    private void leave() {
        onThread();
        require(saved == null, "leaving twice");
        require(records != null, "Phase 4 has not given its records");
        loaded();
        founder();
        var now = read();
        if (now.contains("guard")) {
            end = "left";
            require(Objects.equals(now.get("own"), original.get(EquipmentSlot.MAINHAND.getName())), "the resident's own item is not kept");
            for (var slot : EquipmentSlot.values()) if (slot != EquipmentSlot.MAINHAND && slot != EquipmentSlot.OFFHAND)
                require(Objects.equals(now.get(slot.getName()), original.get(slot.getName())), "another item in " + slot);
            var barrel = barrel();
            require(barrel != null && barrel.getPersistentData().hasUUID(SupplyPermit.STORE_ID), "no depot with an identity");
            var receipts = GuardGoal.ledger(barrel).save();
            var guard = now.getCompound("guard");
            require(receipts.size() == 1 && receipts.getFirst().collected() && receipts.getFirst().guard().equals(resident.getUUID())
                    && guard.hasUUID("last") && guard.getUUID("last").equals(receipts.getFirst().request()) && !guard.contains("request"),
                    "not one receipt on both sides");
            require(stock() == LEFT && resident.getOffhandItem().getCount() + rounds() == CARRIED, "not 122 rounds");
        } else {
            end = "cleaned";
            same(original, now, "after the probe's close");
        }
        var bell = bell();
        var identity = identity();
        saved = now;
        savedBell = bell;
        savedIdentity = identity;
        verify("while leaving");
        log("leaving");
    }

    /** After the last tick and before the last save of either opening, so that memory and disk are compared at the same moment. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        var check = current;
        if (check == null || check.broken || check.level.getServer() != event.getServer()) return;
        check.guarded(check::stop);
    }

    private void stop() {
        require(saved != null, "the first opening ended before leaving");
        require(!stopped || done, "the second opening ended too early");
        // The founder may have left already, so only the saved things are compared.
        loaded();
        same(saved, read(), "before the last save");
        same(savedBell, bell(), "at the bell before the last save");
        log(stopped ? "closed" : "saved");
        stopped = true;
    }

    /**
     * Throws if anything has gone wrong so far, always the same exception, and reads nothing for that. For Phase 4's own ServerStoppingEvent
     * with priority LOWEST: this class has compared by then, and the first level is still there, so the probe can still be closed.
     */
    void checkHealthy() {
        if (broken) throw unhealthy();
    }

    /**
     * Once in the second opening, as soon as founder, resident, bell and depot are there. Phase 4 grants, binds and orders nothing. The 200
     * ticks begin with the next one.
     */
    void reopened(ServerLevel nextLevel, Responder nextResident) {
        attempt(() -> reopen(nextLevel, nextResident));
    }

    private void reopen(ServerLevel nextLevel, Responder nextResident) {
        var server = nextLevel.getServer();
        require(server.isSameThread(), "not on the server thread");
        require(stopped && !reopened, "reopened at the wrong time");
        // isStopped alone is true before the last save. After it, the old server's thread ends.
        require(server != first && first.isStopped() && first.isShutdown(), "the first server has not ended");
        require(nextLevel != level && nextResident != resident && nextResident.getUUID().equals(resident.getUUID()),
                "not the same resident from the disk");
        level = nextLevel;
        resident = nextResident;
        world();
        require(root(server).equals(root), "another world");
        require(founder() != firstFounder, "the founder's old object");
        verify("from the disk");
        start = server.getTickCount();
        reopened = true;
        log("reopened");
    }

    /** By itself after every tick of the second server, so that the spacing does not depend on who asks when. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void ticked(ServerTickEvent.Post event) {
        var check = current;
        if (check == null || !check.reopened || check.done || check.broken || check.level.getServer() != event.getServer()) return;
        check.guarded(check::tick);
    }

    private void tick() {
        int now = level.getServer().getTickCount();
        // Still the tick in which reopened was called.
        if (now == start) return;
        require(now == start + calm + 1, "a server tick is missing");
        if (calm == 0) time = level.getGameTime();
        require(level.getGameTime() == time + calm, "the world did not tick with the server");
        verify("after the reopening");
        if (++calm < CALM) return;
        done = true;
        log("PASS ticks=" + calm);
    }

    /** Asked by Phase 4 after reopened, best in every tick. True exactly once, after the 200th tick. Throws if a tick has found something. */
    boolean unchanged() {
        attempt(() -> {
            onThread();
            require(reopened && !reported, "unchanged at the wrong time");
            reported = done;
        });
        return reported;
    }

    /** Everything that has to hold from leaving on, except during the exit itself. */
    private void verify(String when) {
        loaded();
        founder();
        require(ResidentGuardDuty.liveBell(level, resident.getUUID()).isEmpty(), "a live grant " + when);
        denied(when);
        // GuardGoal comes back with the assignment, but must stay idle without a post.
        var goals = resident.goalSelector.getAvailableGoals();
        require(goals.stream().noneMatch(each -> each.getGoal() instanceof BellGuardGoal), "a bell guard " + when);
        long guards = goals.stream().filter(each -> each.getGoal() instanceof GuardGoal).count();
        require(guards == (end.equals("left") ? 1 : 0) && !resident.onDuty()
                && goals.stream().noneMatch(each -> each.getGoal() instanceof GuardGoal && each.isRunning()), "an active guard " + when);
        require(!IGunOperator.fromLivingEntity(resident).getSynReloadState().getStateType().isReloading(), "a reload " + when);
        same(saved, read(), when);
        same(savedBell, bell(), "at the bell " + when);
        require(identity().equals(savedIdentity), "another home, bell or revision " + when);
    }

    /**
     * With the setting as it is. Switched on, the missing grant has to be the reason. Switched off, the answers only show that the setting
     * is back where it was before the probe, and nothing about the grant.
     */
    private void denied(String when) {
        boolean setting = AfterfallConfig.ALPHA5_LOGISTICS.get();
        require(setting == (end.equals("left") || initial), "another logistics setting " + when);
        var duty = BellDuty.look(resident).answer();
        var supply = SupplyPermit.look(resident);
        require(supply.permit() == null, "a permit " + when);
        require(duty == (setting ? BellDuty.Answer.NOT_GRANTED : BellDuty.Answer.SWITCHED_OFF)
                && supply.answer() == (setting ? SupplyPermit.Answer.NOT_GRANTED : SupplyPermit.Answer.SWITCHED_OFF),
                "refused for another reason " + when);
    }

    private void world() {
        var server = level.getServer();
        require(server.isSameThread(), "not on the server thread");
        require(server.isSingleplayer() && !server.isDedicatedServer() && !server.isPublished() && server.getPlayerCount() == 1,
                "not a private single-player world");
        require(level == server.overworld(), "not in the overworld");
    }

    private static Path root(MinecraftServer server) {
        try {
            return server.getWorldPath(LevelResource.ROOT).toRealPath();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Without the founder a grant would only be suspended, and its absence would show nothing. */
    private ServerPlayer founder() {
        var founder = level.getServer().getPlayerList().getPlayer(grant.founder());
        require(founder != null && !founder.hasDisconnected() && founder.isAlive() && founder.serverLevel() == level
                && level.getServer().isSingleplayerOwner(founder.getGameProfile()), "the original founder is not there");
        return founder;
    }

    /** Before every look at a block. */
    private void loaded() {
        require(resident.isAlive() && !resident.isRemoved() && resident.level() == level && level.getEntity(resident.getUUID()) == resident,
                "the resident is not loaded");
        require(chunk(depot) != null && chunk(grant.bell().pos()) != null, "depot or bell is not loaded");
    }

    /** Null if it is not loaded, and never loads it. */
    private LevelChunk chunk(BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** Everything Phase 5 writes into the world, and all the resident wears and holds. Position and health are not in it. */
    private CompoundTag read() {
        var tag = new CompoundTag();
        for (var slot : EquipmentSlot.values()) tag.put(slot.getName(), resident.getItemBySlot(slot).saveOptional(level.registryAccess()));
        var data = resident.getPersistentData();
        if (data.contains(GuardGoal.GUARD)) tag.put("guard", data.get(GuardGoal.GUARD));
        if (data.contains(OWN)) tag.put("own", data.get(OWN));
        block(tag, "barrel", depot);
        // An item may hand out its own data, so nothing of it stays shared.
        return tag.copy();
    }

    /** The bell with all its saved data. Phase 4's identity is in it if Phase 4 keeps it there. */
    private CompoundTag bell() {
        var pos = grant.bell().pos();
        require(chunk(pos).getBlockState(pos).is(Blocks.BELL), "no bell any more");
        var tag = new CompoundTag();
        block(tag, "bell", pos);
        return tag.copy();
    }

    private void block(CompoundTag tag, String key, BlockPos pos) {
        var chunk = chunk(pos);
        tag.put(key + " block", NbtUtils.writeBlockState(chunk.getBlockState(pos)));
        var there = chunk.getBlockEntity(pos);
        if (there != null) tag.put(key, there.saveWithFullMetadata(level.registryAccess()));
    }

    /** Phase 4's word, held against the grant that was live before the probe. */
    private Identity identity() {
        var now = records.read(level, resident.getUUID());
        require(now != null && grant.home().equals(now.home()) && grant.bell().pos().equals(now.bell())
                && grant.bell().identity().equals(now.bellIdentity()) && now.revision() != null && !now.revision().isBlank(),
                "Phase 4's records do not fit the grant");
        return new Identity(now.home(), now.bell().immutable(), now.bellIdentity(), now.revision());
    }

    private void same(CompoundTag wanted, CompoundTag now, String when) {
        var keys = new TreeSet<>(wanted.getAllKeys());
        keys.addAll(now.getAllKeys());
        // The keys are this class's own names for the parts.
        for (var key : keys) require(Objects.equals(wanted.get(key), now.get(key)), key + " differs " + when);
    }

    private BarrelBlockEntity barrel() {
        var chunk = chunk(depot);
        return chunk != null && chunk.getBlockEntity(depot) instanceof BarrelBlockEntity found ? found : null;
    }

    private int stock() {
        var barrel = barrel();
        if (barrel == null) return 0;
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) count += barrel.getItem(slot).getCount();
        return count;
    }

    /** Magazine and chamber of a TaCZ gun in the main hand, 0 without one. */
    private int rounds() {
        var stack = resident.getMainHandItem();
        return stack.getItem() instanceof AbstractGunItem type ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : 0;
    }

    private String state() {
        return end + " barrel=" + stock() + " hand=" + resident.getOffhandItem().getCount() + " gun=" + rounds();
    }

    private void onThread() {
        require(level.getServer().isSameThread(), "not on the server thread");
    }

    /** For Phase 4's calls. */
    private void attempt(Runnable work) {
        checkHealthy();
        guarded(work);
        checkHealthy();
    }

    /** Within an event the server goes on, and Phase 4 gets the failure from checkHealthy or its next call. */
    private void guarded(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | LinkageError found) {
            // Its text could hold values, its kind does not.
            if (!broken) fail("unexpected " + found.getClass().getSimpleName());
        }
    }

    private void require(boolean holds, String otherwise) {
        if (holds) return;
        fail(otherwise);
        throw unhealthy();
    }

    /** Only a fixed reason. Reads nothing. */
    private void fail(String reason) {
        broken = true;
        LogUtils.getLogger().error("AF5 permit reopen FAILED {}", reason);
    }

    private static IllegalStateException unhealthy() {
        return new IllegalStateException("AF5 permit reopen has failed, the reason is in the log");
    }

    private void log(String text) {
        LogUtils.getLogger().info("AF5 permit reopen {} {}", text, state());
    }
}
