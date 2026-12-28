package dev.afterfall;

import java.util.*;
import io.netty.buffer.ByteBuf;
import mod.pbj.item.GunItem;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import static net.minecraft.commands.Commands.*;

/** The screen receives a summary. Inventory contents, item instances and
 * dispatch authority never come from the client. */
public final class CommandBoard {
    private static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks(Afterfall.MOD_ID);
    private static final java.util.function.Supplier<Block> BOARD=BLOCKS.register("command_board",
            ()->new Block(BlockBehaviour.Properties.of().strength(2.5f).noOcclusion()
                    .sound(net.minecraft.world.level.block.SoundType.WOOD)));
    private static final String[] FIELDS={"food","meds","ammo"};
    private static final Set<String> ASSIGN=Set.of("alpha","bravo","lead","reserve");
    private static final Set<String> ISSUE=Set.of("weapon","rounds","bandage","storeRounds","storeAid");

    public record Action(BlockPos base,String op,String guard,int a,int b,int c) implements CustomPacketPayload {
        static final Type<Action> ID=new Type<>(ResourceLocation.fromNamespaceAndPath("afterfall","board_action"));
        static final StreamCodec<ByteBuf,Action> CODEC=StreamCodec.composite(
                BlockPos.STREAM_CODEC,Action::base,ByteBufCodecs.stringUtf8(16),Action::op,
                ByteBufCodecs.stringUtf8(36),Action::guard,ByteBufCodecs.VAR_INT,Action::a,
                ByteBufCodecs.VAR_INT,Action::b,ByteBufCodecs.VAR_INT,Action::c,Action::new);
        @Override public Type<Action> type(){return ID;}
    }
    public record View(CompoundTag tag) implements CustomPacketPayload {
        static final Type<View> ID=new Type<>(ResourceLocation.fromNamespaceAndPath("afterfall","board_view"));
        static final StreamCodec<ByteBuf,View> CODEC=ByteBufCodecs.COMPOUND_TAG.map(View::new,View::tag);
        @Override public Type<View> type(){return ID;}
    }
    static void register(IEventBus bus,DeferredRegister.Items items){
        BLOCKS.register(bus);
        items.registerSimpleBlockItem("command_board",BOARD);
        bus.addListener(RegisterPayloadHandlersEvent.class,e->{
            var reg=e.registrar("1");
            reg.playToServer(Action.ID,Action.CODEC,(msg,ctx)->handle((ServerPlayer)ctx.player(),msg));
            reg.playToClient(View.ID,View.CODEC,(msg,ctx)->dev.afterfall.client.BoardScreen.receive(msg.tag));
        });
        NeoForge.EVENT_BUS.addListener(CommandBoard::registerCommand);
        NeoForge.EVENT_BUS.addListener(CommandBoard::interact);
    }

