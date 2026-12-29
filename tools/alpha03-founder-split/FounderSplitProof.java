package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;

import com.mojang.logging.LogUtils;
import dev.afterfall.GovernorInlets.Office;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import net.minecraft.world.level.block.Blocks;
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

/** Temporary hosted client source. Each boot owns a fresh profile and a closed-world copy. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class FounderSplitProof {
    private static final int BOOT = Integer.parseInt(System.getenv("AF_SPLIT_BOOT"));
    private static final String WORLD = "founder-split";
    private static final String MARK = "afterfall:governor_inlet_link";
    private static final String LEDGER = "saves/" + WORLD + "/data/afterfall_governor_inlets.dat";
    private static final UUID HOME = id(1), FIRST = id(2), NEXT = id(3);
    private static final Office OTHER = new Office(id(4), id(5), id(6));
    private static volatile UUID connected;
    private static volatile boolean started, done;
    private static boolean closing;
    private static int ticks;
    private static ServerPlayer founder;
    private static BlockPos old, fresh, a, b;

    private record Row(UUID site, UUID founder, UUID link) {}
    private static UUID id(long n) { return new UUID(715, n); }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_SPLIT_FAIL " + reason);
    }

    private static Path profile(int boot) {
        return Path.of(System.getenv("RUNNER_TEMP"), "af-founder-split", "pass-" + boot);
    }

    private static String region(BlockPos pos) {
        return "r." + (pos.getX() >> 9) + "." + (pos.getZ() >> 9) + ".mca";
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) throws IOException {
        var mc = Minecraft.getInstance();
        if (closing || mc.getOverlay() != null) return;
        if (!started && mc.screen instanceof TitleScreen title) {
            require("true".equals(System.getenv("GITHUB_ACTIONS"))
                    && "github-hosted".equals(System.getenv("AF_FOUNDER_RUNNER"))
                    && BOOT >= 1 && BOOT <= 5 && profile(BOOT).equals(Path.of("").toRealPath()), "profile");
            started = true;
            if (BOOT > 1) {
                mc.createWorldOpenFlows().openWorld(WORLD, () -> {
                    throw new IllegalStateException("AF_SPLIT_FAIL reopen");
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
            LogUtils.getLogger().info("AF_SPLIT_CLOSED boot={}", BOOT);
            mc.stop();
        } else if (started) {
            connected = mc.player != null && mc.getSingleplayerServer() != null && mc.getConnection() != null
                    && mc.getConnection().getConnection().isConnected() ? mc.player.getUUID() : null;
        }
    }

    private static void positions() throws IOException {
        if (BOOT == 1) {
            old = BlockPos.containing(founder.getEyePosition().add(founder.getViewVector(1).scale(2.5)));
            fresh = Math.abs(old.getX()) <= Math.abs(old.getZ())
                    ? new BlockPos(old.getX() < 0 ? 12 : -13, old.getY(), old.getZ())
                    : new BlockPos(old.getX(), old.getY(), old.getZ() < 0 ? 12 : -13);
            require(!region(old).equals(region(fresh)), "separate-regions");
            Files.writeString(Path.of("slots"), old.asLong() + "\n" + fresh.asLong() + "\n"
                    + region(old) + "\n" + region(fresh) + "\n", StandardOpenOption.CREATE_NEW);
        } else {
            var lines = Files.readAllLines(profile(1).resolve("slots"));
            old = BlockPos.of(Long.parseLong(lines.get(0)));
            fresh = BlockPos.of(Long.parseLong(lines.get(1)));
            require(region(old).equals(lines.get(2)) && region(fresh).equals(lines.get(3))
                    && !region(old).equals(region(fresh)), "slot-regions");
        }
        a = old.above(3);
        b = fresh.above(3);
    }

    private static Map<BlockPos, Row> claims(int boot) throws IOException {
        var tag = NbtIo.readCompressed(profile(boot).resolve(LEDGER), NbtAccounter.create(1048576L)).getCompound("data");
        require(tag.getInt("Version") == 1 && tag.get("Links") instanceof ListTag, "format");
        var rows = tag.getList("Links", Tag.TAG_COMPOUND);
        var result = new HashMap<BlockPos, Row>();
        var unique = new HashSet<UUID>();
        require(rows.size() == 4, "links");
        for (int i = 0; i < rows.size(); i++) {
            var entry = rows.getCompound(i);
            var row = new Row(entry.getUUID("Home"), entry.getUUID("Founder"), entry.getUUID("Link"));
            require(entry.contains("Pos", Tag.TAG_LONG) && unique.add(row.link())
                    && result.put(BlockPos.of(entry.getLong("Pos")), row) == null, "duplicate");
        }
        require(result.keySet().equals(Set.of(a, b, old, fresh)), "positions");
        int stage = boot >= 4 ? 2 : boot;
        for (var pos : result.keySet()) {
            var row = result.get(pos);
            boolean mine = pos.equals(a) || pos.equals(old) && stage >= 2 || pos.equals(fresh) && stage == 3;
            require(row.site().equals(mine ? HOME : OTHER.site())
                    && row.founder().equals(mine ? founder.getUUID() : OTHER.founder()), "saved-owner");
        }
        return result;
    }

    private static ShelterInlet inlet(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        require(chunk != null, "detached");
        var entity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        require(entity instanceof ShelterInlet && !entity.isRemoved() && entity.getLevel() == level, "inlet");
        return (ShelterInlet) entity;
    }

    private static void seed(ServerLevel l, BlockPos pos, int water, int fe) {
        require(l.isEmptyBlock(pos) && l.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState()), "placement");
        var tank = inlet(l, pos);
        if (water != 0) require(tank.receiveEnergy(water + fe, false) == water + fe
                && tank.importPure(water) == water, "seed");
    }

    private static void physical(ServerLevel l, BlockPos pos, UUID link, int water, int fe) {
        var tank = inlet(l, pos);
        var tag = tank.saveWithFullMetadata(l.registryAccess());
        require(tank.getPersistentData().getUUID(MARK).equals(link)
                && tag.contains("PureMb", Tag.TAG_INT) && tag.contains("Charge", Tag.TAG_INT)
                && tag.getInt("PureMb") == water
                && tag.getInt("Charge") == fe && tank.getEnergyStored() == fe, "balance-or-marker");
    }

    private static void intact(ServerLevel l, int stage) throws IOException {
        var rows = claims(stage);
        if (stage >= 4) {
            require(rows.equals(claims(2)), "mixed-ledger");
            require(!rows.get(old).link().equals(claims(1).get(old).link())
                    && !rows.get(fresh).link().equals(claims(3).get(fresh).link()), "split-missing");
        }
        physical(l, a, rows.get(a).link(), 375, 25);
        physical(l, b, rows.get(b).link(), 625, 25);
        physical(l, old, (stage >= 4 ? claims(1) : rows).get(old).link(), 275, 35);
        physical(l, fresh, (stage >= 4 ? claims(3) : rows).get(fresh).link(),
                stage >= 3 ? 425 : 0, stage >= 3 ? 45 : 0);
    }

    private static Office current(UUID citizen) { return new Office(HOME, founder.getUUID(), citizen); }

    private static void appoint(SettlementData data, Office office, long now) {
        var who = office.citizen();
        require(data.register(who, Role.CIVILIAN, Role.CIVILIAN.initial, new Needs(0, 0, 0),
                Personality.PRACTICAL) && data.recruit(who, office.site())
                && data.governors.appoint(data.settlement(office.site()), office.founder(), who, now), "appoint");
    }

    private static void target(ServerLevel l) {
        require(founder.canInteractWithBlock(old, 0) && l.getWorldBorder().isWithinBounds(old)
                && l.isPositionEntityTicking(old) && l.mayInteract(founder, old)
                && GovernorInlets.targets(founder, old), "not-targetable");
    }

    private static void first(ServerLevel l, SettlementData data) {
        require(data.settlements().isEmpty()
                && data.found(HOME, Owner.PLAYER, founder.getUUID(), old.getX(), old.getZ(), Optional.empty())
                && data.found(OTHER.site(), Owner.PLAYER, OTHER.founder(), fresh.getX(), fresh.getZ(), Optional.empty()),
                "homes");
        appoint(data, current(FIRST), l.getGameTime());
        appoint(data, OTHER, l.getGameTime());
        seed(l, a, 375, 25);
        seed(l, b, 625, 25);
        seed(l, old, 275, 35);
        seed(l, fresh, 0, 0);
        require(current(FIRST).link(l, a, true) && OTHER.link(l, b, true) && OTHER.link(l, old, true)
                && OTHER.link(l, fresh, true), "setup");
        target(l);
        require(!GovernorInlets.link(founder, old, true) && !GovernorInlets.link(founder, old, false), "foreign");
    }

    private static GovernorSupply.Reading live(int mb) {
        return new GovernorSupply.Reading(GovernorSupply.Status.LIVE, mb);
    }

    private static void reports(ServerLevel l, int stage) {
        var mine = GovernorInlets.report(founder).orElseThrow();
        var other = OTHER.report(l).orElseThrow();
        var stale = new GovernorSupply.Reading(GovernorSupply.Status.STALE, 0);
        var left = switch (stage) {
            case 1 -> Map.of(a, live(375));
            case 2 -> Map.of(a, live(375), old, live(275));
            case 3 -> Map.of(a, live(375), old, live(275), fresh, live(425));
            default -> Map.of(a, live(375), old, stale);
        };
        var right = switch (stage) {
            case 1 -> Map.of(b, live(625), old, live(275), fresh, live(0));
            case 2 -> Map.of(b, live(625), fresh, live(0));
            case 3 -> Map.of(b, live(625));
            default -> Map.of(b, live(625), fresh, stale);
        };
        require(mine.tick() == l.getGameTime() && other.tick() == mine.tick()
                && mine.complete() == (stage < 4) && other.complete() == (stage < 4)
                && mine.stores().equals(left) && other.stores().equals(right)
                && mine.observedMb() == (stage == 2 ? 650 : stage == 3 ? 1075 : 375)
                && other.observedMb() == (stage == 1 ? 900 : 625), "coverage");
    }

    private static void denied(ServerLevel l, Office active) {
        target(l);
        require(!GovernorInlets.link(founder, old, false) && !GovernorInlets.link(founder, old, true), "public-edit");
        for (var office : List.of(active, OTHER))
            for (var pos : List.of(old, fresh))
                require(!office.link(l, pos, false) && !office.link(l, pos, true), "office-edit");
    }

    private static void check(ServerLevel l) throws IOException {
        var data = SettlementData.get(l.getServer()).orElseThrow();
        if (BOOT == 1) first(l, data);
        var home = data.settlement(HOME);
        var active = current(BOOT == 5 ? NEXT : FIRST);
        require(data.settlements().size() == 2 && home != null && home.owner().equals(founder.getUUID())
                && data.governors.office(home).citizen().equals(active.citizen())
                && !data.disputed(home) && !data.disputed(data.settlement(OTHER.site())), "current-owner");
        if (BOOT == 2 || BOOT == 3) {
            intact(l, BOOT - 1);
            reports(l, BOOT - 1);
        }
        if (BOOT == 2) {
            target(l);
            require(OTHER.link(l, old, false) && GovernorInlets.link(founder, old, true), "founder-link");
        } else if (BOOT == 3) {
            // Only the previously empty tank may be removed.
            require(l.setBlockAndUpdate(fresh, Blocks.AIR.defaultBlockState())
                    && OTHER.link(l, fresh, false), "retire-empty");
            seed(l, fresh, 425, 45);
            require(active.link(l, fresh, true), "setup-replacement");
        } else if (BOOT >= 4) {
            intact(l, BOOT);
            reports(l, BOOT);
            denied(l, active);
            if (BOOT == 4) {
                require(data.governors.dismiss(home, founder.getUUID()), "dismiss");
                target(l);
                require(GovernorInlets.report(founder).isEmpty()
                        && !GovernorInlets.link(founder, old, true)
                        && !GovernorInlets.link(founder, old, false), "vacancy");
                appoint(data, current(NEXT), l.getGameTime());
                denied(l, current(NEXT));
            }
            var prior = current(FIRST);
            require(prior.report(l).isEmpty() && !prior.link(l, old, false)
                    && !prior.link(l, old, true), "superseded");
        }
        reports(l, BOOT);
        require(l.getForcedChunks().isEmpty() && l.getServer().saveEverything(true, true, true)
                && l.getForcedChunks().isEmpty(), "checkpoint");
        intact(l, BOOT);
        reports(l, BOOT);
        if (BOOT >= 2) {
            var before = claims(BOOT - 1);
            var after = claims(BOOT);
            if (BOOT == 2 || BOOT == 3) {
                var changed = BOOT == 2 ? old : fresh;
                for (var pos : before.keySet())
                    require(pos.equals(changed) ? !before.get(pos).link().equals(after.get(pos).link())
                            : before.get(pos).equals(after.get(pos)), "unexpected-link-change");
            } else require(after.equals(claims(2)), "rewritten-claims");
        }
        String status = switch (BOOT) {
            case 1 -> "first=375+900";
            case 2 -> "public-link=650+625";
            case 3 -> "replacement=1075+625";
            case 4 -> "split=2 vacancy=denied successor=checked";
            default -> "reopened=2 live=375+625 excluded=275+425 energy=25+25+35+45 prior=denied";
        };
        LogUtils.getLogger().info("AF_SPLIT_OK boot={} founder=connected {}", BOOT, status);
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
        for (var pos : List.of(old, fresh, a, b)) {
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
