package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.logging.LogUtils;
import dev.afterfall.GovernorInlets.Office;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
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
    private static final UUID SUCCESSOR = new UUID(62, 3);
    private static final UUID NEW_OWNER = new UUID(62, 4);
    private static final Office OTHER = new Office(new UUID(63, 1), new UUID(63, 2), new UUID(63, 3));
    // A chunk can leave the player's view but remain in the dependency area of ticking chunks.
    // Place the outer inlet beyond that area, accounting for a block across a chunk boundary.
    private static final int SIMULATION = 5;
    private static final int MARGIN = ChunkLevel.MAX_LEVEL - ChunkLevel.byStatus(FullChunkStatus.ENTITY_TICKING);
    private static final int SEPARATION = SIMULATION + MARGIN + 2;
    private static volatile boolean narrow, sendOptions, sentOptions;
    private static volatile int clientRange = -1;
    private static int unsynced;
    private static boolean hiddenSeen, removedSeen;
    private static int detached;
    private static int stable;
    private static BlockPos far;
    private static ShelterInlet distant;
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
            // Only the disposable profile changes. No movement, input or chunk tickets.
            mc.options.renderDistance().set(SEPARATION + 2);
            clientRange = mc.options.renderDistance().get();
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
                        + " boots=3 remote=625 remoteFE=50 detached=40 successor=1 reassigned=1 former=denied");
            } else {
                LogUtils.getLogger().info("AF_FOUNDER_CLOSED boot={} water=375 fe=25", BOOT);
            }
            mc.stop();
        } else if (started) {
            if (narrow) {
                if (mc.options.renderDistance().get() != 3) mc.options.renderDistance().set(3);
                clientRange = mc.options.renderDistance().get();
                // Programmatic option changes need not pass through the options screen's send path.
                if (sendOptions && !sentOptions && mc.getConnection() != null) {
                    mc.options.broadcastOptions();
                    sentOptions = true;
                }
            }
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
        // Retain only the location. Owners and balances must come from the reopened world.
        Files.writeString(POSITION, Long.toString(pos.asLong()), StandardOpenOption.CREATE_NEW);
    }

    private static SettlementData settlements(ServerLevel level) {
        return SettlementData.fromStorage(level.getDataStorage()).orElseThrow();
    }

    private static void appoint(ServerLevel level, Office office) {
        var data = settlements(level);
        require(data.register(office.citizen(), Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                        Personality.PRACTICAL)
                && data.recruit(office.citizen(), office.site())
                && data.governors.appoint(data.settlement(office.site()), office.founder(),
                        office.citizen(), level.getGameTime()), "appoint");
    }

    private static void conserved(ServerLevel level) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        require(chunk != null && chunk.getBlockEntity(pos) == machine && !machine.isRemoved()
                && !level.getForcedChunks().contains(new ChunkPos(pos).toLong()), "local-identity");
        balance(level, machine, 375, 25);
    }

    private static void balance(ServerLevel level, ShelterInlet inlet, int water, int fe) {
        var tag = inlet.saveWithFullMetadata(level.registryAccess());
        require(tag.getInt("PureMb") == water && tag.getInt("Charge") == fe
                && inlet.getEnergyStored() == fe, "balance");
    }

    private static void restored(ServerLevel level) throws IOException {
        pos = BlockPos.of(Long.parseLong(Files.readString(POSITION)));
        var local = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        require(local != null && local.getBlockEntity(pos) instanceof ShelterInlet, "local-reopen");
        machine = (ShelterInlet) local.getBlockEntity(pos);
        conserved(level);
        var data = settlements(level);
        var site = data.settlement(HOME);
        require(data.settlements().size() == 2 && site != null
                && site.owner().equals(BOOT == 2 ? founder.getUUID() : NEW_OWNER)
                && data.civilianHome(SUCCESSOR) == site
                && data.governors.office(site).citizen().equals(SUCCESSOR), "persisted-office");
        var file = Path.of("saves", WORLD, "data", "afterfall_governor_inlets.dat");
        require(Files.isRegularFile(file), "missing-ledger");
        var ledger = NbtIo.readCompressed(file, NbtAccounter.create(1048576L)).getCompound("data");
        require(ledger.getInt("Version") == 1 && ledger.get("Links") instanceof ListTag, "ledger-format");
        var rows = (ListTag) ledger.get("Links");
        require(rows.size() == 2, "saved-link-count");
        boolean nearSeen = false, farSeen = false;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            long key = row.getLong("Pos");
            nearSeen |= key == pos.asLong() && row.getUUID("Home").equals(OTHER.site())
                    && row.getUUID("Founder").equals(OTHER.founder());
            farSeen |= key == distantPos().asLong() && row.getUUID("Home").equals(HOME)
                    && row.getUUID("Founder").equals(founder.getUUID());
        }
        require(nearSeen && farSeen, "persisted-links");
    }

    private static BlockPos distantPos() {
        return new ChunkPos((pos.getX() >> 4) + SEPARATION, pos.getZ() >> 4).getMiddleBlockPosition(pos.getY());
    }

    private static boolean loaded(ServerLevel level) {
        var key = new ChunkPos(far);
        require(!level.getForcedChunks().contains(key.toLong()), "forced-ticket");
        return level.getChunkSource().getChunkNow(key.x, key.z) != null;
    }

    private static void report(ServerLevel level, boolean near, boolean remote, boolean away) {
        require(loaded(level) == !away, "unexpected-availability");
        var sample = GovernorInlets.report(founder).orElseThrow();
        require(sample.tick() == level.getGameTime() && sample.complete() == !away
                && sample.stores().size() == (near ? 1 : 0) + (remote ? 1 : 0)
                && sample.observedMb() == (near ? 375 : 0) + (remote && !away ? 625 : 0), "founder-total");
        if (near) require(new GovernorSupply.Reading(GovernorSupply.Status.LIVE, 375)
                .equals(sample.stores().get(pos)), "near-reading");
        if (remote) {
            var expected = away ? new GovernorSupply.Reading(GovernorSupply.Status.UNLOADED, 0)
                    : new GovernorSupply.Reading(GovernorSupply.Status.LIVE, 625);
            require(expected.equals(sample.stores().get(far)), "remote-reading");
        }
        require(loaded(level) == !away, "scan-woke-remote");
        conserved(level);
        if (!away) balance(level, distant, 625, 50);
    }

    private static void otherOnly(ServerLevel level) {
        var sample = OTHER.report(level).orElseThrow();
        require(sample.complete() && sample.tick() == level.getGameTime() && sample.observedMb() == 375
                && sample.stores().size() == 1 && sample.stores().containsKey(pos), "other-stock");
        conserved(level);
    }

    private static void emptyOffice(ServerLevel level) {
        require(GovernorInlets.report(founder).isEmpty() && !GovernorInlets.link(founder, pos, false)
                && !GovernorInlets.link(founder, pos, true), "revoked-founder");
        conserved(level);
    }

    // The hosted failure filter accepts only lowercase letters and hyphens. No positions or IDs.
    private static String count(int n) {
        if (n < 0) return "unset";
        if (n > 40) return "over";
        String[] words = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"};
        return n < 10 ? words[n] : words[n / 10] + "-" + words[n % 10];
    }

    private static String unloadState(ServerLevel level) {
        var list = level.getServer().getPlayerList();
        var key = new ChunkPos(far);
        var at = founder.chunkPosition();
        int gap = Math.max(Math.abs(key.x - at.x), Math.abs(key.z - at.z));
        var chunk = level.getChunkSource().getChunkNow(key.x, key.z);
        return "unload-client-" + count(clientRange)
                + "-request-" + count(founder.requestedViewDistance())
                + "-view-" + count(list.getViewDistance())
                + "-sim-" + count(list.getSimulationDistance())
                + "-gap-" + count(gap) + "-margin-" + count(MARGIN)
                + (founder.getChunkTrackingView().contains(key) ? "-tracked" : "-outside")
                + (chunk == null ? "-absent" : "-visible")
                + (level.isPositionEntityTicking(far) ? "-ticking" : "-idle")
                + (level.areEntitiesLoaded(key.toLong()) ? "-entities" : "-noentities")
                + (distant == null ? "-waiting" : distant.isRemoved() ? "-removed" : "-retained")
                + (level.getForcedChunks().contains(key.toLong()) ? "-forced" : "-unforced")
                + (sentOptions ? "-sent" : sendOptions ? "-pending" : "-automatic")
                + (hiddenSeen ? "-sawabsence" : "-noabsence")
                + (removedSeen ? "-sawremoval" : "-noremoval")
                + "-streak-" + count(detached);
    }

    private static void firstSession(ServerLevel level) {
        var data = settlements(level);
        var previous = new Office(HOME, founder.getUUID(), RESIDENT);
        if (distant == null) {
            var key = new ChunkPos(far);
            if (!loaded(level) || !founder.getChunkTrackingView().contains(key)) return;
            int simulation = level.getServer().getPlayerList().getSimulationDistance();
            require(simulation == SIMULATION && Math.abs(key.x - founder.chunkPosition().x) > simulation + MARGIN,
                    "insufficient-separation");
            // Secondary fixture stock uses the native office setup API. Only the nearby inlet
            // is within player reach. Never pretend a remote block action came from the player.
            require(level.isEmptyBlock(far) && level.setBlockAndUpdate(far,
                    ShelterInlet.BLOCK.get().defaultBlockState()), "remote-placement");
            distant = (ShelterInlet) level.getBlockEntity(far);
            require(distant.receiveEnergy(675, false) == 675 && distant.importPure(625) == 625, "remote-seed");
            report(level, false, false, false);
            require(GovernorInlets.link(founder, pos, true), "public-link");
            report(level, true, false, false);
            require(previous.link(level, far, true), "remote-assignment");
            report(level, true, true, false);
            narrow = true;
            return;
        }
        if (clientRange == 3 && founder.requestedViewDistance() > 3) {
            if (++unsynced == 20) sendOptions = true;
        } else unsynced = 0;
        boolean visible = loaded(level);
        boolean removed = distant.isRemoved();
        hiddenSeen |= !visible;
        removedSeen |= removed;
        if (visible || !removed) {
            if (detached != 0) require(false, unloadState(level));
            return;
        }
        ++detached;
        report(level, true, true, true);
        require(!GovernorInlets.link(founder, far, false), "remote-edit");
        if (detached == 10) {
            require(data.governors.dismiss(data.settlement(HOME), founder.getUUID()), "dismiss");
            emptyOffice(level);
            appoint(level, new Office(HOME, founder.getUUID(), SUCCESSOR));
            report(level, true, true, true);
        }
        if (detached >= 10) require(previous.report(level).isEmpty() && !previous.link(level, far, false),
                "retired-office");
        if (detached == 40) {
            if (clientRange != 3 || founder.requestedViewDistance() != 3
                    || level.getServer().getPlayerList().getViewDistance() != 3
                    || founder.getChunkTrackingView().contains(new ChunkPos(far))
                    || level.isPositionEntityTicking(far) || level.areEntitiesLoaded(new ChunkPos(far).toLong()))
                require(false, unloadState(level));
            require(data.found(OTHER.site(), Owner.PLAYER, OTHER.founder(), pos.getX() + 64, pos.getZ(),
                    Optional.empty()), "other-home");
            appoint(level, OTHER);
            require(!OTHER.link(level, pos, true) && !OTHER.link(level, far, true), "duplicate-owner");
            require(GovernorInlets.link(founder, pos, false), "public-unlink");
            report(level, false, true, true);
            require(OTHER.link(level, pos, true), "reassign");
            otherOnly(level);
            require(!GovernorInlets.link(founder, pos, true), "reclaim");
            report(level, false, true, true);
        }
        require(!loaded(level), "action-woke-remote");
        if (detached == 40) done = true;
    }

    // No native founder transfer command. Change only the synthetic settlement owner using
    // the public Phase 4 snapshot codec. Leave the independent assignment ledger untouched.
    private static void changeSavedOwner(ServerLevel level) {
        var tag = settlements(level).save(new CompoundTag(), level.registryAccess());
        var sites = tag.getList("Settlements", Tag.TAG_COMPOUND);
        for (int i = 0; i < sites.size(); i++) {
            var site = sites.getCompound(i);
            if (HOME.toString().equals(site.getString("Id")))
                site.putString("Owner", NEW_OWNER.toString());
        }
        var revised = SettlementData.load(tag, level.registryAccess());
        require(revised.settlement(HOME).owner().equals(NEW_OWNER), "owner-fixture");
        revised.setDirty();
        level.getDataStorage().set(SettlementData.FILE_NAME, revised);
    }

    private static void afterRestart(ServerLevel level) {
        if (!loaded(level)) {
            require(stable == 0, "lost-remote");
            if (BOOT == 2) report(level, false, true, true);
            else emptyOffice(level);
            require(!loaded(level), "early-wake");
            return;
        }
        var chunk = level.getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4);
        require(chunk.getBlockEntity(far) instanceof ShelterInlet, "missing-remote");
        if (distant == null) distant = (ShelterInlet) chunk.getBlockEntity(far);
        require(chunk.getBlockEntity(far) == distant && !distant.isRemoved(), "remote-identity");
        balance(level, distant, 625, 50);
        otherOnly(level);
        ++stable;
        if (BOOT == 2 && stable <= 3) {
            report(level, false, true, false);
            require(!GovernorInlets.link(founder, pos, false) && !GovernorInlets.link(founder, pos, true),
                    "unauthorized-reassignment");
            if (stable < 3) return;
            changeSavedOwner(level);
        }
        emptyOffice(level);
        var former = new Office(HOME, founder.getUUID(), SUCCESSOR);
        require(former.report(level).isEmpty() && !former.link(level, far, false), "former-office");
        var incoming = new Office(HOME, NEW_OWNER, SUCCESSOR);
        require(incoming.report(level).isEmpty() && !incoming.link(level, far, false)
                && !incoming.link(level, far, true), "unapproved-transfer");
        otherOnly(level);
        balance(level, distant, 625, 50);
        require(loaded(level), "changed-availability");
        if (stable == 6) done = true;
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) throws IOException {
        if (!started || done) return;
        var server = event.getServer();
        require(!server.isDedicatedServer(), "integrated-only");
        if (++ticks > 1200) require(false, founder == null ? "connection-deadline"
                : unloadState(server.overworld()));
        var id = connected;
        var player = id == null ? null : server.getPlayerList().getPlayer(id);
        if (founder == null && (player == null || player.tickCount < 100 || !player.onGround())) return;
        var level = server.overworld();
        require(player != null && player.serverLevel() == level && level.getPlayerByUUID(id) == player
                && server.getPlayerList().getPlayers().size() == 1 && GovernorCommands.founder(level, id), "owner");
        if (founder == null) {
            founder = player;
            require(AfterfallConfig.ALPHA2_UTILITIES.get() && AfterfallConfig.ALPHA4_SETTLEMENTS.get(), "flags");
            if (BOOT == 1) setup(level);
            else restored(level);
            far = distantPos();
        }
        require(founder == player, "continuity");
        if (BOOT == 1) firstSession(level);
        else afterRestart(level);
    }
}
