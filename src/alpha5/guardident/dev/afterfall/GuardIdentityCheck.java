package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.util.SlotAdapterHelper;
import dev.afterfall.HandoverMatch.Side;
import dev.afterfall.HandoverMatch.Verdict;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Several open handover records with an ID each, against real TaCZ guns that differ only in an attachment or one round, or not
 * at all, in a world that was really closed and opened again. Combines the timing of GuardMatchCheck with the IDs of
 * HandoverMarks. The first opening makes up the state, the next two only read it. Nothing is replayed, not even on a copy.
 *
 * <p>If two open records match the same item, neither is answered. That is a rule of this test, not a policy.
 *
 * <p>Only for a hosted runner. It creates its own world in a new folder, uses no keys or mouse, and saves only by leaving the
 * world in the ordinary way.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardIdentityCheck {
    private static final String WORLD = "guard-identity-" + UUID.randomUUID();
    private static final int OPENINGS = 3, DISTANCE = 320;
    /** Ticks for one stage, of calm before leaving, and for the whole check on the client. */
    private static final int PATIENCE = 1200, CALM = 100, CLIENT = 20 * 60 * 10;

    /** The first gun that takes two attachments of one kind is used. */
    private static final List<String> GUNS = List.of("aug", "m4a1", "m16a4", "hk416d", "scar_l", "ak47");
    private static final Map<String, List<String>> ATTACHMENTS = Map.of(
            "SCOPE", List.of("sight_sro_dot", "sight_exp3", "sight_rmr_dot", "sight_552", "sight_uh1", "sight_t1", "sight_t2",
                    "sight_coyote", "scope_acog_ta31", "scope_hamr", "scope_elcan_4x", "scope_lpvo_1_6", "scope_standard_8x"),
            "MUZZLE", List.of("muzzle_silencer_phantom_s1", "muzzle_silencer_knight_qd", "muzzle_silencer_mirage",
                    "muzzle_silencer_ursus", "muzzle_silencer_vulture", "muzzle_silencer_ptilopsis", "muzzle_brake_pioneer",
                    "muzzle_brake_cthulhu", "muzzle_compensator_trident"),
            "GRIP", List.of("grip_magpul_afg_2", "grip_rk0", "grip_rk6", "grip_vertical_military", "grip_se_5", "grip_cobra",
                    "grip_td"));

    private enum Stage { TITLE, GENERATING, MOVING, ARMED, QUIT, CLOSING, REOPEN, READING, CLOSED }

    private enum Place { SPAWN, FAR, NOWHERE }

    /** The same gun, full unless one round is SHORT. A and B are two attachments of one kind. */
    private enum Kind { NONE, BARE, SHORT, A, B }

    /** What a record can be told apart as. Only MATCH and DONE are answers. */
    private enum Result { DONE, MATCH, HOLD, AMBIGUOUS, MISSING }

    /** One record each, in this order: the slot, the recorded gun and the gun that lies there. */
    private enum Case {
        OTHER_ATTACHMENT(0, Kind.A, Kind.B, Verdict.REFUSED, Verdict.EXACT, Place.SPAWN, Result.HOLD),
        BOTH_DONE(30, Kind.BARE, Kind.NONE, Verdict.DONE, Verdict.DONE, Place.FAR, Result.DONE),
        NO_ATTACHMENT(1, Kind.A, Kind.BARE, Verdict.REFUSED, Verdict.DONE, Place.FAR, Result.HOLD),
        SAME_ATTACHMENT(2, Kind.A, Kind.A, Verdict.EXACT, Verdict.EXACT, Place.SPAWN, Result.MATCH),
        ONE_ROUND_LESS(3, Kind.BARE, Kind.SHORT, Verdict.REFUSED, Verdict.EXACT, Place.FAR, Result.HOLD),
        OWNER_DONE(31, Kind.BARE, Kind.NONE, Verdict.DONE, Verdict.EXACT, Place.FAR, Result.MATCH),
        /** Two equal guns, each in the slot of its own record. */
        TWIN_ONE(4, Kind.BARE, Kind.BARE, Verdict.EXACT, Verdict.EXACT, Place.SPAWN, Result.MATCH),
        TWIN_TWO(5, Kind.BARE, Kind.BARE, Verdict.EXACT, Verdict.EXACT, Place.FAR, Result.MATCH),
        /** Two records of one slot with one gun. The first guard does not exist, the second is there and matches. */
        SHARED_ABSENT(6, Kind.B, Kind.B, Verdict.EXACT, null, Place.NOWHERE, Result.AMBIGUOUS),
        SHARED_PRESENT(6, Kind.B, Kind.B, Verdict.EXACT, Verdict.EXACT, Place.SPAWN, Result.AMBIGUOUS),
        /** Two records of one guard with one sword. */
        GUARD_FIRST(32, Kind.A, Kind.NONE, Verdict.DONE, Verdict.EXACT, Place.FAR, Result.AMBIGUOUS),
        GUARD_AGAIN(33, Kind.B, Kind.NONE, Verdict.DONE, Verdict.EXACT, Place.FAR, Result.AMBIGUOUS),
        /** Two records of one slot and equal guns, but the first is finished by its ID. */
        SLOT_BEFORE(7, Kind.B, Kind.B, Verdict.DONE, Verdict.DONE, Place.SPAWN, Result.DONE),
        SLOT_AFTER(7, Kind.B, Kind.B, Verdict.EXACT, Verdict.EXACT, Place.FAR, Result.MATCH),
        ABSENT(8, Kind.A, Kind.A, Verdict.EXACT, null, Place.NOWHERE, Result.MISSING);

        final int slot;
        final Kind recorded, there;
        final Verdict owner, guard;
        final Place place;
        final Result result;

        Case(int slot, Kind recorded, Kind there, Verdict owner, Verdict guard, Place place, Result result) {
            this.slot = slot;
            this.recorded = recorded;
            this.there = there;
            this.owner = owner;
            this.guard = guard;
            this.place = place;
            this.result = result;
        }

        long sequence() { return ordinal() + 1; }
    }

    private static final int RECORDS = Case.values().length;
    /** Every guard that exists. GUARD_FIRST and GUARD_AGAIN are one. */
    private static final int GUARDS = (int) Arrays.stream(Case.values()).filter(each -> each.place != Place.NOWHERE).count() - 1;

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, checked, saved;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static int waited, clock, ownerAt, early;
    private static BlockPos far;
    private static UUID owner;
    private static ResourceLocation gun, first, second;
    private static AttachmentType type;
    private static final UUID[] guards = new UUID[RECORDS], ids = new UUID[RECORDS];
    private static byte[] log;
    private static List<HandoverMarks> records;
    /** What owner and guards had when the first opening ended. */
    private static CompoundTag ownerBefore;
    private static final Map<UUID, CompoundTag> guardsBefore = new HashMap<>();
    private static final List<Responder> placed = new ArrayList<>();
    private static final List<Verdict> beforeJoining = new ArrayList<>(), ofOwner = new ArrayList<>();
    private static final Verdict[] ofGuards = new Verdict[RECORDS];
    private static final Map<UUID, Integer> guardAt = new HashMap<>();
    private static final Map<UUID, Responder> loaded = new HashMap<>();
    private static final List<Responder> waiting = new ArrayList<>();

    private GuardIdentityCheck() {}

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        var now = stage;
        if (now == Stage.CLOSED || now == Stage.CLOSING) return;
        require(++clientTicks < CLIENT, "client stuck, screen " + mc.screen);
        if (mc.getOverlay() != null) return;
        switch (now) {
            case TITLE -> {
                if (mc.screen instanceof TitleScreen title) create(mc, title);
            }
            case QUIT -> quit(mc);
            case REOPEN -> {
                if (!(mc.screen instanceof TitleScreen) || mc.getSingleplayerServer() != null) return;
                leaving = false;
                opening++;
                stage = Stage.READING;
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 identity: refused"); });
            }
            default -> { }
        }
    }

    private static void create(Minecraft mc, TitleScreen title) {
        stage = Stage.GENERATING;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(5L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
    }

    /** The same calls as the pause menu. The second one returns when the server has saved and ended. */
    private static void quit(Minecraft mc) {
        stage = Stage.CLOSING;
        mc.level.disconnect();
        leaving = true;
        mc.disconnect(new TitleScreen());
        require(saved == opening, "the server ended without a checked opening");
        if (opening == OPENINGS) {
            stage = Stage.CLOSED;
            LogUtils.getLogger().info("AF5 identity PASS world reopened twice, log and items unchanged");
            mc.stop();
            return;
        }
        mc.setScreen(new TitleScreen());
        // Only now, because the client keeps running while it waits for the server.
        stage = Stage.REOPEN;
    }

    // First opening: owner, guards and records

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.isDedicatedServer()) return;
        var players = server.getPlayerList().getPlayers();
        var player = players.isEmpty() ? null : players.getFirst();
        switch (stage) {
            case GENERATING -> {
                if (player == null || player.tickCount < CALM) return;
                choose();
                for (int i = 0; i < RECORDS; i++) ids[i] = UUID.randomUUID();
                var level = player.serverLevel();
                place(level, Place.SPAWN, new ChunkPos(level.getSharedSpawnPos()).getBlockAt(2, player.getBlockY(), 4));
                far = player.blockPosition().east(DISTANCE);
                player.teleportTo(far.getX() + .5, far.getY(), far.getZ() + .5);
                next(Stage.MOVING);
            }
            case MOVING -> {
                patience("the owner did not arrive");
                if (waited < CALM || player.blockPosition().distManhattan(far) > 2
                        || !player.serverLevel().isPositionEntityTicking(far)) return;
                place(player.serverLevel(), Place.FAR, far.offset(-6, 0, 3));
                equip(player);
                next(Stage.ARMED);
            }
            case ARMED -> {
                patience("");
                // TaCZ may add its own data to a gun in an inventory. The records are made after that.
                if (waited < CALM) return;
                record(player);
                leave();
            }
            case READING -> {
                patience("owner at " + ownerAt + ", guards at " + guardAt);
                if (ownerAt == 0 || guardAt.size() < GUARDS || waited < CALM) return;
                judge(player);
                leave();
            }
            default -> { }
        }
    }

    private static void next(Stage to) {
        waited = 0;
        stage = to;
    }

    private static void patience(String state) {
        require(++waited < PATIENCE, "stuck, " + state);
    }

    private static ResourceLocation tacz(String name) {
        return ResourceLocation.fromNamespaceAndPath("tacz", name);
    }

    /** Asks TaCZ which of the listed attachments exist and fit. */
    private static void choose() {
        for (var name : GUNS) {
            gun = tacz(name);
            if (TimelessAPI.getCommonGunIndex(gun).isEmpty()) continue;
            var bare = make(Kind.BARE);
            for (var each : List.of("SCOPE", "MUZZLE", "GRIP")) {
                type = AttachmentType.valueOf(each);
                if (!((AbstractGunItem) bare.getItem()).allowAttachmentType(bare, type)) continue;
                var fitting = ATTACHMENTS.get(each).stream().map(GuardIdentityCheck::tacz)
                        .filter(id -> TimelessAPI.getCommonAttachmentIndex(id).isPresent()
                                && SlotAdapterHelper.allowsAttachment(bare, type, id)).toList();
                if (fitting.size() < 2) continue;
                first = fitting.get(0);
                second = fitting.get(1);
                differ();
                LogUtils.getLogger().info("AF5 identity guns {} {} a={} b={}", gun, type, first, second);
                return;
            }
        }
        require(false, "no listed gun takes two listed attachments of one kind");
    }

    /** The guns have to differ in exactly what the cases say, and equal ones must be equal. */
    private static void differ() {
        var kinds = List.of(Kind.BARE, Kind.SHORT, Kind.A, Kind.B);
        for (var one : kinds) {
            var stack = make(one);
            int full = TimelessAPI.getCommonGunIndex(gun).orElseThrow().getGunData().getAmmoAmount() + 1;
            require(rounds(stack) == (one == Kind.SHORT ? full - 1 : full), one + " has " + rounds(stack) + " rounds of " + full);
            var attached = ((AbstractGunItem) stack.getItem()).getAttachmentId(stack, type);
            require(one == Kind.A ? first.equals(attached) : one == Kind.B ? second.equals(attached)
                    : !first.equals(attached) && !second.equals(attached), one + " carries " + attached);
            for (var other : kinds)
                require(ItemStack.matches(stack, make(other)) == (one == other), one + " and " + other + " are not as expected");
        }
    }

    /** No bell, so nobody is on duty and nobody walks away. */
    private static void place(ServerLevel level, Place place, BlockPos from) {
        int row = 0;
        for (var each : Case.values()) {
            if (each.place != place) continue;
            if (each == Case.GUARD_AGAIN) {
                guards[each.ordinal()] = guards[Case.GUARD_FIRST.ordinal()];
                continue;
            }
            var pos = from.east(2 * row++);
            var guard = Responder.Role.SOLDIER.type.get().create(level);
            guard.moveTo(pos.getBottomCenter());
            guard.station(pos);
            if (each.guard == Verdict.DONE) {
                // Not the recorded gun any more. After the ID, the items must not matter.
                guard.setItemSlot(EquipmentSlot.MAINHAND, make(Kind.SHORT));
                var duty = new CompoundTag();
                duty.putLong("depot", pos.asLong());
                guard.getPersistentData().put(GuardGoal.GUARD, duty);
                finish(each, guard.getPersistentData());
            }
            require(level.addFreshEntity(guard), "no guard for " + each);
            guards[each.ordinal()] = guard.getUUID();
            placed.add(guard);
        }
    }

    /** Only the ID is written, so the rest of the record may still be missing. */
    private static void finish(Case each, CompoundTag side) {
        new HandoverMarks(ids[each.ordinal()], null).finish(side);
    }

    private static void equip(ServerPlayer player) {
        owner = player.getUUID();
        var kept = new CompoundTag();
        for (var each : Case.values()) {
            // SLOT_AFTER puts the same gun into the slot of SLOT_BEFORE, and SHARED_PRESENT into that of SHARED_ABSENT.
            if (each.there != Kind.NONE) player.getInventory().setItem(each.slot, make(each.there));
            if (each.owner == Verdict.DONE) finish(each, kept);
            if (each.place == Place.NOWHERE) guards[each.ordinal()] = UUID.randomUUID();
        }
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
    }

    /** The records a real handover would have written, each with its own ID. */
    private static void record(ServerPlayer player) {
        var inventory = player.getInventory();
        try {
            var file = new FrameLog(path(player.server));
            for (var each : Case.values()) {
                // The gun as it is now in the inventory, with everything TaCZ has added.
                var gun = each.there == each.recorded ? inventory.getItem(each.slot).copy() : make(each.recorded);
                file.append(new HandoverMarks(ids[each.ordinal()], new HandoverMatch(each.sequence(), owner, each.slot,
                        guards[each.ordinal()], far.asLong(), gun, new ItemStack(Items.IRON_SWORD))).encode(player.registryAccess()));
            }
            log = Files.readAllBytes(path(player.server));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        require(ItemStack.matches(inventory.getItem(Case.TWIN_ONE.slot), inventory.getItem(Case.TWIN_TWO.slot)), "the twins differ");
        ownerBefore = state(player);
        for (var guard : placed) guardsBefore.put(guard.getUUID(), state(guard));
        placed.clear();
    }

    private static CompoundTag state(ServerPlayer player) {
        var tag = new CompoundTag();
        tag.put("items", player.getInventory().save(new ListTag()));
        tag.put("ids", player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).copy());
        return tag;
    }

    private static CompoundTag state(Responder guard) {
        var tag = new CompoundTag();
        tag.put("hand", guard.getMainHandItem().saveOptional(guard.registryAccess()));
        tag.put("data", guard.getPersistentData().copy());
        return tag;
    }

    // Later openings: only reading

    /** The owner's side can be read here already, before any level ticks. */
    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.READING) return;
        waited = clock = ownerAt = early = 0;
        beforeJoining.clear();
        ofOwner.clear();
        waiting.clear();
        guardAt.clear();
        loaded.clear();
        Arrays.fill(ofGuards, null);
        unchanged(server);
        try {
            records = HandoverMarks.read(path(server), server.registryAccess());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        require(records.size() == RECORDS, records.size() + " records");
        for (int i = 0; i < RECORDS; i++) require(records.get(i).id().equals(ids[i]), "another ID in record " + (i + 1));
        var tag = server.getWorldData().getLoadedPlayerTag();
        require(tag != null, "no owner in level.dat");
        var copy = tag.copy();
        var kept = copy.getCompound("NeoForgeData").getCompound(Player.PERSISTED_NBT_TAG);
        owner(beforeJoining, record -> new Side(record.number(kept),
                item(copy, record.match().slot(), server.registryAccess()), false));
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        // Nothing but a note. Chunks must not be touched here.
        if (reading(event.getLevel().isClientSide()) && event.loadedFromDisk() && event.getEntity() instanceof Responder guard)
            waiting.add(guard);
    }

    @SubscribeEvent
    public static void ticked(LevelTickEvent.Post event) {
        if (!reading(event.getLevel().isClientSide())) return;
        for (var each = waiting.iterator(); each.hasNext(); ) {
            var guard = each.next();
            if (guard.level() != event.getLevel()) continue;
            each.remove();
            guard(guard);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void joined(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !reading(false)) return;
        require(player.getUUID().equals(owner) && player.tickCount == 0 && ownerAt == 0, "not the owner, or it has acted already");
        require(state(player).equals(ownerBefore), "the owner came back changed");
        var kept = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).copy();
        owner(ofOwner, record -> new Side(record.number(kept),
                player.getInventory().getItem(record.match().slot()).copy(), false));
        ownerAt = ++clock;
    }

    /** Nobody may act before the answer. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void acting(EntityTickEvent.Pre event) {
        var entity = event.getEntity();
        if (!reading(entity.level().isClientSide())) return;
        if (entity instanceof ServerPlayer) require(ownerAt > 0, "the owner acted first");
        if (entity instanceof Responder) {
            require(guardAt.containsKey(entity.getUUID()), "a guard acted first, " + entity);
            if (ownerAt == 0) early++;
        }
    }

    private static boolean reading(boolean client) {
        return !client && stage == Stage.READING;
    }

    private static void owner(List<Verdict> into, Function<HandoverMarks, Side> sides) {
        for (var record : records) {
            require(record.match().owner().equals(owner), "another owner");
            into.add(record.match().owner(sides.apply(record)));
        }
    }

    private static void guard(Responder guard) {
        var id = guard.getUUID();
        require(guard.tickCount == 0 && !guard.isRemoved() && loaded.put(id, guard) == null,
                "a guard loaded twice, or it has acted already, " + guard);
        require(state(guard).equals(guardsBefore.get(id)), "a guard came back changed, " + guard);
        var data = guard.getPersistentData();
        for (int i = 0; i < RECORDS; i++) {
            var record = records.get(i);
            if (record.match().guard().equals(id)) ofGuards[i] = record.match().guard(new Side(record.number(data),
                    guard.getMainHandItem().copy(), data.contains(GuardGoal.GUARD, Tag.TAG_COMPOUND)));
        }
        guardAt.put(id, ++clock);
    }

    /** Ambiguity comes first: a missing guard does not make it any clearer whose gun it is. */
    private static Result result(int index) {
        var match = records.get(index).match();
        for (int i = 0; i < RECORDS; i++) {
            var other = records.get(i).match();
            if (i == index) continue;
            if (ofOwner.get(index) == Verdict.EXACT && ofOwner.get(i) == Verdict.EXACT && match.slot() == other.slot()
                    || ofGuards[index] == Verdict.EXACT && ofGuards[i] == Verdict.EXACT && match.guard().equals(other.guard()))
                return Result.AMBIGUOUS;
        }
        if (ofGuards[index] == null) return Result.MISSING;
        if (ofOwner.get(index) == Verdict.REFUSED || ofGuards[index] == Verdict.REFUSED) return Result.HOLD;
        return ofOwner.get(index) == Verdict.DONE && ofGuards[index] == Verdict.DONE ? Result.DONE : Result.MATCH;
    }

    private static void judge(ServerPlayer player) {
        var count = new int[2][Verdict.values().length];
        var results = new EnumMap<Result, Integer>(Result.class);
        for (var each : Result.values()) results.put(each, 0);
        var before = new HashSet<UUID>();
        var after = new HashSet<UUID>();
        for (var each : Case.values()) {
            int i = each.ordinal();
            var result = result(i);
            var at = guardAt.getOrDefault(guards[i], 0);
            LogUtils.getLogger().info("AF5 identity opening={} {} owner={} guard={} result={}", opening, each, ofOwner.get(i),
                    ofGuards[i], result);
            require(ofOwner.get(i) == each.owner && beforeJoining.get(i) == each.owner, each + ": expected owner " + each.owner
                    + " but got " + beforeJoining.get(i) + " and " + ofOwner.get(i));
            require(ofGuards[i] == each.guard, each + ": expected guard " + each.guard + " but got " + ofGuards[i]);
            require(result == each.result, each + ": expected " + each.result + " but got " + result);
            require(switch (each.place) {
                case SPAWN -> at > 0 && at < ownerAt;
                case FAR -> at > ownerAt;
                case NOWHERE -> at == 0;
            }, each + ": wrong order, guard " + at + ", owner " + ownerAt);
            count[0][ofOwner.get(i).ordinal()]++;
            if (ofGuards[i] != null) count[1][ofGuards[i].ordinal()]++;
            results.merge(result, 1, Integer::sum);
            if (each.place == Place.SPAWN) before.add(guards[i]);
            if (each.place == Place.FAR) after.add(guards[i]);
        }
        unchanged(player.server);
        require(state(player).equals(ownerBefore), "the owner's items or IDs changed");
        loaded.forEach((id, guard) -> require(!guard.isRemoved() && state(guard).equals(guardsBefore.get(id)), "changed: " + guard));
        LogUtils.getLogger().info("AF5 identity opening={} guard ticks before the owner joined: {}", opening, early);
        LogUtils.getLogger().info("AF5 identity opening={} records={} owner={} guard={} {} guardFirst={} ownerFirst={}", opening,
                records.size(), text(count[0]), text(count[1]), results, before.size(), after.size());
    }

    /** Done, exact and refused. */
    private static String text(int[] count) {
        return count[0] + "/" + count[1] + "/" + count[2];
    }

    private static void unchanged(MinecraftServer server) {
        try {
            require(Arrays.equals(Files.readAllBytes(path(server)), log), "the log was changed");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Waits for the client to leave, so that nothing ticks between the records and the ordinary save on leaving. */
    private static void leave() {
        checked = opening;
        next(Stage.QUIT);
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!leaving) {
            require(System.nanoTime() - limit < 0, "the client did not leave");
            LockSupport.parkNanos(1_000_000);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        // Also called after a crash. Then this opening was not checked.
        saved = checked;
    }

    private static Path path(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("afterfall-identity-test.log");
    }

    private static ItemStack make(Kind kind) {
        int full = TimelessAPI.getCommonGunIndex(gun).orElseThrow().getGunData().getAmmoAmount();
        var builder = GunItemBuilder.create().setId(gun).setAmmoCount(kind == Kind.SHORT ? full - 1 : full).setAmmoInBarrel(true);
        if (kind == Kind.A || kind == Kind.B) {
            var attached = new EnumMap<AttachmentType, ResourceLocation>(AttachmentType.class);
            attached.put(type, kind == Kind.A ? first : second);
            builder.putAllVirtualAttachment(attached);
        }
        return builder.build().copy();
    }

    /** From saved data, in the way Inventory reads it. An unreadable item is a failure. */
    private static ItemStack item(CompoundTag saved, int slot, HolderLookup.Provider registries) {
        for (var entry : saved.getList("Inventory", Tag.TAG_COMPOUND))
            if ((((CompoundTag) entry).getByte("Slot") & 255) == slot) return ItemStack.parse(registries, entry).orElseThrow();
        return ItemStack.EMPTY;
    }

    /** Magazine and chamber. */
    private static int rounds(ItemStack stack) {
        return stack.getItem() instanceof AbstractGunItem type
                ? type.getCurrentAmmoCount(stack) + (type.hasBulletInBarrel(stack) ? 1 : 0) : -1;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF5 identity at " + stage + " opening " + opening + ": " + reason);
    }
}
