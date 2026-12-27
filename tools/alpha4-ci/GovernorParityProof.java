package dev.afterfall;

import com.google.gson.*;
import com.mojang.authlib.GameProfile;
import dev.afterfall.GovernorAnnex.*;
import dev.afterfall.GovernorReports.*;
import dev.afterfall.GovernorSurvey.Box;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class GovernorParityProof {
    private static final UUID HOME=new UUID(841,1), FOUNDER=new UUID(841,2), CITIZEN=new UUID(841,3);
    private static final BlockPos ORIGIN=new BlockPos(-200,180,-300), ANCHOR=new BlockPos(45,0,45);
    private static final Frame FRAME=new Frame(HOME,FOUNDER,"afterfall:negative_citadel",ORIGIN,ANCHOR,new Box(0,0,89,89));
    private static CompoundTag snapshot(SettlementData d) { return d.save(new CompoundTag(),null); }

    private static Box area(JsonElement raw) {
        int[] a=new Gson().fromJson(raw,int[].class);
        return a.length==6?new Box(a[0],a[2],a[3],a[5]):new Box(a[0],a[1],a[2],a[3]);
    }

    private static Survey read(JsonObject fixture,JsonObject c) {
        var district=fixture.getAsJsonObject("district");
        var roads=new ArrayList<Road>();
        for (var item:district.getAsJsonArray("roads")) {
            var r=item.getAsJsonObject();
            roads.add(new Road(r.get("id").getAsString(),area(r.get("box"))));
        }
        var occupied=new ArrayList<Box>();
        for (var item:district.getAsJsonArray("existing")) occupied.add(area(item.getAsJsonObject().get("box")));
        var hazards=new ArrayList<Box>();
        for (var group:c.getAsJsonArray("hazards"))
            for (var item:fixture.getAsJsonObject("hazards").getAsJsonArray(group.getAsString()))
                hazards.add(area(item.getAsJsonObject().get("area")));
        var declined=new ArrayList<Refusal>();
        for (var item:c.getAsJsonArray("declined")) {
            var r=item.getAsJsonObject();
            declined.add(new Refusal(r.get("home").getAsString(),r.get("need").getAsString(),area(r.get("area"))));
        }
        var pending=new HashMap<String,Box>();
        for (var item:c.getAsJsonArray("saved")) {
            var r=item.getAsJsonObject();
            if (!"propose".equals(r.get("do").getAsString())) throw new IllegalArgumentException("unexpected action");
            pending.put(r.get("id").getAsString(),area(r.get("area")));
        }
        var flags=c.getAsJsonObject("survey");
        return new Survey(district.get("id").getAsString(),area(district.get("bounds")),area(district.get("home")),
                district.get("road_width").getAsInt(),roads,occupied,hazards,declined,pending,
                Arrays.asList(new Gson().fromJson(c.get("needs"),Need[].class)),
                flags.get("complete").getAsBoolean(),flags.get("current").getAsBoolean());
    }

    // Convert native world positions back to the example's floor-relative Y only.
    private static JsonElement render(List<Answer> answers) {
        var rows=new JsonArray();
        for (var a:answers) {
            var n=a.need();
            var options=new JsonArray();
            a.proposal().ifPresent(p->{
                var b=p.lot();
                var w=p.world();
                var send=Map.of("do","propose","id",n.id()+"_plot","link","road","by","governor",
                        "area",List.of(b.left(),b.north(),b.right(),b.south()));
                var then=Map.of("do","place","id",n.id(),"blueprint",n.blueprint(),"revision",n.revision(),
                        "skip",List.of("ambulance_bay"),"at",List.of(w.getX(),w.getY()-180,w.getZ()),
                        "rotation",p.rotation(),"paths",Map.of("main_entrance",p.road()));
                options.add(new Gson().toJsonTree(Map.of("kind","propose_annex","warnings",p.warnings(),
                        "send",List.of(send),"then",then)));
            });
            rows.add(new Gson().toJsonTree(Map.of("need",n.id(),"result",a.result(),"options",options)));
        }
        return rows;
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template="empty",timeoutTicks=1500)
    public static void parity(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"hosted only");
        h.runAfterDelay(90,()->{
            var tickets=new ArrayList<ChunkPos>();
            var b=FRAME.scope("bounds").world(FRAME.bounds());
            for (int x=b.left()>>4;x<=b.right()>>4;x++) for (int z=b.north()>>4;z<=b.south()>>4;z++)
                if (h.getLevel().setChunkForced(x,z,true)) tickets.add(new ChunkPos(x,z));
            ready(h,b,tickets,0);
        });
    }

    private static void ready(GameTestHelper h,Box b,List<ChunkPos> tickets,int n) {
        if (!GovernorSurvey.complete(h.getLevel(),b,180,3) && n<600) {
            h.runAfterDelay(2,()->ready(h,b,tickets,n+1));
            return;
        }
        try {
            h.assertTrue(n<600,"district unavailable");
            var root=Path.of(System.getenv("A4_SURVEY_DIR"));
            var fixture=JsonParser.parseString(Files.readString(root.resolve("one_lot.json"))).getAsJsonObject();
            compare(h,fixture);
            Files.createFile(root.resolve("parity"));
        } catch (IOException e) { throw new IllegalStateException(e); }
        finally { for (var pos:tickets) h.getLevel().setChunkForced(pos.x,pos.z,false); }
        h.succeed();
    }

    private static void compare(GameTestHelper h,JsonObject fixture) {
        var l=h.getLevel();
        var p=new Player(l,ORIGIN,0,new GameProfile(FOUNDER,"Parity")) {
            public boolean isCreative(){return false;}
            public boolean isSpectator(){return false;}
        };
        p.getAbilities().mayBuild=true;
        var d=new SettlementData();
        var a=FRAME.world(ANCHOR);
        h.assertTrue(d.found(HOME,SettlementRoster.Owner.PLAYER,FOUNDER,a.getX(),a.getZ(),Optional.empty()),"home");
        var site=d.settlement(HOME);
        h.assertTrue(d.register(CITIZEN,SettlementRoster.Role.CIVILIAN,new SettlementRoster.Skills(3,2,1),
                new SettlementRoster.Needs(0,0,0),SettlementRoster.Personality.BOLD)
                && d.recruit(CITIZEN,HOME) && d.governors.appoint(site,FOUNDER,CITIZEN,0),"office");
        Request previous=null;
        int seq=0,withheld=0;
        for (var raw:fixture.getAsJsonArray("cases")) {
            var c=raw.getAsJsonObject();
            String name=c.get("name").getAsString();
            var before=snapshot(d);
            var survey=read(fixture,c);
            var t=d.reports.observe(l,site,p,FRAME,survey);
            if (c.get("expect").isJsonNull()) {
                h.assertTrue(t==null && before.equals(snapshot(d)) && d.reports.advise(l,site,p,previous).isEmpty(),name+" must not issue");
                withheld++;
                continue;
            }
            h.assertTrue(t!=null && t.sequence()==++seq,name+" sequence");
            var issued=snapshot(d);
            var forged=new Request(FRAME,t.need(),seq+1,t.requestId(),t.tick());
            h.assertTrue(d.reports.advise(l,site,p,forged).isEmpty()
                    && d.reports.advise(l,site,p,previous).isEmpty(),name+" authority");
            var answer=d.reports.advise(l,site,p,t).orElseThrow();
            var actual=render(answer);
            h.assertTrue(actual.equals(c.get("expect")),name+" mismatch "+actual);
            h.assertTrue(answer.equals(d.reports.advise(l,site,p,t).orElseThrow())
                    && issued.equals(snapshot(d)) && d.reports.published(t)==null && site.queue().isEmpty()
                    && d.depot(site)==null,name+" repeated survey mutated home");
            previous=t;
        }
        h.assertTrue(seq==7 && withheld==2,"missing cases");
        var restored=SettlementData.load(snapshot(d),null);
        var home=restored.settlement(HOME);
        h.assertTrue(restored.reports.advise(l,home,p,previous).isEmpty(),"ticket survived reload");
        var fresh=restored.reports.observe(l,home,p,FRAME,read(fixture,fixture.getAsJsonArray("cases").get(0).getAsJsonObject()));
        h.assertTrue(fresh!=null && fresh.sequence()==8,"server sequence lost");
    }
}
