package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.common.IOUtilities;

/** One disposable combined world, two native founder claims and one restart. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FounderReleaseProof {
    private static final int BOOT = Integer.parseInt(System.getenv("AF_RELEASE_BOOT"));
    private static final String WORLD = "founder-release";
    private static final String MARK = "afterfall:governor_inlet_link";
    private static final String LEDGER = "saves/" + WORLD + "/data/afterfall_governor_inlets.dat";
    private static final UUID HOME = new UUID(716, 1), CHIEF = new UUID(716, 2);
    private static volatile UUID connected;
    private static volatile boolean started, done;
    private static boolean closing;
    private static int ticks;
    private static ServerPlayer founder;
    private static BlockPos far, nearby;
    private static final Path file = Path.of(LEDGER);

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_RELEASE_FAIL " + reason);
    }

    private static Path profile() {
        return Path.of(System.getenv("RUNNER_TEMP"), "af-founder-release", "client");
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) throws IOException {
        var mc = Minecraft.getInstance();
        if (closing || mc.getOverlay() != null) return;
        if (!started && mc.screen instanceof TitleScreen title) {
            require("true".equals(System.getenv("GITHUB_ACTIONS"))
                    && "github-hosted".equals(System.getenv("AF_FOUNDER_RUNNER"))
                    && BOOT >= 1 && BOOT <= 2 && profile().equals(Path.of("").toRealPath()), "profile");
            started = true;
            if (BOOT > 1) {
                mc.createWorldOpenFlows().openWorld(WORLD, () -> {
                    throw new IllegalStateException("AF_RELEASE_FAIL reopen");
                });
                return;
            }
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.PEACEFUL,
                    false, rules, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT)
                            .createWorldDimensions(), title);
        } else if (done) {
            closing = true;
            require(mc.level != null && mc.getSingleplayerServer() != null, "disconnect");
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_RELEASE_CLOSED boot={}", BOOT);
            mc.stop();
        } else if (started) {
            connected = mc.player != null && mc.getSingleplayerServer() != null && mc.getConnection() != null
                    && mc.getConnection().getConnection().isConnected() ? mc.player.getUUID() : null;
        }
    }

    private static void positions() throws IOException {
        if (BOOT == 1) {
            var eye = founder.getEyePosition();
            var look = founder.getViewVector(1);
            far = BlockPos.containing(eye.add(look.scale(3.8)));
            nearby = BlockPos.containing(eye.add(look.scale(2.0)));
            Files.writeString(Path.of("slots"), far.asLong() + "\n" + nearby.asLong() + "\n",
                    StandardOpenOption.CREATE_NEW);
        } else {
            var slots = Files.readAllLines(profile().resolve("slots"));
            far = BlockPos.of(Long.parseLong(slots.get(0)));
            nearby = BlockPos.of(Long.parseLong(slots.get(1)));
        }
        require(!far.equals(nearby), "positions");
    }

    private static ShelterInlet inlet(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        require(chunk != null, "detached");
        var entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        require(entity instanceof ShelterInlet && !entity.isRemoved() && entity.getLevel() == level, "inlet");
        return (ShelterInlet) entity;
    }

    private static void place(ServerLevel level, BlockPos pos) {
        require(level.isEmptyBlock(pos)
                && level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState()), "place");
        require(!inlet(level, pos).getPersistentData().contains(MARK), "marked-at-placement");
    }

    private static void access(ServerLevel level, BlockPos pos) {
        require(founder.canInteractWithBlock(pos, 0) && level.getWorldBorder().isWithinBounds(pos)
                && level.isPositionEntityTicking(pos) && level.mayInteract(founder, pos)
                && GovernorInlets.targets(founder, pos), "reach");
    }

    private static void authority(ServerLevel level, SettlementData data) {
        var home = data.settlement(HOME);
        require(GovernorCommands.founder(level, founder.getUUID()) && data.settlements().size() == 1
                && home != null && home.kind() == Owner.PLAYER && home.owner().equals(founder.getUUID())
                && data.mutable(home) && !data.disputed(home) && data.civilianHome(CHIEF) == home
                && data.governors.office(home) != null && data.governors.office(home).citizen().equals(CHIEF),
                "authority");
    }

    private static final Path original = Path.of("original.dat");
    private static final Path identity = Path.of("original.identity");

    private static String attributes() throws IOException {
        var state = Files.readAttributes(file, "unix:dev,ino,size,lastModifiedTime,ctime");
        return state.get("dev") + "|" + state.get("ino") + "|" + state.get("size")
                + "|" + state.get("lastModifiedTime") + "|" + state.get("ctime");
    }

    private static void unchanged() throws IOException {
        require(!Files.isSameFile(file, original) && Files.mismatch(file, original) == -1
                && attributes().equals(Files.readString(identity)), "ledger-rewritten");
    }

    private static UUID claim(BlockPos pos) throws IOException {
        var data = NbtIo.readCompressed(original, NbtAccounter.create(1048576L)).getCompound("data");
        var rows = data.getList("Links", Tag.TAG_COMPOUND);
        require(data.getInt("Version") == 1 && rows.size() == 2, "format");
        for (int i = 0; i < 2; i++) {
            var row = rows.getCompound(i);
            if (!row.contains("Pos", Tag.TAG_LONG) || row.getLong("Pos") != pos.asLong()) continue;
            require(row.getUUID("Home").equals(HOME) && row.getUUID("Founder").equals(founder.getUUID())
                    && row.hasUUID("Link"), "claim");
            return row.getUUID("Link");
        }
        throw new IllegalStateException("AF_RELEASE_FAIL claim");
    }

    private static void intact(ServerLevel l, BlockPos pos, int water, int energy) throws IOException {
        var machine = inlet(l, pos);
        var tag = machine.saveWithFullMetadata(l.registryAccess());
        require(machine.getPersistentData().getUUID(MARK).equals(claim(pos)), "machine-identity");
        require(tag.getInt("PureMb") == water && tag.getInt("Charge") == energy
                && machine.getEnergyStored() == energy, "balance");
    }

    private static void observe(ServerLevel l, SettlementData data, boolean gap) throws IOException {
        authority(l, data);
        var report = GovernorInlets.report(founder).orElseThrow(() -> new IllegalStateException("AF_RELEASE_FAIL authority"));
        var active = GovernorSupply.Status.LIVE;
        var state = gap ? GovernorSupply.Status.UNKNOWN : active;
        require(report.stores().size() == 2 && report.complete() == !gap
                && report.observedMb() == (gap ? 625 : 1000)
                && new GovernorSupply.Reading(active, 625).equals(report.stores().get(far))
                && new GovernorSupply.Reading(state, gap ? 0 : 375).equals(report.stores().get(nearby)), "coverage");
        unchanged();
        intact(l, far, 625, 50);
        if (!gap) intact(l, nearby, 375, 25);
    }

    private static void bind(ServerLevel l, BlockPos pos, int water, int energy) {
        place(l, pos);
        access(l, pos);
        var machine = inlet(l, pos);
        require(machine.receiveEnergy(water + energy, false) == water + energy
                && machine.importPure(water) == water, "seed");
        require(GovernorInlets.link(founder, pos, true), "first-link");
    }

    private static void flush(ServerLevel level) throws IOException {
        require(level.getForcedChunks().isEmpty() && level.getServer().saveEverything(true, true, true), "save");
        IOUtilities.waitUntilIOWorkerComplete();
        require(level.getForcedChunks().isEmpty(), "tickets");
    }

    private static void first(ServerLevel l, SettlementData data) throws IOException {
        require(data.settlements().isEmpty() && data.found(HOME, Owner.PLAYER, founder.getUUID(),
                far.getX(), far.getZ(), Optional.empty())
                && data.register(CHIEF, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                        Personality.PRACTICAL) && data.recruit(CHIEF, HOME)
                && data.governors.appoint(data.settlement(HOME), founder.getUUID(), CHIEF, l.getGameTime()), "setup");
        authority(l, data);
        require(Files.notExists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS), "not-fresh");
        // Target the far inlet before the near one is placed in the same line of sight.
        bind(l, far, 625, 50);
        bind(l, nearby, 375, 25);
        flush(l);
        Files.copy(file, original);
        Files.writeString(identity, attributes(), StandardOpenOption.CREATE_NEW);
        require(!claim(far).equals(claim(nearby)), "claim");
        observe(l, data, false);
    }

    private static void absent(ServerLevel l, LevelChunk chunk) {
        require(l.getChunkSource().getChunkNow(nearby.getX() >> 4, nearby.getZ() >> 4) == chunk
                && l.getForcedChunks().isEmpty() && chunk.getBlockState(nearby).is(ShelterInlet.BLOCK.get())
                && chunk.getBlockEntityNbt(nearby) == null
                && chunk.getBlockEntity(nearby, LevelChunk.EntityCreationType.CHECK) == null, "gap");
    }

    private static void unavailable(ServerLevel l, SettlementData data) throws IOException {
        var chunk = l.getChunkSource().getChunkNow(nearby.getX() >> 4, nearby.getZ() >> 4);
        require(chunk != null, "detached");
        var machine = inlet(l, nearby);
        var saved = machine.saveWithFullMetadata(l.registryAccess());
        chunk.removeBlockEntity(nearby);
        require(machine.isRemoved(), "gap");
        absent(l, chunk);
        observe(l, data, true);
        for (boolean assign : new boolean[]{false, true}) {
            authority(l, data);
            access(l, nearby);
            absent(l, chunk);
            require(!GovernorInlets.link(founder, nearby, assign), assign ? "reassigned" : "released");
            absent(l, chunk);
            observe(l, data, true);
        }
        // Save only the assignment storage while the machine is unavailable.
        absent(l, chunk);
        l.getDataStorage().save();
        IOUtilities.waitUntilIOWorkerComplete();
        absent(l, chunk);
        observe(l, data, true);
        absent(l, chunk);
        chunk.setBlockEntityNbt(saved.copy());
        require(chunk.getBlockEntityNbt(nearby) != null && !chunk.getBlockEntities().containsKey(nearby), "pending");
        observe(l, data, false);
        var restored = inlet(l, nearby);
        require(restored != machine && chunk.getBlockEntityNbt(nearby) == null
                && saved.equals(restored.saveWithFullMetadata(l.registryAccess())), "promotion");
    }

    private static void check(ServerLevel l) throws IOException {
        var data = SettlementData.get(l.getServer()).orElseThrow();
        if (BOOT == 1) {
            first(l, data);
            unavailable(l, data);
        } else {
            // No setup or repairs on the restarted server.
            observe(l, data, false);
        }
        flush(l);
        observe(l, data, false);
        String mark = BOOT == 1 ? "held=1 live=625 restored=1000" : "restart=held claims=2 water=1000 fe=75";
        LogUtils.getLogger().info("AF_RELEASE_OK boot={} founder=connected {}", BOOT, mark);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) throws IOException {
        if (!started || done) return;
        var server = event.getServer();
        require(!server.isDedicatedServer() && ++ticks <= 1200, "timeout");
        var l = server.overworld();
        var id = connected;
        var player = id == null ? null : server.getPlayerList().getPlayer(id);
        if (founder == null && (player == null || player.tickCount < 100 || !player.onGround())) return;
        require(player != null && player.serverLevel() == l && l.getPlayerByUUID(id) == player
                && server.getPlayerList().getPlayers().size() == 1 && GovernorCommands.founder(l, id)
                && !player.createCommandSourceStack().hasPermission(2), "owner");
        if (founder == null) {
            founder = player;
            positions();
        }
        require(player == founder, "session");
        for (var pos : List.of(far, nearby)) {
            var key = new ChunkPos(pos);
            if (l.getChunkSource().getChunkNow(key.x, key.z) == null || !l.isPositionEntityTicking(pos)) return;
        }
        boolean water = AfterfallConfig.ALPHA2_UTILITIES.get();
        boolean settlements = AfterfallConfig.ALPHA4_SETTLEMENTS.get();
        try {
            AfterfallConfig.ALPHA2_UTILITIES.set(true);
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
            check(l);
        } finally {
            AfterfallConfig.ALPHA2_UTILITIES.set(water);
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(settlements);
        }
        done = true;
    }
}
