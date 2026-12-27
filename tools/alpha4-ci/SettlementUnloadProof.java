package dev.afterfall;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Hosted GameTest only. Neither presence flags nor work intervals are injected. */
@GameTestHolder(Afterfall.MOD_ID)
public final class SettlementUnloadProof {
    private static final BlockPos BASE = new BlockPos(32008, 190, 32008);
    private static final ChunkPos REGION = new ChunkPos(BASE);
    private static final Construction.Order WALL = new Construction.Order(new UUID(751, 1),
            Construction.Plan.BARRICADE_V1, BASE.getX(), BASE.getY(), BASE.getZ() + 3);

    @GameTest(template = "empty", timeoutTicks = 2700)
    @PrefixGameTestTemplate(false)
    public static void remoteCitizens(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "GameTest server only");
        helper.runAfterDelay(70, () -> new Trial(helper).start());
    }

    private static final class Trial {
        final GameTestHelper h;
        final ServerLevel level;
        final boolean original = AfterfallConfig.ALPHA4_SETTLEMENTS.get();
        final Villager[] people = new Villager[2];
        SettlementData data;
        UUID home;
        boolean ticket;
        int stage;
        long start, absentAt;

        Trial(GameTestHelper helper) {
            h = helper;
            level = h.getLevel();
        }

        void start() {
            var server = level.getServer();
            h.assertTrue(!server.isSingleplayer() && !level.hasChunkAt(BASE), "fresh test region required");
            // Select the ordinary private-world tick path without connecting a player.
            server.setSingleplayerProfile(new GameProfile(new UUID(751, 2), "TestFounder"));
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
            start = level.getGameTime();
            poll();
        }

        void force(boolean value) {
            h.assertTrue(level.setChunkForced(REGION.x, REGION.z, value), "fixture ticket");
            ticket = value;
        }

        void cleanup() {
            if (ticket) level.setChunkForced(REGION.x, REGION.z, false);
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(original);
            level.getServer().setSingleplayerProfile(null);
        }

        void poll() {
            try {
                h.assertTrue(level.getGameTime() - start < 2400, "unload timeout stage " + stage);
                if (stage == 0) {
                    h.assertTrue(CampExpansion.enabled(level), "private simulation inactive");
                    data = SettlementData.get(level.getServer()).orElseThrow();
                    h.assertTrue(data.survivors().isEmpty(), "unexpected residents");
                    force(true);
                    stage = 1;
                } else if (stage == 1 && ready()) {
                    setup();
                    verify(1);
                    force(false);
                    stage = 2;
                } else if ((stage == 2 || stage == 5) && absent()) {
                    for (var v : people) {
                        h.assertTrue(v.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK, "wrong removal");
                        h.assertTrue(data.ration(v.getUUID()).unloaded(), "missing production leave event");
                    }
                    if (stage == 2) {
                        verify(1);
                        h.assertTrue(data.depot(site()).prepared() == 0, "work predates absence");
                        absentAt = level.getGameTime();
                        stage = 3;
                    } else {
                        verify(3);
                        force(true);
                        stage = 6;
                    }
                } else if (stage == 3) {
                    h.assertTrue(absent(), "chunk or worker returned during distant work");
                    verify(1);
                    if (data.depot(site()).prepared() == 2) {
                        h.assertTrue(level.getGameTime() - absentAt >= Ration.INTERVAL, "early preparation");
                        h.assertTrue(data.ration(people[0].getUUID()).lastTick() > absentAt, "no away tick");
                        force(true);
                        stage = 4;
                    }
                } else if ((stage == 4 || stage == 6) && ready() && returned()) {
                    verify(stage == 4 ? 1 : 3);
                    if (stage == 4) {
                        h.assertTrue(data.depot(site()).prepared() == 2, "lost prepared stock");
                        place(1);
                        verify(2);
                        place(2);
                        verify(3);
                        force(false);
                        stage = 5;
                    } else {
                        Files.createFile(Path.of(System.getenv("A4_UNLOAD_DIR")).resolve("returned"));
                        cleanup();
                        h.succeed();
                        return;
                    }
                }
                h.runAfterDelay(2, this::poll);
            } catch (IOException | RuntimeException | AssertionError failure) {
                cleanup();
                h.fail("NPC unload stage " + stage + " " + failure);
            }
        }

        boolean ready() {
            return level.hasChunkAt(BASE) && level.areEntitiesLoaded(REGION.toLong())
                    && level.isPositionEntityTicking(BASE);
        }

        boolean absent() {
            return !level.hasChunkAt(BASE) && !level.areEntitiesLoaded(REGION.toLong())
                    && level.getEntity(people[0].getUUID()) == null && level.getEntity(people[1].getUUID()) == null;
        }

        SettlementRoster.Settlement site() { return data.settlement(home); }

        void setup() {
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++)
                level.setBlockAndUpdate(BASE.offset(x,-1,z), Blocks.GLASS.defaultBlockState());
            long now = level.getGameTime();
            for (int i = 0; i < people.length; i++) {
                var v = EntityType.VILLAGER.create(level);
                // Hold position so the check measures persistence rather than pathfinding.
                v.setNoAi(true);
                v.setPersistenceRequired();
                v.setInvulnerable(true);
                v.setPos(BASE.getX()+0.5+i*2, BASE.getY(), BASE.getZ()+0.5);
                v.getPersistentData().putInt("proof", i+1);
                h.assertTrue(level.addFreshEntity(v), "spawn");
                people[i] = v;
            }
            UUID founder = people[0].getUUID(), other = people[1].getUUID();
            h.assertTrue(data.foundIndependent(founder, BASE.getX(), BASE.getZ(), now), "found");
            home = data.memberHome(founder).id();
            h.assertTrue(data.register(other, SettlementRoster.Role.CIVILIAN, new SettlementRoster.Skills(2,1,1),
                    new SettlementRoster.Needs(0,0,0), SettlementRoster.Personality.BOLD)
                    && data.recruit(other,home), "join");
            data.enroll(other,now);
            data.camps.put(site(),new CampStock(8,5,0,0,false,0,now+24000,0).observe(2,0,now));
            h.assertTrue(data.expand(site(),WALL,BASE.getY(),now), "reserve");
            var depot = data.depot(site());
            h.assertTrue(data.update(site(),depot,depot.pickup(Construction.Material.COBBLESTONE)), "pickup");
            place(0);
        }

        void place(int i) {
            var before = site();
            var trip = data.depot(before);
            var cell = WALL.plan().cells.get(i);
            var pos = ConstructionCommands.position(WALL,cell);
            h.assertTrue(level.isEmptyBlock(pos) && data.deliver(before,trip,
                    () -> CampExpansion.place(level,people[0],pos,cell)), "place " + i);
            h.assertTrue(!data.deliver(before,trip,() -> { throw new AssertionError("double placement"); }), "repeat");
        }

        boolean returned() {
            var fresh = new Villager[2];
            for (int i=0; i<2; i++) {
                UUID id = people[i].getUUID();
                if (!(level.getEntity(id) instanceof Villager v) || data.ration(id).unloaded()) return false;
                h.assertTrue(v != people[i] && v.isAlive() && v.getPersistentData().getInt("proof") == i+1,
                        "missing native reload");
                fresh[i] = v;
            }
            System.arraycopy(fresh,0,people,0,2);
            return true;
        }

        void verify(int done) {
            h.assertTrue(data.settlements().size() == 1 && data.survivors().size() == 2, "census");
            for (var person : people) h.assertTrue(data.memberHome(person.getUUID()) == site(), "membership");
            var stock = data.camps.get(site());
            h.assertTrue(stock.stone() == 2 && stock.built() == (done == 3 ? 1 : 0), "camp charge");
            if (done == 3) h.assertTrue(site().queue().isEmpty() && data.depot(site()) == null, "spent depot");
            else h.assertTrue(site().queue().size() == 1 && Construction.completed(site()) == done
                    && data.depot(site()).stone() == 3-done, "progress");
            if (!ticket) return;
            h.assertTrue(level.getEntitiesOfClass(Villager.class,new AABB(BASE).inflate(5)).size() == 2, "duplicates");
            for (int i=0; i<3; i++) {
                var state = level.getBlockState(ConstructionCommands.position(WALL,WALL.plan().cells.get(i)));
                h.assertTrue(i < done ? state.is(Blocks.COBBLESTONE) : state.isAir(), "terrain " + i);
            }
        }
    }
}
