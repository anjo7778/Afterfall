package dev.afterfall;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.afterfall.SettlementRoster.Settlement;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

/** Explicit decisions on missing paid cells of the current founder-managed shell. */
final class PaidCellResolution {
    private PaidCellResolution() {}

    static void register(LiteralArgumentBuilder<CommandSourceStack> root) {
        for (String action : new String[]{"leave", "restore"}) {
            root.then(Commands.literal(action).then(Commands.argument("order",UuidArgument.uuid())
                    .then(Commands.argument("cell",IntegerArgumentType.integer(1)).executes(c ->
                            resolve(c.getSource().getPlayerOrException(),UuidArgument.getUuid(c,"order"),
                                    IntegerArgumentType.getInteger(c,"cell")-1,action.equals("restore"))))));
        }
    }

    private static Path file(ServerLevel level,Settlement s,int index,String suffix) {
        return level.getServer().getWorldPath(LevelResource.ROOT).resolve("data/afterfall_deliveries")
                .resolve(s.id().toString()).resolve(s.queue().getFirst().id().toString()).resolve(index+suffix);
    }

    // Reuse the original receipt encoder. Historical stock may differ from the current balance.
    private static byte[] proof(ServerLevel level,Settlement s,int i,Depot depot) throws IOException {
        var path=file(level,s,i,".paid");
        if (!Files.notExists(file(level,s,i,".pending")) || !Files.isRegularFile(path)
                || Files.size(path)>512) return null;
        var bytes=Files.readAllBytes(path);
        var record=new String(bytes,StandardCharsets.UTF_8);
        var counts=record.substring(record.lastIndexOf('|')+1).split(",",-1);
        if (counts.length!=3 || depot==null || depot.sponsor().isPresent()) return null;
        var order=s.queue().getFirst();
        var before=new Settlement(s.id(),s.kind(),s.owner(),s.x(),s.z(),Optional.of(order.at(i)),s.queue());
        var stock=new Depot(depot.x(),depot.y(),depot.z(),Integer.parseInt(counts[0]),
                Integer.parseInt(counts[1]),Integer.parseInt(counts[2]),Optional.empty(),false);
        return stock.count(order.plan().cells.get(i).material())>0
                && Arrays.equals(bytes,DeliveryReceipts.proof(before,stock)) ? bytes : null;
    }

    private static byte[] decision(byte[] proof,boolean restore) {
        byte[] result=Arrays.copyOf(proof,proof.length+1);
        result[proof.length]=(byte)(restore?'R':'L');
        return result;
    }

    static boolean left(ServerLevel level,Settlement s,int i,Depot depot) {
        if (s.kind()!=SettlementRoster.Owner.PLAYER) return false;
        var path=file(level,s,i,".decision");
        try {
            if (!Files.isRegularFile(path) || Files.size(path)>513) return false;
            var bytes=proof(level,s,i,depot);
            return bytes!=null && Arrays.equals(decision(bytes,false),Files.readAllBytes(path));
        } catch (IOException | IllegalArgumentException e) { return false; }
    }

    static void describe(ServerPlayer player,SettlementData data,Settlement s) {
        if (!data.governors.managed(s) || s.queue().isEmpty()) return;
        var order=s.queue().getFirst();
        var level=player.serverLevel();
        for (int i=0;i<Construction.completed(s);i++) {
            var pos=ConstructionCommands.position(order,order.plan().cells.get(i));
            if (!level.hasChunkAt(pos) || !level.isEmptyBlock(pos) || left(level,s,i,data.depot(s))) continue;
            try {
                if (proof(level,s,i,data.depot(s))==null || !Files.notExists(file(level,s,i,".decision"))) continue;
            } catch (IOException | IllegalArgumentException e) { continue; }
            player.sendSystemMessage(Component.literal("Paid block missing at "+pos.toShortString()
                    +". Pause the governor first. Choose once, without a refund or extra cost."));
            for (String action:new String[]{"leave","restore"}) {
                String command="/afterfall governor "+action+" "+order.id()+" "+(i+1);
                player.sendSystemMessage(Component.literal(action.equals("leave")?"[Leave empty]":"[Restore once]")
                        .withStyle(style->style.withUnderlined(true).withClickEvent(
                                new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,command))));
            }
            return;
        }
    }

    private static int refuse(ServerPlayer player) {
        player.sendSystemMessage(Component.literal("No change. Pause the governor and check the current order, receipt and site."));
        return 0;
    }

    static int resolve(ServerPlayer player,UUID orderId,int i,boolean restore) {
        var l=player.serverLevel();
        if (!AfterfallConfig.ALPHA4_SETTLEMENTS.get() || l.dimension()!=Level.OVERWORLD
                || !GovernorCommands.founder(l,player.getUUID()) || !l.getServer().isSameThread()) return refuse(player);
        var data=SettlementData.get(l.getServer()).orElse(null);
        if (data==null) return refuse(player);
        var matches=data.settlements().stream().filter(s->s.kind()==SettlementRoster.Owner.PLAYER
                && s.owner().equals(player.getUUID()) && !s.queue().isEmpty()
                && s.queue().getFirst().id().equals(orderId)).limit(2).toList();
        if (matches.size()!=1) return refuse(player);
        var s=matches.getFirst();
        var office=data.governors.office(s);
        var order=s.queue().getFirst();
        if (!data.mutable(s) || data.disputed(s) || office==null || !orderId.equals(office.order())
                || office.mode()!=Governor.Mode.PAUSED || !Governor.shell(order.plan())
                || i<0 || i>=Construction.completed(s)) return refuse(player);
        var cell=order.plan().cells.get(i);
        var pos=ConstructionCommands.position(order,cell);
        var stack=new ItemStack(ConstructionCommands.block(cell));
        if (!l.hasChunkAt(pos) || !l.isEmptyBlock(pos) || !l.mayInteract(player,pos)
                || !player.mayUseItemAt(pos,Direction.UP,stack)
                || GovernorSurvey.resolution(l,data,s,player,i)!=GovernorSurvey.Result.CLEAR
                || (restore && !l.isUnobstructed(null,net.minecraft.world.phys.shapes.Shapes.create(new AABB(pos)))))
            return refuse(player);
        // Claim before touching terrain. Even an interrupted or failed placement must never mint a second block.
        try {
            byte[] bytes=proof(l,s,i,data.depot(s));
            if (bytes==null) return refuse(player);
            try (var out=FileChannel.open(file(l,s,i,".decision"),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                var buffer=ByteBuffer.wrap(decision(bytes,restore));
                while(buffer.hasRemaining()) out.write(buffer);
                out.force(true);
            }
        } catch (IOException | IllegalArgumentException e) { return refuse(player); }
        if (restore) {
            var hit=new BlockHitResult(pos.getCenter(),Direction.UP,pos,false);
            if (!stack.useOn(new UseOnContext(l,player,InteractionHand.MAIN_HAND,stack,hit)).consumesAction()
                    || !stack.isEmpty() || !l.getBlockState(pos).is(ConstructionCommands.block(cell))) {
                player.sendSystemMessage(Component.literal("Restoration could not be confirmed. Claim locked for safety."));
                return 0;
            }
        }
        player.sendSystemMessage(Component.literal((restore?"Restored ":"Left empty at ")+pos.toShortString()
                +". Stock unchanged. Governor remains paused."));
        return 1;
    }
}
