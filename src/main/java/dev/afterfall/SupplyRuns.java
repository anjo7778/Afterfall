package dev.afterfall;

import java.util.*;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import mod.pbj.item.GunItem;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.saveddata.SavedData;

import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import static net.minecraft.commands.Commands.*;

/** Per-dimension stock watches. Only the policy and storage identity survive
 * a restart. Sites and available carriers are rediscovered on each dispatch. */
public final class SupplyRuns extends SavedData {
    private static final String MARKER="afterfall:supply_base";
    private static final Factory<SupplyRuns> FACTORY=new Factory<>(SupplyRuns::new,SupplyRuns::load);
    final Map<BlockPos,Watch> bases=new LinkedHashMap<>();

    static SupplyRuns get(ServerLevel level){
        return level.getDataStorage().computeIfAbsent(FACTORY,"afterfall_supply_runs");
    }

    record Stock(int food,int meds,int ammo){
        boolean shortOf(Stock goal){
            return food<goal.food || meds<goal.meds || ammo<goal.ammo;
        }
        public String toString(){return food+" food, "+meds+" bandages, "+ammo+" rounds";}
    }
    static Stock stock(RandomizableContainerBlockEntity box){
        int food=0,meds=0,ammo=0;
        for(int i=0;i<box.getContainerSize();i++){
            var s=box.getItem(i);
            if(s.isEmpty())continue;
            if(s.is(Afterfall.BANDAGE.get()))meds+=s.getCount();
            else if(s.has(DataComponents.FOOD))food+=s.getCount();
            else if(s.getItem() instanceof mod.pbj.item.AmmoItem rounds && !rounds.getName().equals("ammocreative"))
                ammo+=s.getCount();
        }
        return new Stock(food,meds,ammo);
    }

    static final class Watch {
        final UUID id;
        Stock goal;
        final RunRoster crew=new RunRoster();
        boolean enabled;
        boolean matches(RandomizableContainerBlockEntity box){
            return box!=null && box.getPersistentData().hasUUID(MARKER)
                    && id.equals(box.getPersistentData().getUUID(MARKER));
        }
        long next;
        SquadLogistics trip;
        String status="Waiting for stock check";
        final Map<BlockPos,Long> retry=new HashMap<>();
        Watch(UUID id,Stock goal){this.id=id;this.goal=goal;}
        void report(String msg){
            if(!msg.equals(status) && Boolean.getBoolean("afterfall.rangeDebug"))System.out.println("[dispatch] "+msg);
            status=msg;
        }
    }

    boolean assignedElsewhere(BlockPos pos,UUID guard){
        return bases.entrySet().stream().anyMatch(e->!e.getKey().equals(pos) && e.getValue().crew.contains(guard));
    }

    Watch create(ServerLevel level,BlockPos base){
        var box=SquadLogistics.storage(level,base);
        if(box==null || bases.containsKey(base))return null;
        UUID id=UUID.randomUUID();
        box.getPersistentData().putUUID(MARKER,id);
        box.setChanged();
        var watch=new Watch(id,new Stock(6,3,0));
        bases.put(base.immutable(),watch);
        setDirty();
        return watch;
    }

    public static boolean stage(ServerLevel level,BlockPos pos,List<Villager> alpha,List<Villager> bravo,
                                int food,int meds,int ammo){
        var data=get(level);
        var crew=new RunRoster();
        for(var v:alpha)crew.move(v.getUUID(),"alpha");
        for(var v:bravo)crew.move(v.getUUID(),"bravo");
        if(!crew.valid() || crew.ordered().size()!=alpha.size()+bravo.size()
                || crew.ordered().stream().anyMatch(id->data.assignedElsewhere(pos,id)))return false;
        var w=data.create(level,pos);
        if(w==null)return false;
        w.crew.alpha.addAll(crew.alpha);
        w.crew.bravo.addAll(crew.bravo);
        return data.enable(level,pos,food,meds,ammo);
    }

