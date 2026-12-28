package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import dev.afterfall.HandoverMatch.Side;
import dev.afterfall.HandoverMatch.Verdict;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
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
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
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
 * Whether each side of a recorded handover can be compared with its record before it acts, in a world that was really closed
 * and opened again. No handover takes place. The first opening makes up owner, guards and records as a split save would leave
 * them. The next two only read, and both have to come to the same answers from the same file.
 *
 * <p>Five guards stand at the world's spawn and load before the owner joins. Five stand where the owner is, far from there, and
 * load afterwards. One recorded guard does not exist. Only for a hosted runner. It creates its own world in a new folder, uses
 * no keys or mouse, and saves only by leaving the world in the ordinary way.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardMatchCheck {
    private static final String WORLD = "guard-match-" + UUID.randomUUID();
    private static final ResourceLocation GUN = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    /** Test data, not a save format. The owner has it in the part that NeoForge keeps on respawn. */
    private static final String NUMBER = "AfterfallMatchTest";
    private static final int OPENINGS = 3, DISTANCE = 320;
    /** Ticks for one stage, of calm before leaving, and for the whole check on the client. */
    private static final int PATIENCE = 1200, CALM = 100, CLIENT = 20 * 60 * 10;
    /** The owner has taken part in this many handovers. */
    private static final int OWNER_NUMBER = 3;
    /** Where the gun of OWNER_MOVED lies instead. */
    private static final int ELSEWHERE = 20;

    private enum Stage { TITLE, GENERATING, MOVING, ARMED, QUIT, CLOSING, REOPEN, READING, CLOSED }

    private enum Place { SPAWN, FAR, NOWHERE }

    /** One record each, in this order, with what each side has to answer. */
    private enum Case {
        BOTH(Verdict.DONE, Verdict.DONE, Place.SPAWN),
        OWNER_ONLY(Verdict.DONE, Verdict.EXACT, Place.SPAWN),
        OWNER_ONLY_FAR(Verdict.DONE, Verdict.EXACT, Place.FAR),
        GUARD_ONLY(Verdict.EXACT, Verdict.DONE, Place.SPAWN),
        GUARD_ONLY_FAR(Verdict.EXACT, Verdict.DONE, Place.FAR),
        NEITHER(Verdict.EXACT, Verdict.EXACT, Place.FAR),
        /** The gun lies in another slot. */
        OWNER_MOVED(Verdict.REFUSED, Verdict.DONE, Place.SPAWN),
        /** The gun in the recorded slot has one round less. */
        OWNER_FIRED(Verdict.REFUSED, Verdict.EXACT, Place.FAR),
        /** The guard holds a used sword. */
        GUARD_STALE(Verdict.EXACT, Verdict.REFUSED, Place.SPAWN),
        /** The right sword, but the guard already has an assignment without this number. */
        GUARD_ASSIGNED(Verdict.EXACT, Verdict.REFUSED, Place.FAR),
        GUARD_ABSENT(Verdict.EXACT, null, Place.NOWHERE);

        final Verdict owner, guard;
        final Place place;

        Case(Verdict owner, Verdict guard, Place place) {
            this.owner = owner;
            this.guard = guard;
            this.place = place;
        }

        long sequence() { return ordinal() + 1; }

        /** The owner no longer has the guns of the finished handovers. */
        int slot() { return sequence() <= OWNER_NUMBER ? 30 + ordinal() : ordinal() - OWNER_NUMBER; }
    }

    // Written by one thread and read by the other.
    private static volatile Stage stage = Stage.TITLE;
    private static volatile int opening = 1, checked, saved;
    private static volatile boolean leaving;

    // Client thread
    private static int clientTicks;

    // Server thread, one after another. Every hand-over passes a volatile field.
    private static int waited, full, clock, ownerAt, early;
    private static BlockPos far;
    private static UUID owner;
    private static final UUID[] guards = new UUID[Case.values().length];
    private static byte[] log;
    private static List<HandoverMatch> records;
    private static final List<Verdict> beforeJoining = new ArrayList<>(), ofOwner = new ArrayList<>();
    private static final Map<UUID, Verdict> ofGuards = new HashMap<>();
    private static final Map<UUID, Integer> guardAt = new HashMap<>();
    private static final List<Responder> waiting = new ArrayList<>();

    private GuardMatchCheck() {}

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
                mc.createWorldOpenFlows().openWorld(WORLD, () -> { throw new IllegalStateException("AF5 match: refused"); });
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
            LogUtils.getLogger().info("AF5 match PASS world reopened twice, log unchanged");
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
                place(player.serverLevel(), Place.FAR, far.offset(-4, 0, 3));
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
                if (ownerAt == 0 || ofGuards.size() < Case.values().length - 1 || waited < CALM) return;
                judge(server, player);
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

    /** No bell, so nobody is on duty and nobody walks away. */
    private static void place(ServerLevel level, Place place, BlockPos from) {
        int row = 0;
        for (var each : Case.values()) {
            if (each.place != place) continue;
            var pos = from.east(2 * row++);
            var guard = Responder.Role.SOLDIER.type.get().create(level);
            guard.moveTo(pos.getBottomCenter());
            guard.station(pos);
            if (each.guard == Verdict.DONE) {
                // With one round less than recorded. After the number, the items must not matter.
                guard.setItemSlot(EquipmentSlot.MAINHAND, gun(each, capacity() - 1));
                guard.getPersistentData().putLong(NUMBER, each.sequence());
            }
            if (each == Case.GUARD_STALE) guard.getMainHandItem().setDamageValue(1);
            if (each.guard == Verdict.DONE || each == Case.GUARD_ASSIGNED) {
                var duty = new CompoundTag();
                duty.putLong("depot", pos.asLong());
                guard.getPersistentData().put(GuardGoal.GUARD, duty);
            }
            require(level.addFreshEntity(guard), "no guard for " + each);
            guards[each.ordinal()] = guard.getUUID();
        }
    }

    private static void equip(ServerPlayer player) {
        owner = player.getUUID();
        full = capacity() + 1;
        for (var each : Case.values()) if (each.sequence() > OWNER_NUMBER)
            player.getInventory().setItem(each == Case.OWNER_MOVED ? ELSEWHERE : each.slot(),
                    gun(each, capacity() - (each == Case.OWNER_FIRED ? 1 : 0)));
        var kept = new CompoundTag();
        kept.putLong(NUMBER, OWNER_NUMBER);
        player.getPersistentData().put(Player.PERSISTED_NBT_TAG, kept);
        guards[Case.GUARD_ABSENT.ordinal()] = UUID.randomUUID();
    }

    /** The records a real handover would have written, in the form of HandoverLog. */
    private static void record(ServerPlayer player) {
        var inventory = player.getInventory();
        try {
            var file = new FrameLog(path(player.server));
            for (var each : Case.values()) {
                var gun = switch (each) {
                    case BOTH, OWNER_ONLY, OWNER_ONLY_FAR -> gun(each, capacity());
                    case OWNER_MOVED -> inventory.getItem(ELSEWHERE).copy();
                    // Another gun as it is now, under this name. Only the number of rounds differs.
                    case OWNER_FIRED -> named(inventory.getItem(Case.GUARD_STALE.slot()).copy(), each);
                    default -> inventory.getItem(each.slot()).copy();
                };
                require(rounds(gun) == full, "wrong gun for " + each);
                file.append(new HandoverMatch(each.sequence(), owner, each.slot(), guards[each.ordinal()], far.asLong(), gun,
                        new ItemStack(Items.IRON_SWORD)).encode(player.registryAccess()));
            }
            log = Files.readAllBytes(path(player.server));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        require(rounds(inventory.getItem(Case.OWNER_FIRED.slot())) == full - 1, "the fired gun is full");
    }

    // Later openings: only reading

    /** The owner's side can be read here already, before any level ticks. */
    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        var server = event.getServer();
        if (server.isDedicatedServer() || stage != Stage.READING) return;
        waited = clock = ownerAt = early = 0;
        for (var list : List.of(beforeJoining, ofOwner, waiting)) list.clear();
        ofGuards.clear();
        guardAt.clear();
        try {
            require(Arrays.equals(Files.readAllBytes(path(server)), log), "the log changed while the world was closed");
            records = HandoverMatch.read(path(server), server.registryAccess());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        require(records.size() == Case.values().length, records.size() + " records");
        var tag = server.getWorldData().getLoadedPlayerTag();
        require(tag != null, "no owner in level.dat");
        var copy = tag.copy();
        var number = copy.getCompound("NeoForgeData").getCompound(Player.PERSISTED_NBT_TAG).getLong(NUMBER);
        owner(beforeJoining, record -> new Side(number, item(copy, record.slot(), server.registryAccess()), false));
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
        var number = player.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getLong(NUMBER);
        owner(ofOwner, record -> new Side(number, player.getInventory().getItem(record.slot()).copy(), false));
        ownerAt = ++clock;
    }

    /** Nobody may act before the answer. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void acting(EntityTickEvent.Pre event) {
        var entity = event.getEntity();
        if (!reading(entity.level().isClientSide())) return;
        if (entity instanceof ServerPlayer) require(ownerAt > 0, "the owner acted first");
        if (entity instanceof Responder) {
            require(ofGuards.containsKey(entity.getUUID()), "a guard acted first, " + entity);
            if (ownerAt == 0) early++;
        }
    }

    private static boolean reading(boolean client) {
        return !client && stage == Stage.READING;
    }

    private static void owner(List<Verdict> into, Function<HandoverMatch, Side> sides) {
        for (var record : records) {
            require(record.owner().equals(owner), "another owner");
            var side = sides.apply(record);
            into.add(record.owner(side));
            repeated(side, record::owner, record::replayOwner, record);
        }
    }

    private static void guard(Responder guard) {
        var found = records.stream().filter(record -> record.guard().equals(guard.getUUID())).toList();
        require(found.size() == 1 && guard.tickCount == 0 && !guard.isRemoved(), "an unknown guard, or it has acted already, " + guard);
        var record = found.getFirst();
        var data = guard.getPersistentData();
        var side = new Side(data.getLong(NUMBER), guard.getMainHandItem().copy(), data.contains(GuardGoal.GUARD, Tag.TAG_COMPOUND));
        require(ofGuards.put(guard.getUUID(), record.guard(side)) == null, "a guard loaded twice");
        guardAt.put(guard.getUUID(), ++clock);
        repeated(side, record::guard, record::replayGuard, record);
    }

    /** On the copy only: an exact side is finished by one replay, and nothing else ever changes. */
    private static void repeated(Side side, Function<Side, Verdict> verdict, Function<Side, Side> replay, HandoverMatch record) {
        var before = verdict.apply(side);
        var once = replay.apply(side);
        require(before == Verdict.EXACT ? once != side && once.number() == record.sequence() : once == side,
                "wrong replay of " + record.sequence() + ", " + before);
        require(verdict.apply(once) == (before == Verdict.EXACT ? Verdict.DONE : before) && replay.apply(once) == once,
                "replayed twice, " + record.sequence());
    }

    private static void judge(MinecraftServer server, ServerPlayer player) {
        var count = new int[2][Verdict.values().length];
        int first = 0, later = 0;
        for (var each : Case.values()) {
            var answer = ofOwner.get(each.ordinal());
            var other = ofGuards.get(guards[each.ordinal()]);
            var at = guardAt.getOrDefault(guards[each.ordinal()], 0);
            LogUtils.getLogger().info("AF5 match opening={} {} owner={} guard={} place={}", opening, each, answer, other, each.place);
            require(answer == each.owner && beforeJoining.get(each.ordinal()) == each.owner, each + ": expected owner " + each.owner
                    + " but got " + beforeJoining.get(each.ordinal()) + " and " + answer);
            require(other == each.guard, each + ": expected guard " + each.guard + " but got " + other);
            require(switch (each.place) {
                case SPAWN -> at > 0 && at < ownerAt;
                case FAR -> at > ownerAt;
                case NOWHERE -> at == 0;
            }, each + ": wrong order, guard " + at + ", owner " + ownerAt);
            count[0][answer.ordinal()]++;
            if (other != null) count[1][other.ordinal()]++;
            if (each.place == Place.SPAWN) first++;
            if (each.place == Place.FAR) later++;
        }
        int guns = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++)
            if (player.getInventory().getItem(slot).getItem() instanceof AbstractGunItem) guns++;
        require(guns == Case.values().length - OWNER_NUMBER, "the owner has " + guns + " guns");
        try {
            require(Arrays.equals(Files.readAllBytes(path(server)), log), "the log was changed");
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        LogUtils.getLogger().info("AF5 match opening={} guard ticks before the owner joined: {}", opening, early);
        LogUtils.getLogger().info("AF5 match opening={} records={} owner={} guard={} absent=1 guardFirst={} ownerFirst={}", opening,
                records.size(), text(count[0]), text(count[1]), first, later);
    }

    /** Done, exact and refused. */
    private static String text(int[] count) {
        return count[0] + "/" + count[1] + "/" + count[2];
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
        return server.getWorldPath(LevelResource.ROOT).resolve("afterfall-match-test.log");
    }

    private static int capacity() {
        return TimelessAPI.getCommonGunIndex(GUN).orElseThrow().getGunData().getAmmoAmount();
    }

    private static ItemStack gun(Case each, int rounds) {
        return named(GunItemBuilder.create().setId(GUN).setAmmoCount(rounds).setAmmoInBarrel(true).build().copy(), each);
    }

    private static ItemStack named(ItemStack gun, Case each) {
        gun.set(DataComponents.CUSTOM_NAME, Component.literal("Gun " + each.sequence()));
        return gun;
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
        if (!ok) throw new IllegalStateException("AF5 match at " + stage + " opening " + opening + ": " + reason);
    }
}
