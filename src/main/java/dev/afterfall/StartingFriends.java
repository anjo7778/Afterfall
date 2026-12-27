package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Only the initial spawn event creates a ticket. A missing file or an empty roster never does. */
final class StartingFriends {
    static final String OWNER = "afterfall:best_friend_of";
    private static final String[] NAMES = {"Eli", "Nora", "Sam", "Jules", "Maya", "Theo", "Kim", "Riley"};
    private static final Map<MinecraftServer, Arrival> ARRIVALS = new WeakHashMap<>();

    private static final class Arrival {
        final StartingParty party = new StartingParty();
        UUID owner;
        BlockPos anchor;
    }

    private StartingFriends() {}

    static boolean enabled(MinecraftServer server) {
        return AfterfallConfig.ALPHA4_SETTLEMENTS.get() && server.isSingleplayer() && !server.isPublished();
    }

    static void newWorld(LevelEvent.CreateSpawnPosition event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && !event.getSettings().isInitialized() && enabled(level.getServer())) {
            ARRIVALS.putIfAbsent(level.getServer(), new Arrival());
        }
    }

    static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var server = player.serverLevel().getServer();
        var arrival = ARRIVALS.get(server);
        if (arrival == null) return;
        if (!enabled(server) || !server.isSingleplayerOwner(player.getGameProfile())
                || player.serverLevel() != server.overworld() || arrival.owner != null) {
            ARRIVALS.remove(server);
            return;
        }
        arrival.owner = player.getUUID();
        arrival.anchor = player.blockPosition().immutable();
        arrival.party.begin(arrival.owner, AfterfallConfig.STARTING_FRIENDS.get());
        options(player, arrival.party.choosing());
    }

    private static void options(ServerPlayer player, boolean now) {
        int choice = AfterfallConfig.STARTING_FRIENDS.get();
        var line = Component.literal(now ? "Choose your starting friends here within two minutes (suggested 1). "
                : "Friends in future new worlds (" + (choice < 0 ? "ask" : choice) + ") ");
        for (int i = 0; i <= StartingParty.LIMIT; i++) {
            var click = new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/afterfall friends " + i);
            line.append(Component.literal(" [" + i + "]").withStyle(s -> s.withColor(0x73DDCB)
                    .withUnderlined(true).withClickEvent(click)));
        }
        player.sendSystemMessage(line);
    }

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("friends").requires(source -> source.getEntity() instanceof ServerPlayer
                && enabled(source.getServer()));
        root.executes(c -> choose(c.getSource().getPlayerOrException(), null));
        for (int i = StartingParty.ASK; i <= StartingParty.LIMIT; i++) {
            int count = i;
            root.then(Commands.literal(count < 0 ? "ask" : Integer.toString(count))
                    .executes(c -> choose(c.getSource().getPlayerOrException(), count)));
        }
        return root;
    }

    private static int choose(ServerPlayer player, Integer count) {
        var server = player.serverLevel().getServer();
        if (!enabled(server) || !server.isSingleplayerOwner(player.getGameProfile())) return 0;
        var arrival = ARRIVALS.get(server);
        boolean here = arrival != null && player.getUUID().equals(arrival.owner) && arrival.party.choosing()
                && nearby(player, arrival.anchor);
        if (count == null) {
            options(player, here);
            for (var v : player.serverLevel().getEntitiesOfClass(Villager.class, player.getBoundingBox().inflate(24))) {
                var tag = v.getPersistentData();
                if (tag.hasUUID(OWNER) && tag.getUUID(OWNER).equals(player.getUUID()) && v.isAlive()) {
                    player.sendSystemMessage(Component.literal("Best friend nearby • ").append(v.getDisplayName()));
                }
            }
            return 1;
        }
        AfterfallConfig.STARTING_FRIENDS.set(count);
        AfterfallConfig.STARTING_FRIENDS.save();
        boolean accepted = here && arrival.party.choose(player.getUUID(), count);
        player.sendSystemMessage(Component.literal((accepted ? "Starting friends now and in future worlds • "
                : "Future new worlds only • ") + (count < 0 ? "ask on arrival" : count)));
        return 1;
    }

    private static boolean nearby(ServerPlayer player, BlockPos anchor) {
        return player.isAlive() && !player.isSpectator() && player.serverLevel().dimension() == Level.OVERWORLD
                && anchor.closerToCenterThan(player.position(), 8);
    }

    static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        var arrival = ARRIVALS.get(server);
        if (arrival == null || arrival.owner == null) return;
        var player = server.getPlayerList().getPlayer(arrival.owner);
        if (!enabled(server) || player == null || !nearby(player, arrival.anchor)) {
            ARRIVALS.remove(server);
            return;
        }
        boolean choosing = arrival.party.choosing();
        arrival.party.tick(player.getUUID(), true, friend -> spawn(player, arrival.anchor, friend));
        if (!arrival.party.active()) {
            ARRIVALS.remove(server);
            if (choosing || arrival.party.missing() > 0) {
                player.sendSystemMessage(Component.literal(choosing ? "Starting choice expired."
                        : "No safe arrival for " + arrival.party.missing() + " friend(s). No later respawn."));
            }
        }
    }

    private static boolean spawn(ServerPlayer player, BlockPos anchor, StartingParty.Friend friend) {
        var level = player.serverLevel();
        if (level.getEntity(friend.id()) != null) return true;
        var v = EntityType.VILLAGER.create(level);
        if (v == null) return false;
        v.setUUID(friend.id());
        v.setPersistenceRequired();
        int name = Math.floorMod(player.getUUID().hashCode() + friend.slot(), NAMES.length);
        v.setCustomName(Component.literal(NAMES[name]));
        v.getPersistentData().putUUID(OWNER, player.getUUID());
        for (int radius = 2; radius <= 4; radius++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
                    for (int dy : new int[]{0, 1, -1}) {
                        var pos = anchor.offset(x, dy, z);
                        if (!safe(level, player, v, pos)) continue;
                        if (!level.addFreshEntity(v)) return false;
                        player.sendSystemMessage(Component.literal("Your best friend ").append(v.getDisplayName())
                                .append(" is here and will follow you and fight zombies."));
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean safe(ServerLevel level, ServerPlayer player, Villager v, BlockPos pos) {
        if (!level.hasChunksAt(pos.offset(-1, -1, -1), pos.offset(1, 1, 1)) || !level.isPositionEntityTicking(pos)
                || !level.getWorldBorder().isWithinBounds(pos) || level.isOutsideBuildHeight(pos.above())
                || !level.isEmptyBlock(pos) || !level.isEmptyBlock(pos.above())
                || !pos.closerToCenterThan(player.position(), 7) || pos.closerToCenterThan(player.position(), 1.5)) return false;
        var floor = level.getBlockState(pos.below());
        if (!(floor.is(BlockTags.DIRT) || floor.is(BlockTags.SAND) || floor.is(BlockTags.BASE_STONE_OVERWORLD)
                || floor.is(Blocks.SNOW_BLOCK) || floor.is(Blocks.GRAVEL) || floor.is(Blocks.STONE)
                || floor.is(BlockTags.LOGS) || floor.is(BlockTags.LEAVES))
                || !floor.isFaceSturdy(level, pos.below(), Direction.UP)) return false;
        for (var cell : BlockPos.betweenClosed(pos.offset(-1, -1, -1), pos.offset(1, 1, 1))) {
            var state = level.getBlockState(cell);
            if (state.is(BlockTags.FIRE) || state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK)
                    || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.WITHER_ROSE)
                    || !state.getFluidState().isEmpty()) return false;
        }
        v.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player.getYRot(), 0);
        AABB box = v.getBoundingBox();
        return level.noCollision(v, box) && level.getEntities(v, box, e -> e.isAlive()).isEmpty()
                && level.getEntities(v, box.inflate(8), e -> e instanceof Enemy && e.isAlive()).isEmpty()
                && player.hasLineOfSight(v);
    }

    private static void end(PlayerEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            var server = player.serverLevel().getServer();
            var arrival = ARRIVALS.get(server);
            if (arrival != null && player.getUUID().equals(arrival.owner)) {
                arrival.party.stop();
                ARRIVALS.remove(server);
            }
        }
    }

    static void logout(PlayerEvent.PlayerLoggedOutEvent event) { end(event); }
    static void travel(PlayerEvent.PlayerChangedDimensionEvent event) { end(event); }
    static void respawn(PlayerEvent.PlayerRespawnEvent event) { end(event); }
}