    boolean enable(ServerLevel level,BlockPos base,int food,int meds,int ammo){
        var w=bases.get(base);
        if(w==null || !w.matches(SquadLogistics.storage(level,base)) || !w.crew.valid()
                || food<0 || meds<0 || ammo<0 || (food|meds|ammo)==0 || w.trip!=null && !w.trip.ended)return false;
        w.goal=new Stock(food,meds,ammo);
        w.enabled=true;
        w.next=0;
        setDirty();
        return true;
    }

    static void register(RegisterCommandsEvent event){
        var base=argument("base",BlockPosArgument.blockPos());
        base.then(literal("on").executes(c->configure(c,6,3,0))
                .then(argument("food",IntegerArgumentType.integer(0,1728))
                .then(argument("bandages",IntegerArgumentType.integer(0,1728))
                .then(argument("rounds",IntegerArgumentType.integer(0,1728))
                    .executes(c->configure(c,num(c,"food"),num(c,"bandages"),num(c,"rounds")))))));
        base.then(literal("status").executes(c->manage(c,false)));
        base.then(literal("off").executes(c->manage(c,true)));
        event.getDispatcher().register(literal("afterfall").then(literal("squad").requires(s->s.hasPermission(2))
                .then(literal("auto").then(base))));
    }

    private static int num(CommandContext<CommandSourceStack> c,String name){
        return IntegerArgumentType.getInteger(c,name);
    }
    private static int configure(CommandContext<CommandSourceStack> c,int food,int meds,int ammo){
        var source=c.getSource();
        var pos=BlockPosArgument.getBlockPos(c,"base");
        if(!get(source.getLevel()).enable(source.getLevel(),pos,food,meds,ammo)){
            source.sendFailure(Component.literal("Set up a valid squad roster at an idle base and use at least one positive minimum."));
            return 0;
        }
        source.sendSuccess(()->Component.literal("Automatic supply runs at "+pos.toShortString()+" for "
                +new Stock(food,meds,ammo)+" with your selected guards"),false);
        return 1;
    }
    private static int manage(CommandContext<CommandSourceStack> c,boolean off){
        var source=c.getSource();
        var pos=BlockPosArgument.getBlockPos(c,"base");
        var data=get(source.getLevel());
        var watch=data.bases.get(pos);
        if(watch==null){source.sendFailure(Component.literal("No supply watch at that base"));return 0;}
        if(off){
            data.bases.remove(pos);
            data.setDirty();
            source.sendSuccess(()->Component.literal("No further dispatches. An active run can finish."),false);
        }else{
            var box=SquadLogistics.storage(source.getLevel(),pos);
            source.sendSuccess(()->Component.literal((watch.enabled?watch.status:"Paused")+" | Stock "+(box==null?"unavailable":stock(box))
                    +" | Minimum "+watch.goal+" | Alpha "+watch.crew.alpha.size()+" / Bravo "+watch.crew.bravo.size()),false);
        }
        return 1;
    }

    // Do not let an idle patrol drift away from its post between runs.
    // Active orders, combat, sleep, trading and follow-up reloads take priority.
    static void standby(Villager v){
        if(v.tickCount%20!=0 || !BuildingSweep.mobile(v) || !(v.level() instanceof ServerLevel level))return;
        if(SurvivorLife.duty(v)!=SurvivorLife.Duty.Free)return;
        for(var e:get(level).bases.entrySet()){
            var w=e.getValue();
            var pos=e.getKey();
            if(!w.enabled || w.trip!=null || !w.crew.contains(v.getUUID()) || !w.matches(SquadLogistics.storage(level,pos)))continue;
            if(!pos.closerToCenterThan(v.position(),7) && pos.closerToCenterThan(v.position(),24)){
                for(var d:Direction.Plane.HORIZONTAL){
                    var p=pos.relative(d,3);
                    if(BuildingRoute.floor(level,p) && v.getNavigation().moveTo(p.getX()+.5,p.getY(),p.getZ()+.5,.62))break;
                }
            }
            return;
        }
    }

    static void tick(ServerTickEvent.Post event){
        if(event.getServer().getTickCount()%10!=0)return;
        for(var level:event.getServer().getAllLevels())get(level).update(level);
    }

