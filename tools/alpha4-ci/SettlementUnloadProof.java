package dev.afterfall;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.Optional;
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
    private static final BlockPos TOWN=BASE.east(512);
    private static final ChunkPos OTHER=new ChunkPos(TOWN);
    private static final UUID OWNER=new UUID(751,2), PLAYER_HOME=new UUID(751,3);
    private static final Construction.Order TOWN_WALL=new Construction.Order(new UUID(751,4),
            Construction.Plan.BARRICADE_V1,TOWN.getX(),TOWN.getY(),TOWN.getZ()+3);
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
        final Villager[] people = new Villager[4];
        SettlementData data;
        UUID home;
        boolean ticket;
        int stage;
        long start, absentAt, directAt=-1;

        Trial(GameTestHelper helper) {
            h = helper;
            level = h.getLevel();
        }

        void start() {
            var server = level.getServer();
            h.assertTrue(!server.isSingleplayer() && !level.hasChunkAt(BASE), "fresh test region required");
            // Select the ordinary private-world tick path without connecting a player.
            server.setSingleplayerProfile(new GameProfile(OWNER, "TestFounder"));
            AfterfallConfig.ALPHA4_SETTLEMENTS.set(true);
            start = level.getGameTime();
            poll();
        }

        void force(boolean value) {
            h.assertTrue(level.setChunkForced(REGION.x, REGION.z, value), "fixture ticket");
            h.assertTrue(level.setChunkForced(OTHER.x,OTHER.z,value),"town ticket");
            ticket = value;
        }

        void cleanup() {
            if (ticket) level.setChunkForced(REGION.x, REGION.z, false);
            if (ticket) level.setChunkForced(OTHER.x,OTHER.z,false);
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
                        if (directAt<0) takeover();
                        var worker=data.ration(people[3].getUUID());
                        long ticks=worker.lastTick()-directAt;
                        int count=data.depot(owned()).prepared();
                        h.assertTrue(count==Math.min(2,ticks/Ration.INTERVAL),"early or missed preparation");
                        if (count==2) {
                            force(true);
                            stage=4;
                        }
                    }
                } else if ((stage == 4 || stage == 6) && ready() && returned()) {
                    verify(stage == 4 ? 1 : 3);
                    if (stage == 4) {
                        h.assertTrue(data.depot(site()).prepared() == 2, "lost prepared stock");
                        h.assertTrue(data.depot(owned()).prepared()==2,"town preparation lost");
                        placeOwned(1);
                        place(1);
                        verify(2);
                        placeOwned(2);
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
                    && level.isPositionEntityTicking(BASE) && level.hasChunkAt(TOWN)
                    && level.areEntitiesLoaded(OTHER.toLong()) && level.isPositionEntityTicking(TOWN);
        }

        boolean absent() {
            return !level.hasChunkAt(BASE) && !level.areEntitiesLoaded(REGION.toLong())
                    && !level.hasChunkAt(TOWN) && !level.areEntitiesLoaded(OTHER.toLong())
                    && java.util.Arrays.stream(people).allMatch(v->level.getEntity(v.getUUID())==null);
        }

        SettlementRoster.Settlement site() { return data.settlement(home); }

        void setup() {
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++)
                for (var center:java.util.List.of(BASE,TOWN))
                    level.setBlockAndUpdate(center.offset(x,-1,z), Blocks.GLASS.defaultBlockState());
            long now = level.getGameTime();
            for (int i = 0; i < people.length; i++) {
                var v = EntityType.VILLAGER.create(level);
                // Hold position so the check measures persistence rather than pathfinding.
                v.setNoAi(true);
                v.setPersistenceRequired();
                v.setInvulnerable(true);
                var center=i<2?BASE:TOWN;
                v.setPos(center.getX()+0.5+(i%2)*2,center.getY(),center.getZ()+0.5);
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
            setupFounder(now);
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
            var fresh = new Villager[4];
            for (int i=0; i<people.length; i++) {
                UUID id = people[i].getUUID();
                if (!(level.getEntity(id) instanceof Villager v) || data.ration(id).unloaded()) return false;
                h.assertTrue(v != people[i] && v.isAlive() && v.getPersistentData().getInt("proof") == i+1,
                        "missing native reload");
                fresh[i] = v;
            }
            System.arraycopy(fresh,0,people,0,people.length);
            return true;
        }

        SettlementRoster.Settlement owned() { return data.settlement(PLAYER_HOME); }

        void setupFounder(long now) {
            UUID governor=people[2].getUUID(), worker=people[3].getUUID();
            h.assertTrue(data.found(PLAYER_HOME,SettlementRoster.Owner.PLAYER,OWNER,
                    TOWN.getX(),TOWN.getZ(),Optional.empty()),"player home");
            for (int i=2;i<=3;i++) {
                var id=people[i].getUUID();
                h.assertTrue(data.register(id,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(i,1,1),
                        new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                        && data.recruit(id,PLAYER_HOME) && data.supply(OWNER,id,now),"founder membership");
            }
            var stock=new Depot(TOWN.getX(),TOWN.getY(),TOWN.getZ(),3,0,0,Optional.empty(),false);
            var first=stock.assign(Optional.of(worker)).pickup(Construction.Material.COBBLESTONE);
            h.assertTrue(data.enqueue(owned(),TOWN_WALL) && data.update(owned(),null,first),"town pickup");
            placeOwned(0);
            var rest=data.depot(owned());
            h.assertTrue(data.update(owned(),rest,rest.assign(Optional.empty()))
                    && data.governors.appoint(owned(),OWNER,governor,now)
                    && data.governors.setMode(owned(),OWNER,Governor.Mode.AUTO)
                    && data.governors.dispatch(owned(),id->true)
                    && data.depot(owned()).worker().orElseThrow().equals(worker),"approved assignment");
            h.assertTrue(data.governors.managed(owned()),"lost delegated order");
        }

        void placeOwned(int i) {
            var before=owned();
            var trip=data.depot(before);
            var cell=TOWN_WALL.plan().cells.get(i);
            var pos=ConstructionCommands.position(TOWN_WALL,cell);
            h.assertTrue(level.isEmptyBlock(pos) && data.deliver(before,trip,
                    ()->CampExpansion.place(level,people[3],pos,cell)),"fixture town placement "+i);
            h.assertTrue(!data.deliver(before,trip,()->{ throw new AssertionError("town replay"); }),"town duplicate");
        }

        void takeover() {
            var site=owned();
            var depot=data.depot(site);
            h.assertTrue(level.getPlayerByUUID(OWNER)==null && data.governors.managed(site)
                    && data.governors.office(site).mode()==Governor.Mode.AUTO
                    && data.governors.permitted(site,id->true) && !GovernorCommands.permitted(level,data,site)
                    && depot.prepared()==0 && depot.stone()==2,"absent founder gate");
            // Apply the native release and direct assignment mutations. No player command is simulated.
            var idle=depot.assign(Optional.empty());
            h.assertTrue(data.update(site,depot,idle)
                    && data.update(site,idle,idle.assign(Optional.of(people[3].getUUID())))
                    && !data.governors.managed(site) && data.governors.office(site).mode()==Governor.Mode.PAUSED,
                    "manual takeover");
            directAt=data.ration(people[3].getUUID()).lastTick();
        }

        void verifyOwned(int done) {
            var site=owned();
            var depot=data.depot(site);
            var office=data.governors.office(site);
            h.assertTrue(site.owner().equals(OWNER) && office.citizen().equals(people[2].getUUID())
                    && !data.disputed(site) && !data.disputed(site()),"ownership or dispute");
            if (directAt>=0) h.assertTrue(!data.governors.managed(site) && office.mode()==Governor.Mode.PAUSED,
                    "override lost");
            if (done==3) h.assertTrue(site.queue().isEmpty() && depot==null,"town spent depot");
            else h.assertTrue(site.queue().equals(java.util.List.of(TOWN_WALL)) && Construction.completed(site)==done
                    && depot.worker().orElseThrow().equals(people[3].getUUID())
                    && depot.stone()==3-done && depot.logs()==0 && depot.planks()==0
                    && depot.sponsor().isEmpty(),"town bill");
            if (!ticket) return;
            h.assertTrue(level.getEntitiesOfClass(Villager.class,new AABB(TOWN).inflate(5)).size()==2,"town duplicates");
            for (int i=0;i<3;i++) {
                var state=level.getBlockState(ConstructionCommands.position(TOWN_WALL,TOWN_WALL.plan().cells.get(i)));
                h.assertTrue(i<done ? state.is(Blocks.COBBLESTONE) : state.isAir(),"town terrain "+i);
            }
        }

        void verify(int done) {
            h.assertTrue(data.settlements().size()==2 && data.survivors().size()==4,"census");
            for (int i=0;i<people.length;i++)
                h.assertTrue(data.memberHome(people[i].getUUID())==(i<2?site():owned()),"membership");
            verifyOwned(done);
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
