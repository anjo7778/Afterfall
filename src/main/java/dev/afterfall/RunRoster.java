package dev.afterfall;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import static net.minecraft.commands.Commands.*;

/** The first UUID on each list leads. Moving a guard changes the draft and
 * disarms the stock watch until the player approves the new composition. */
final class RunRoster {
    final List<UUID> alpha=new ArrayList<>(),bravo=new ArrayList<>();

    boolean contains(UUID id){return alpha.contains(id) || bravo.contains(id);}
    boolean valid(){
        return alpha.size()>=3 && (bravo.isEmpty() || bravo.size()>=3)
                && alpha.size()+bravo.size()<=12;
    }
    List<UUID> ordered(){
        var list=new ArrayList<>(alpha);
        list.addAll(bravo);
        return list;
    }
    boolean move(UUID id,String action){
        if(action.equals("lead")){
            if(!contains(id))return false;
            var team=alpha.contains(id)?alpha:bravo;
            team.remove(id);team.addFirst(id);return true;
        }
        if(!contains(id) && alpha.size()+bravo.size()>=12)return false;
        alpha.remove(id);bravo.remove(id);
        if(action.equals("alpha"))alpha.add(id);
        if(action.equals("bravo"))bravo.add(id);
        return true;
    }
    void save(CompoundTag t){
        for(var name:List.of("alpha","bravo")){
            var list=new ListTag();
            for(var id:name.equals("alpha")?alpha:bravo)list.add(NbtUtils.createUUID(id));
            t.put(name,list);
        }
    }
    void load(CompoundTag t){
        for(var name:List.of("alpha","bravo"))for(var item:t.getList(name,Tag.TAG_INT_ARRAY))
            move(NbtUtils.loadUUID(item),name);
    }

    static void register(RegisterCommandsEvent event){
        var pos=argument("base",BlockPosArgument.blockPos()).executes(c->
                menu(c.getSource(),BlockPosArgument.getBlockPos(c,"base"),"view",null));
        for(var action:List.of("alpha","bravo","lead","reserve"))
            pos.then(literal(action).then(argument("guard",UuidArgument.uuid()).executes(c->
                    menu(c.getSource(),BlockPosArgument.getBlockPos(c,"base"),action,UuidArgument.getUuid(c,"guard")))));
        for(var action:List.of("approve","pause"))
            pos.then(literal(action).executes(c->menu(c.getSource(),BlockPosArgument.getBlockPos(c,"base"),action,null)));
        event.getDispatcher().register(literal("afterfall").then(literal("squad").requires(s->s.hasPermission(2))
                .then(literal("roster").then(pos))));
    }

    private static MutableComponent button(String text,String command,ChatFormatting color){
        return Component.literal(" ["+text+"]").withStyle(s->s.withColor(color)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,command)));
    }

    static int menu(CommandSourceStack source,BlockPos pos,String action,UUID id){
        var level=source.getLevel();
        var data=SupplyRuns.get(level);
        var w=data.bases.get(pos);
        if(w==null && action.equals("view"))w=data.create(level,pos);
        if(w==null || !w.matches(SquadLogistics.storage(level,pos))){
            source.sendFailure(Component.literal("Choose an unlocked single chest or barrel. Remove a stale watch with auto off."));
            return 0;
        }
        if(action.equals("pause")){
            w.enabled=false;
            data.setDirty();
        }else if(!action.equals("view")){
            if(w.trip!=null && !w.trip.ended){
                source.sendFailure(Component.literal("Wait for the current run to finish before changing the roster."));
                return 0;
            }
            if(action.equals("approve")){
                if(!w.crew.valid()){
                    source.sendFailure(Component.literal("Choose at least three for Alpha and either zero or at least three for Bravo. Maximum 12 total."));
                    return 0;
                }
                w.enabled=true;w.next=0;
            }else{
                if(!action.equals("reserve") && (!(level.getEntity(id) instanceof Villager v)
                        || !SquadTactics.guard(v) || !near(pos,v) || BuildingSweep.busy(v)
                        || data.assignedElsewhere(pos,id))){
                    source.sendFailure(Component.literal("Guard must be nearby, armed and free of other orders."));
                    return 0;
                }
                if(!w.crew.move(id,action)){
                    source.sendFailure(Component.literal("Choose a team first or make space on the roster."));
                    return 0;
                }
                w.enabled=false;
            }
            data.setDirty();
        }
        String cmd="/afterfall squad roster "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" ";
        source.sendSystemMessage(Component.literal("Supply squad  •  "+(w.enabled?"approved":"paused")+"  •  "+w.goal)
                .withStyle(ChatFormatting.GOLD));
        var ids=w.crew.ordered();
        for(var v:level.getEntitiesOfClass(Villager.class,new AABB(pos).inflate(16,5,16),SquadTactics::guard))
            if(!ids.contains(v.getUUID()) && !data.assignedElsewhere(pos,v.getUUID()))ids.add(v.getUUID());
        for(var key:ids){
            boolean assigned=w.crew.contains(key);
            var team=w.crew.alpha.contains(key)?w.crew.alpha:w.crew.bravo;
            String role=!assigned?"Reserve":(team==w.crew.alpha?"Alpha":"Bravo")+(team.getFirst().equals(key)?" ★":"");
            String label=level.getEntity(key) instanceof Villager v && SquadTactics.guard(v)?SquadSupport.name(v)
                    +" / "+((mod.pbj.item.GunItem)ArmedSurvivors.weapon(v).getItem()).getName():"Away "+key.toString().substring(0,8);
            var row=Component.literal(role+"  "+label)
                    .append(button("A",cmd+"alpha "+key,ChatFormatting.AQUA))
                    .append(button("B",cmd+"bravo "+key,ChatFormatting.GOLD));
            if(assigned)row.append(button("Lead",cmd+"lead "+key,ChatFormatting.GREEN))
                    .append(button("Reserve",cmd+"reserve "+key,ChatFormatting.GRAY));
            source.sendSystemMessage(row);
        }
        source.sendSystemMessage(Component.literal("A = Alpha   B = Bravo   ★ = lead")
                .append(button("Approve",cmd+"approve",ChatFormatting.GREEN))
                .append(button("Pause",cmd+"pause",ChatFormatting.YELLOW)));
        return 1;
    }

    static boolean near(BlockPos base,Villager v){
        return new AABB(base).inflate(16,5,16).contains(v.position());
    }
}
