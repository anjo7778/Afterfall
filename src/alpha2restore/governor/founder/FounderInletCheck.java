package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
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

/** Hosted development client only. Reuses the no-input lifecycle from GovernorDistanceProof. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FounderInletCheck {
    private static final int BOOT = Integer.parseInt(System.getenv("AF_FOUNDER_BOOT"));
    private static final String WORLD = "inlet-restart";
    private static final UUID HOME = new UUID(62, 1);
    private static final UUID RESIDENT = new UUID(62, 2);
    private static final Path POSITION = Path.of("inlet-position.txt");
    private static volatile UUID connected;
    private static volatile boolean started, done;
    private static boolean closing;
    private static int ticks;
    private static long observedAt;
    private static BlockPos pos;
    private static ShelterInlet machine;
    private static ServerPlayer founder;

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_FOUNDER_FAIL " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (closing || mc.getOverlay() != null) return;
        if (!started && mc.screen instanceof TitleScreen title) {
            require("github-hosted".equals(System.getenv("AF_FOUNDER_RUNNER"))
                    && "true".equals(System.getenv("GITHUB_ACTIONS")), "runner");
            require(BOOT >= 1 && BOOT <= 3, "phase");
            started = true;
            if (BOOT > 1) {
                mc.createWorldOpenFlows().openWorld(WORLD, () -> {
                    throw new IllegalStateException("AF_FOUNDER_FAIL reopen");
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
            if (BOOT == 3) {
                LogUtils.getLogger().info("AF_FOUNDER_PASS owner=connected linked=375 unlinked=0 water=375 fe=25"
                        + " boots=3 persisted=375 restoredAfterUnlink=0");
            } else {
                LogUtils.getLogger().info("AF_FOUNDER_CLOSED boot={} water=375 fe=25", BOOT);
            }
            mc.stop();
        } else if (started) {
            connected = mc.player != null && mc.getSingleplayerServer() != null && mc.getConnection() != null
                    && mc.getConnection().getConnection().isConnected() ? mc.player.getUUID() : null;
        }
    }

    private static void setup(ServerLevel level) throws IOException {
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        require(data.settlements().isEmpty()
                && data.found(HOME, Owner.PLAYER, founder.getUUID(), founder.getBlockX(), founder.getBlockZ(),
                        Optional.empty())
                && data.register(RESIDENT, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                        Personality.PRACTICAL)
                && data.recruit(RESIDENT, HOME)
                && data.governors.appoint(data.settlement(HOME), founder.getUUID(), RESIDENT, level.getGameTime()),
                "appointment");

        // Put the fixture in the existing sight line. Never move, turn or issue input to the player.
        pos = BlockPos.containing(founder.getEyePosition().add(founder.getViewVector(1).scale(2.5)));
        require(level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null
                && level.isPositionEntityTicking(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.mayInteract(founder, pos) && level.isEmptyBlock(pos), "location");
        require(level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState())
                && GovernorInlets.targets(founder, pos), "target");
        machine = (ShelterInlet) level.getBlockEntity(pos);
        require(machine != null && machine.receiveEnergy(400, false) == 400 && machine.importPure(375) == 375,
                "seed");
        conserved(level);
        // Retain only the location for independent checks after the assignment has been deleted.
        Files.writeString(POSITION, Long.toString(pos.asLong()), StandardOpenOption.CREATE_NEW);
    }

    private static void reopen(ServerLevel level) throws IOException {
        pos = BlockPos.of(Long.parseLong(Files.readString(POSITION)));
        var data = SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
        var site = data.settlement(HOME);
        require(data.settlements().size() == 1 && site != null && site.owner().equals(founder.getUUID())
                && data.civilianHome(RESIDENT) == site && data.governors.office(site) != null
                && data.governors.office(site).citizen().equals(RESIDENT), "restored-office");

        // A missing or malformed file must never count as a successful unassignment.
        var file = Path.of("saves", WORLD, "data", "afterfall_governor_inlets.dat");
        require(Files.isRegularFile(file), "missing-ledger");
        var ledger = NbtIo.readCompressed(file, NbtAccounter.create(1048576L)).getCompound("data");
        require(ledger.getInt("Version") == 1 && ledger.get("Links") instanceof ListTag, "ledger-format");
        var rows = (ListTag) ledger.get("Links");
        require(rows.size() == (BOOT == 2 ? 1 : 0), "saved-link-count");
        if (BOOT == 2) {
            var row = rows.getCompound(0);
            require(row.getLong("Pos") == pos.asLong() && row.getUUID("Home").equals(HOME)
                    && row.getUUID("Founder").equals(founder.getUUID()), "saved-owner");
        }
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        require(chunk != null && level.isPositionEntityTicking(pos)
                && chunk.getBlockEntity(pos) instanceof ShelterInlet, "restored-inlet");
        machine = (ShelterInlet) chunk.getBlockEntity(pos);
        conserved(level);
    }

    private static void conserved(ServerLevel level) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        require(chunk != null && chunk.getBlockEntity(pos) == machine && !machine.isRemoved(), "identity");
        var tag = machine.saveWithFullMetadata(level.registryAccess());
        require(tag.getInt("PureMb") == 375 && tag.getInt("Charge") == 25 && machine.getEnergyStored() == 25,
                "balance");
    }

    private static void report(ServerLevel level, boolean linked) {
        var result = GovernorInlets.report(founder);
        require(result.isPresent(), "authorization");
        var sample = result.orElseThrow();
        require(sample.tick() == level.getGameTime() && sample.complete(), "freshness");
        if (linked) {
            var reading = sample.stores().get(pos);
            require(sample.stores().size() == 1 && reading != null && reading.status() == GovernorSupply.Status.LIVE
                    && reading.pureMb() == 375 && sample.observedMb() == 375, "linked-report");
        } else {
            require(sample.stores().isEmpty() && sample.observedMb() == 0, "unassigned-report");
        }
        conserved(level);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) throws IOException {
        if (!started || done) return;
        var server = event.getServer();
        require(!server.isDedicatedServer() && ++ticks <= 1200, "deadline");
        var id = connected;
        var player = id == null ? null : server.getPlayerList().getPlayer(id);
        if (founder == null && (player == null || player.tickCount < 100 || !player.onGround())) return;
        var level = server.overworld();
        require(player != null && player.serverLevel() == level && level.getPlayerByUUID(id) == player
                && server.getPlayerList().getPlayers().size() == 1 && GovernorCommands.founder(level, id), "owner");
        if (founder == null) {
            founder = player;
            require(AfterfallConfig.ALPHA2_UTILITIES.get() && AfterfallConfig.ALPHA4_SETTLEMENTS.get(), "flags");
            if (BOOT == 1) {
                setup(level);
                report(level, false);
                require(GovernorInlets.link(founder, pos, true), "link");
                conserved(level);
            } else {
                reopen(level);
            }
            report(level, BOOT != 3);
            observedAt = level.getGameTime();
            return;
        }
        require(player == founder && level.getGameTime() > observedAt, "continuity");
        if (level.getGameTime() == observedAt + 1) {
            report(level, BOOT != 3);
            if (BOOT == 2) {
                require(GovernorInlets.link(founder, pos, false), "unlink");
                conserved(level);
                report(level, false);
            }
        } else {
            require(level.getGameTime() == observedAt + 2, "tick-gap");
            report(level, BOOT == 1);
            done = true;
        }
    }
}
