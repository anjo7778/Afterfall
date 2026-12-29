package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ListTag;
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

/** Four disposable hosted profiles. Only the assignment file differs on the three reopens. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FounderLedgerProof {
    private static final int BOOT = Integer.parseInt(System.getenv("AF_LEDGER_BOOT"));
    private static final String WORLD = "founder-ledger";
    private static final String MARK = "afterfall:governor_inlet_link";
    private static final String LEDGER = "saves/" + WORLD + "/data/afterfall_governor_inlets.dat";
    private static final UUID HOME = new UUID(716, 1), CHIEF = new UUID(716, 2);
    private static volatile UUID connected;
    private static volatile boolean started, done;
    private static boolean closing;
    private static int ticks;
    private static ServerPlayer founder;
    private static BlockPos linked, spare;
    private static final Path file = Path.of(LEDGER);

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_LEDGER_FAIL " + reason);
    }

    private static Path profile(int boot) {
        return Path.of(System.getenv("RUNNER_TEMP"), "af-founder-ledger", "pass-" + boot);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) throws IOException {
        var mc = Minecraft.getInstance();
        if (closing || mc.getOverlay() != null) return;
        if (!started && mc.screen instanceof TitleScreen title) {
            require("true".equals(System.getenv("GITHUB_ACTIONS"))
                    && "github-hosted".equals(System.getenv("AF_FOUNDER_RUNNER"))
                    && BOOT >= 1 && BOOT <= 4 && profile(BOOT).equals(Path.of("").toRealPath()), "profile");
            started = true;
            if (BOOT > 1) {
                mc.createWorldOpenFlows().openWorld(WORLD, () -> {
                    throw new IllegalStateException("AF_LEDGER_FAIL reopen");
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
            LogUtils.getLogger().info("AF_LEDGER_CLOSED boot={}", BOOT);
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
            linked = BlockPos.containing(eye.add(look.scale(3.8)));
            spare = BlockPos.containing(eye.add(look.scale(2.0)));
            Files.writeString(Path.of("slots"), linked.asLong() + "\n" + spare.asLong() + "\n",
                    StandardOpenOption.CREATE_NEW);
        } else {
            var slots = Files.readAllLines(profile(1).resolve("slots"));
            linked = BlockPos.of(Long.parseLong(slots.get(0)));
            spare = BlockPos.of(Long.parseLong(slots.get(1)));
        }
        require(!linked.equals(spare), "positions");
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

    private static void access(ServerLevel level, BlockPos pos, boolean assign) {
        require(founder.canInteractWithBlock(pos, 0) && level.getWorldBorder().isWithinBounds(pos)
                && level.isPositionEntityTicking(pos) && level.mayInteract(founder, pos)
                && (!assign || GovernorInlets.targets(founder, pos)), "reach");
    }

    private static void authority(ServerLevel level, SettlementData data) {
        var home = data.settlement(HOME);
        require(GovernorCommands.founder(level, founder.getUUID()) && data.settlements().size() == 1
                && home != null && home.kind() == Owner.PLAYER && home.owner().equals(founder.getUUID())
                && data.mutable(home) && !data.disputed(home) && data.civilianHome(CHIEF) == home
                && data.governors.office(home) != null && data.governors.office(home).citizen().equals(CHIEF),
                "authority");
    }

    private static UUID saved(Path path, BlockPos pos) throws IOException {
        var data = NbtIo.readCompressed(path, NbtAccounter.create(1048576L)).getCompound("data");
        var rows = data.getList("Links", Tag.TAG_COMPOUND);
        require(data.getInt("Version") == 1 && data.get("Links") instanceof ListTag
                && rows.size() == 1, "format");
        var row = rows.getCompound(0);
        require(row.contains("Pos", Tag.TAG_LONG) && row.getLong("Pos") == pos.asLong()
                && row.getUUID("Home").equals(HOME) && row.getUUID("Founder").equals(founder.getUUID())
                && row.hasUUID("Link"), "claim");
        return row.getUUID("Link");
    }

    private static void markers(ServerLevel level, BlockPos assigned, BlockPos free, UUID expected) {
        require(inlet(level, assigned).getPersistentData().getUUID(MARK).equals(expected)
                && !inlet(level, free).getPersistentData().contains(MARK), "machine-identity");
    }

    private static void visible(BlockPos pos) {
        var report = GovernorInlets.report(founder).orElseThrow();
        require(report.complete() && report.stores().size() == 1
                && new GovernorSupply.Reading(GovernorSupply.Status.LIVE, 0).equals(report.stores().get(pos)),
                "assigned");
    }

    private static void flush(ServerLevel level) throws IOException {
        require(level.getForcedChunks().isEmpty() && level.getServer().saveEverything(true, true, true), "save");
        IOUtilities.waitUntilIOWorkerComplete();
        require(level.getForcedChunks().isEmpty(), "tickets");
    }

    private static void first(ServerLevel l, SettlementData data) throws IOException {
        require(data.settlements().isEmpty() && data.found(HOME, Owner.PLAYER, founder.getUUID(),
                linked.getX(), linked.getZ(), Optional.empty())
                && data.register(CHIEF, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                        Personality.PRACTICAL) && data.recruit(CHIEF, HOME)
                && data.governors.appoint(data.settlement(HOME), founder.getUUID(), CHIEF, l.getGameTime()), "setup");
        authority(l, data);
        require(Files.notExists(file, java.nio.file.LinkOption.NOFOLLOW_LINKS), "not-fresh");
        var empty = GovernorInlets.report(founder).orElseThrow();
        require(empty.complete() && empty.stores().isEmpty() && Files.notExists(file), "first-report");
        place(l, linked);
        access(l, linked, true);
        require(GovernorInlets.link(founder, linked, true), "first-link");
        // Put a fresh unmarked target in front only after the first public assignment.
        place(l, spare);
        access(l, linked, false);
        access(l, spare, true);
        visible(linked);
        flush(l);
        markers(l, linked, spare, saved(file, linked));
    }

    private static void edits(ServerLevel l, SettlementData data, boolean allowed) {
        authority(l, data);
        access(l, linked, false);
        access(l, spare, true);
        boolean release = GovernorInlets.link(founder, linked, false);
        boolean assign = GovernorInlets.link(founder, spare, true);
        require(release == allowed && assign == allowed, "edit-result");
    }

    private static void reopen(ServerLevel l, SettlementData data) throws IOException {
        var pristine = profile(1).resolve(LEDGER);
        var original = Files.readAllBytes(pristine);
        require(original.length >= 64, "control-size");
        UUID prior = saved(pristine, linked);
        authority(l, data);
        markers(l, linked, spare, prior);
        if (BOOT == 2) {
            require(Files.mismatch(pristine, file) == -1, "clean-copy");
            visible(linked);
            edits(l, data, true);
            visible(spare);
            flush(l);
            UUID after = saved(file, spare);
            require(!prior.equals(after), "reused-link");
            markers(l, spare, linked, after);
            return;
        }
        int size = BOOT == 3 ? original.length / 2 : original.length - 4;
        byte[] damaged = Arrays.copyOf(original, size);
        for (int i = 0; i < 2; i++) {
            authority(l, data);
            access(l, linked, false);
            access(l, spare, true);
            require(GovernorInlets.report(founder).isEmpty(), "corrupt-report");
            edits(l, data, false);
            require(GovernorInlets.report(founder).isEmpty(), "corrupt-reopened");
            markers(l, linked, spare, prior);
            require(Arrays.equals(damaged, Files.readAllBytes(file)), "ledger-rewritten");
            if (i == 0) flush(l);
        }
    }

    private static void check(ServerLevel l) throws IOException {
        var data = SettlementData.get(l.getServer()).orElseThrow();
        if (BOOT == 1) first(l, data);
        else reopen(l, data);
        String result = switch (BOOT) {
            case 1 -> "fresh=created";
            case 2 -> "clean=editable";
            case 3 -> "half=held";
            case 4 -> "trailer=held";
            default -> throw new IllegalStateException("AF_LEDGER_FAIL profile");
        };
        LogUtils.getLogger().info("AF_LEDGER_OK boot={} founder=connected {}", BOOT, result);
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
        for (var pos : List.of(linked, spare)) {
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