    static void registerCommand(RegisterCommandsEvent event){
        event.getDispatcher().register(literal("afterfall").then(literal("squad").requires(s->s.hasPermission(2))
                .then(literal("board").then(argument("base",BlockPosArgument.blockPos()).executes(c->{
                    open(c.getSource().getPlayerOrException(),BlockPosArgument.getLoadedBlockPos(c,"base"));
                    return 1;
                })))));
    }
    static void interact(PlayerInteractEvent.RightClickBlock e){
        if(e.getHand()!=InteractionHand.MAIN_HAND || !e.getLevel().getBlockState(e.getPos()).is(BOARD.get())
                || e.getEntity().isShiftKeyDown())return;
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        if(!(e.getEntity() instanceof ServerPlayer p))return;
        var base=linked(p.serverLevel(),e.getPos());
        if(base==null)p.displayClientMessage(Component.literal("Place the board beside exactly one unlocked single chest or barrel."),true);
        else open(p,base);
    }
    static BlockPos linked(ServerLevel level,BlockPos board){
        BlockPos match=null;
        for(var d:Direction.values()){
            var pos=board.relative(d);
            if(SquadLogistics.storage(level,pos)==null)continue;
            if(match!=null)return null;
            match=pos;
        }
        return match;
    }
    private static void open(ServerPlayer p,BlockPos pos){
        handle(p,new Action(pos,"open","",0,0,0));
    }
    private static void handle(ServerPlayer p,Action msg){
        var level=p.serverLevel();
        var pos=msg.base;
        if(!p.hasPermissions(2) || !p.isAlive() || !pos.closerToCenterThan(p.position(),8)){
            p.displayClientMessage(Component.literal("Command requires level 2 and a base within 8 blocks."),true);
            return;
        }
        var data=SupplyRuns.get(level);
        var w=data.bases.get(pos);
        if(w==null && msg.op.equals("open"))w=data.create(level,pos);
        var box=SquadLogistics.storage(level,pos);
        if(w==null || !w.matches(box)){
            p.displayClientMessage(Component.literal("Base unavailable. Check storage or remove an old watch with auto off."),true);
            return;
        }
        boolean opening=msg.op.equals("open");
        String result="";
        if(!opening && !msg.op.equals("refresh")){
            if(p.isSpectator())result="Spectator view only";
            else if(ASSIGN.contains(msg.op)){
                UUID id;
                try{id=UUID.fromString(msg.guard);}catch(IllegalArgumentException bad){return;}
                int ok=RunRoster.menu(p.createCommandSourceStack().withSuppressedOutput(),pos,msg.op,id);
                result=ok==1?"Roster updated. Approve to resume.":"Cannot assign. Check orders and squad capacity.";
            }else result=apply(level,w,box,msg);
        }
        var tag=snapshot(level,pos,w,box);
        tag.putBoolean("open",opening);
        tag.putString("result",result);
        PacketDistributor.sendToPlayer(p,new View(tag));
    }
    static String apply(ServerLevel level,SupplyRuns.Watch w,RandomizableContainerBlockEntity box,Action msg){
        var data=SupplyRuns.get(level);
        if(!w.matches(box) || !box.getBlockPos().equals(msg.base))return "Base unavailable";
        if(msg.op.equals("pause")){
            w.enabled=false;data.setDirty();return "Automatic departures paused";
        }
        if(msg.op.equals("recall")){
            if(w.trip==null || !BuildingSweep.recall(level,w.trip))return "No outbound team";
            w.enabled=false;data.setDirty();return "Return ordered. Automatic runs paused.";
        }
        if(w.trip!=null)return "Wait for the team to return";
        if(msg.op.equals("approve")){
            if(msg.a>1728 || msg.b>1728 || msg.c>1728 || !data.enable(level,msg.base,msg.a,msg.b,msg.c))
                return "Choose 3+ per active team and a stock target";
            return "Roster approved. Watching stock.";
        }
        if(msg.op.equals("once")){
            if(SupplyRuns.available(level,msg.base,w).isEmpty())return "Check teams and guard readiness";
            return data.sendOnce(level,msg.base,w)?"Single run ordered. Auto paused.":"No reachable cache or storage space";
        }
        boolean order=Set.of("role","duty","bed","shift","examine").contains(msg.op);
        if(!ISSUE.contains(msg.op) && !order)return "Unknown order";
        UUID id;
        try{id=UUID.fromString(msg.guard);}catch(IllegalArgumentException bad){return "Select a guard";}
        if(!(level.getEntity(id) instanceof Villager v) || data.assignedElsewhere(msg.base,id)
                || !eligible(v) || !RunRoster.near(msg.base,v) || !BuildingSweep.mobile(v)
                || BuildingSweep.busy(v) || ArmedSurvivors.pose(v).loading() || SquadSupport.pressure(level,v)>0)
            return "Guard unavailable";
        if(order){
            if(msg.op.equals("examine")){
                var tag=SurvivorLife.data(v);
                tag.putBoolean("hidden",false);
                return tag.getInt("infection")>0?"Bite found. Infection confirmed.":"No bite found";
            }
            return Settlement.order(level,v,msg.base,w,msg.op);
        }
        if(msg.op.equals("weapon")){
            if(msg.a<0 || msg.a>=box.getContainerSize())return "Select a weapon";
            var replacement=box.getItem(msg.a);
            if(!(replacement.getItem() instanceof GunItem gun) || !ArmedSurvivors.supported(gun)
                    || replacement.getCount()!=1 || net.minecraft.world.item.Item.getId(gun)!=msg.b)return "Armory changed. Select again.";
            var old=ArmedSurvivors.weapon(v);
            var hand=old.getItem() instanceof GunItem && old==v.getMainHandItem()?InteractionHand.MAIN_HAND:InteractionHand.OFF_HAND;
            if(!v.getItemInHand(hand).isEmpty() && !(v.getItemInHand(hand).getItem() instanceof GunItem))return "Hand occupied";
            var previous=v.getItemInHand(hand);
            box.setItem(msg.a,previous);
            v.setItemInHand(hand,replacement);
            box.setChanged();
            return "Equipped "+gun.getName().toUpperCase(Locale.ROOT);
        }
        boolean aid=msg.op.equals("bandage") || msg.op.equals("storeAid");
        boolean back=msg.op.startsWith("store");
        var weapon=ArmedSurvivors.weapon(v).getItem();
        if(!aid && !back && !(weapon instanceof GunItem))return "Equip a weapon first";
        Container from=back?v.getInventory():box,to=back?box:v.getInventory();
        int n=transfer(from,to,aid?1:16,s->aid?s.is(Afterfall.BANDAGE.get()):
                back?s.getItem() instanceof mod.pbj.item.AmmoItem:
                ArmedSurvivors.compatible(s,(GunItem)weapon));
        return n==0?"No matching supply or free space":(back?"Stored ":"Issued ")+n+(aid?" bandage":" rounds");
    }