    void update(ServerLevel level){
        long now=level.getGameTime();
        int scans=0;
        for(var entry:bases.entrySet()){
            var pos=entry.getKey();
            var w=entry.getValue();
            if(w.trip!=null){
                if(w.trip.review(level)){
                    w.enabled=false;w.report("Emergency return. Check survivors and approve again.");setDirty();
                }
                if(!w.trip.ended && w.trip.active(level))continue;
                if(!w.trip.success){
                    w.enabled=false;
                    w.report("Run interrupted. Regroup and approve the roster again.");
                    setDirty();
                }
                if(w.trip.success)w.report("Back at base. "+w.trip.delivered+" items delivered.");
                w.trip=null;
            }
            if(!w.enabled || now<w.next || !level.hasChunkAt(pos))continue;
            var box=SquadLogistics.storage(level,pos);
            if(!w.matches(box)){
                w.report("Storage unavailable or replaced");
                w.next=now+100;
                continue;
            }
            var have=stock(box);
            if(!have.shortOf(w.goal)){
                w.report("Stock sufficient. "+have);
                w.next=now+60;
                continue;
            }
            if(scans>=1)continue;
            scans++;
            w.next=now+200;
            if(!space(box)){w.report("No room for deliveries");continue;}
            var guards=available(level,pos,w);
            if(guards.isEmpty()){w.report("Waiting for the approved roster to be ready at base");continue;}
            dispatch(level,pos,w,guards,have);
        }
    }

    private static boolean space(RandomizableContainerBlockEntity box){
        for(int i=0;i<box.getContainerSize();i++){
            var stack=box.getItem(i);
            if(stack.isEmpty() || stack.getCount()<box.getMaxStackSize(stack))return true;
        }
        return false;
    }

    boolean sendOnce(ServerLevel level,BlockPos pos,Watch w){
        var box=SquadLogistics.storage(level,pos);
        if(w.trip!=null || !w.matches(box))return false;
        var guards=available(level,pos,w);
        if(guards.isEmpty())return false;
        if(!space(box))return false;
        dispatch(level,pos,w,guards,stock(box));
        if(w.trip==null)return false;
        w.enabled=false;
        setDirty();
        return true;
    }

    private void dispatch(ServerLevel level,BlockPos pos,Watch w,List<Villager> guards,Stock have){
        long now=level.getGameTime();
        w.retry.values().removeIf(time->time<=now);
        var sites=sites(level,pos,w);
        if(Boolean.getBoolean("afterfall.rangeDebug"))System.out.println("[sites] "+sites.size()+" buildings, "+guards.size()+" guards");
        boolean sent=false;
        for(var site:sites){
            var supplies=new SquadLogistics();
            if(!supplies.bind(level,site.entry,pos))continue;
            supplies.alphaSize=w.crew.alpha.size();
            int n=BuildingSweep.dispatch(level,guards,site.entry,site.plan,supplies,guards.size());
            if(n<3)continue;
            supplies.claims=site.caches;
            w.trip=supplies;
            w.next=now+20;
            for(var cache:site.caches)w.retry.put(cache,now+6000);
            w.report((have.shortOf(w.goal)?"Low stock. ":"Manual run. ")+have+" / sending "+n+" guards to "+site.entry.toShortString()
                    +" for "+site.plan.rooms()+" areas");
            sent=true;
            break;
        }
        if(!sent)w.report("Waiting for a reachable supply site and available team");
    }

    static List<Villager> available(ServerLevel level,BlockPos pos,Watch w){
        if(!w.crew.valid())return List.of();
        var result=new ArrayList<Villager>();
        for(var id:w.crew.ordered()){
            if(!(level.getEntity(id) instanceof Villager v) || !RunRoster.near(pos,v)
                    || !SquadTactics.guard(v) || !BuildingSweep.mobile(v) || BuildingSweep.busy(v)
                    || ArmedSurvivors.pose(v).loading() || v.getHealth()<=v.getMaxHealth()*.5f
                    || SurvivorLife.has(v,SurvivorLife.SICK|SurvivorLife.PANIC) || SquadSupport.pressure(level,v)>0 || !ready(v))return List.of();
            result.add(v);
        }
        return result;
    }

    static boolean ready(Villager v){
        var stack=ArmedSurvivors.weapon(v);
        var mode=GunItem.getFireModeInstance(stack);
        return stack.getItem() instanceof GunItem gun && (ArmedSurvivors.available(v,gun)>0
                || mode!=null && GunItem.getAmmo(stack,mode)>0);
    }

    record Site(BlockPos entry,RoomSearch plan,List<BlockPos> caches){}
    // Inspect loaded block entities, never roll loot or load terrain to find
    // a destination. A cache is a lead, not a promise about its contents.
    private List<Site> sites(ServerLevel level,BlockPos base,Watch watch){
        var candidates=new ArrayList<BlockPos>();
        for(int x=(base.getX()>>4)-3;x<=(base.getX()>>4)+3;x++)
            for(int z=(base.getZ()>>4)-3;z<=(base.getZ()>>4)+3;z++){
                var chunk=level.getChunkSource().getChunkNow(x,z);
                if(chunk==null)continue;
                for(var pos:chunk.getBlockEntities().keySet()){
                    if(pos.distSqr(base)>48*48 || watch.retry.containsKey(pos) || SquadSupport.cache(level,pos)==null)continue;
                    if(bases.values().stream().anyMatch(w->w.trip!=null && w.trip.claims.contains(pos)))continue;
                    candidates.add(pos);
                }
            }
        candidates.sort(Comparator.comparingDouble((BlockPos p)->p.distSqr(base)).thenComparing(BlockPos::compareTo));
        var result=new ArrayList<Site>();
        int attempts=0;
        for(var pos:candidates){
            if(result.stream().anyMatch(s->s.caches.contains(pos)))continue;
            if(++attempts>4)break;
            Site site=locate(level,base,pos,candidates);
            if(site==null){watch.retry.put(pos,level.getGameTime()+600);continue;}
            result.add(site);
            if(result.size()>=2)break;
        }
        return result;
    }

    private static Site locate(ServerLevel level,BlockPos base,BlockPos pos,List<BlockPos> candidates){
        for(int dy=0;dy<=1;dy++)for(var d:Direction.Plane.HORIZONTAL){
            var floor=pos.relative(d).below(dy);
            if(!BuildingRoute.floor(level,floor))continue;
            var plan=RoomSearch.map(level,floor);
            if(plan==null)continue;
            var route=BuildingRoute.find(level,base,floor);
            if(route.isEmpty())continue;
            for(var cell:route){
                if(!plan.contains(cell) || BuildingRoute.narrow(level,cell))continue;
                var caches=candidates.stream().filter(p->adjacent(plan,p)).toList();
                return new Site(cell,plan,caches);
            }
        }
        return null;
    }
    private static boolean adjacent(RoomSearch plan,BlockPos pos){
        for(var d:Direction.Plane.HORIZONTAL)
            if(plan.contains(pos.relative(d)) || plan.contains(pos.relative(d).below()))return true;
        return false;
    }

    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider provider){
        var list=new ListTag();
        bases.forEach((pos,w)->{
            var t=new CompoundTag();
            t.putLong("base",pos.asLong());t.putUUID("id",w.id);
            t.putInt("food",w.goal.food);t.putInt("meds",w.goal.meds);t.putInt("ammo",w.goal.ammo);
            t.putBoolean("enabled",w.enabled);w.crew.save(t);
            list.add(t);
        });
        tag.put("watches",list);
        return tag;
    }
    static SupplyRuns load(CompoundTag tag,HolderLookup.Provider provider){
        var data=new SupplyRuns();
        for(var t:tag.getList("watches",Tag.TAG_COMPOUND)){
            var b=(CompoundTag)t;
            if(!b.hasUUID("id"))continue;
            var w=new Watch(b.getUUID("id"),new Stock(b.getInt("food"),b.getInt("meds"),b.getInt("ammo")));
            w.crew.load(b);
            w.enabled=b.getBoolean("enabled") && w.crew.valid();
            data.bases.put(BlockPos.of(b.getLong("base")),w);
        }
        return data;
    }
}