    // Move only as much as fits, including partial stacks. Preserve components.
    static int transfer(Container from,Container to,int limit,java.util.function.Predicate<ItemStack> accepts){
        int total=0;
        for(int i=0;i<from.getContainerSize() && total<limit;i++){
            var stack=from.getItem(i);
            if(stack.isEmpty() || !accepts.test(stack))continue;
            for(int pass=0;pass<2;pass++)for(int j=0;j<to.getContainerSize() && total<limit && !stack.isEmpty();j++){
                var dest=to.getItem(j);
                if(dest.isEmpty()!=(pass==1) || pass==0 && !ItemStack.isSameItemSameComponents(dest,stack)
                        || !to.canPlaceItem(j,stack))continue;
                int count=Math.min(Math.min(stack.getCount(),limit-total),to.getMaxStackSize(stack)-dest.getCount());
                if(count<=0)continue;
                var moved=from.removeItem(i,count);
                if(dest.isEmpty())to.setItem(j,moved);
                else dest.grow(moved.getCount());
                total+=moved.getCount();
                stack=from.getItem(i);
            }
        }
        if(total>0){from.setChanged();to.setChanged();}
        return total;
    }
    private static boolean eligible(Villager v){
        return SquadTactics.guard(v) || v.isAlive() && !v.isBaby() && !v.isNoAi() && !v.isSleeping()
                && v.getOffhandItem().isEmpty() && !(v.getMainHandItem().getItem() instanceof GunItem);
    }
    private static String status(ServerLevel level,BlockPos pos,Villager v){
        if(SurvivorLife.down(v))return "Down";
        if(SurvivorLife.has(v,SurvivorLife.SICK))return "Sick";
        if(BuildingSweep.busy(v))return BuildingSweep.phase(v);
        if(!RunRoster.near(pos,v))return "Away";
        if(!SquadTactics.guard(v))return "Unarmed";
        if(!BuildingSweep.mobile(v))return "Busy";
        if(v.getHealth()<=v.getMaxHealth()*.5f)return "Injured";
        if(ArmedSurvivors.pose(v).loading())return "Reloading";
        if(SquadSupport.pressure(level,v)>0)return "In combat";
        return SupplyRuns.ready(v)?"Ready":"No ammo";
    }
    static CompoundTag snapshot(ServerLevel level,BlockPos pos,SupplyRuns.Watch w,RandomizableContainerBlockEntity box){
        var view=new CompoundTag();
        view.putLong("base",pos.asLong());
        view.putBoolean("auto",w.enabled);
        view.putBoolean("active",w.trip!=null);
        view.putBoolean("valid",w.crew.valid());
        view.putString("status",w.trip!=null && w.trip.recalled?"Returning to base":w.status);
        var stock=SupplyRuns.stock(box);
        int[] counts={stock.food(),stock.meds(),stock.ammo()},goals={w.goal.food(),w.goal.meds(),w.goal.ammo()};
        for(int i=0;i<3;i++){
            view.putInt(FIELDS[i],counts[i]);
            view.putInt(FIELDS[i]+"Goal",goals[i]);
        }
        var armory=new ListTag();
        for(int i=0;i<box.getContainerSize();i++){
            var stack=box.getItem(i);
            if(stack.getItem() instanceof GunItem g && ArmedSurvivors.supported(g)){
                var line=new CompoundTag();
                line.putInt("slot",i);
                line.putInt("item",net.minecraft.world.item.Item.getId(g));
                line.putString("gun",g.getName().toUpperCase(Locale.ROOT));
                line.putInt("loaded",loaded(stack));
                armory.add(line);
            }
        }
        view.put("armory",armory);
        var ids=w.crew.ordered();
        var data=SupplyRuns.get(level);
        level.getEntitiesOfClass(Villager.class,new AABB(pos).inflate(16,5,16),CommandBoard::eligible).stream()
                .filter(v->RunRoster.near(pos,v) && !w.crew.contains(v.getUUID()) && !data.assignedElsewhere(pos,v.getUUID()))
                .sorted(Comparator.comparingInt(Villager::getId)).limit(48).forEach(v->ids.add(v.getUUID()));
        var rows=new ListTag();
        for(var id:ids){
            var row=new CompoundTag();
            row.putString("id",id.toString());
            int team=w.crew.alpha.contains(id)?1:w.crew.bravo.contains(id)?2:0;
            row.putInt("team",team);
            row.putBoolean("lead",team!=0 && (team==1?w.crew.alpha:w.crew.bravo).getFirst().equals(id));
            row.putString("name","Away "+id.toString().substring(0,6));
            row.putString("state","Away");
            if(level.getEntity(id) instanceof Villager v){
                row.putInt("entity",v.getId());
                SurvivorLife.summary(v,row);
                var life=SurvivorLife.data(v);
                row.putBoolean("night",life.getBoolean("night"));
                row.putBoolean("bed",life.contains("bed"));
                String name=SquadSupport.name(v);
                row.putString("name",name.substring(0,Math.min(40,name.length())));
                row.putString("state",status(level,pos,v));
                row.putInt("hp",(int)Math.ceil(v.getHealth()));
                row.putInt("max",(int)Math.ceil(v.getMaxHealth()));
                var stack=ArmedSurvivors.weapon(v);
                if(stack.getItem() instanceof GunItem gun){
                    row.putString("gun",gun.getName().toUpperCase(Locale.ROOT));
                    row.putInt("loaded",loaded(stack));
                    row.putInt("reserve",ArmedSurvivors.available(v,gun));
                }
                int packed=0;
                for(int slot=0;slot<v.getInventory().getContainerSize();slot++){
                    var s=v.getInventory().getItem(slot);
                    if(s.getItem() instanceof mod.pbj.item.AmmoItem)packed+=s.getCount();
                }
                row.putInt("packed",packed);
                row.putInt("aid",v.getInventory().countItem(Afterfall.BANDAGE.get()));
            }
            rows.add(row);
        }
        view.put("rows",rows);
        return view;
    }
    static int loaded(ItemStack stack){
        var mode=GunItem.getFireModeInstance(stack);
        return mode==null?0:GunItem.getAmmo(stack,mode);
    }
}
