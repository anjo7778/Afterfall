package dev.afterfall;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;

final class ArmorMenu {
    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("armor").executes(c -> show(c.getSource().getPlayerOrException(),false,false));
        root.then(Commands.literal("squad").executes(c -> show(c.getSource().getPlayerOrException(),true,false)));
        root.then(Commands.literal("chat").executes(c -> show(c.getSource().getPlayerOrException(),false,true))
                .then(Commands.literal("squad").executes(c -> show(c.getSource().getPlayerOrException(),true,true))));
        for (String action : new String[]{"fit","remove","repair"}) {
            var operation = Commands.literal(action);
            for (var zone : ArmorZone.values()) {
                operation.then(Commands.literal(zone.name().toLowerCase(Locale.ROOT))
                        .executes(c -> {
                            var p=c.getSource().getPlayerOrException();
                            return apply(p,p,action,zone);
                        }).then(Commands.argument("member",UuidArgument.uuid()).executes(c -> {
                            var p=c.getSource().getPlayerOrException();
                            var target=p.serverLevel().getEntity(UuidArgument.getUuid(c,"member"));
                            if (target instanceof Survivor npc && ArmorRig.authorized(p,npc))
                                return apply(p,npc,action,zone);
                            p.sendSystemMessage(Component.literal("Squad member unavailable or out of reach."));
                            return 0;
                        })));
            }
            root.then(operation);
        }
        return root;
    }

    private static int apply(ServerPlayer p, LivingEntity target, String action, ArmorZone z) {
        boolean ok=switch(action) {
            case "fit" -> ArmorRig.fit(p,target,z,p.getMainHandItem());
            case "remove" -> ArmorRig.remove(p,target,z);
            case "repair" -> ArmorRig.repair(p,target,z);
            default -> false;
        };
        if (ok) p.sendSystemMessage(row(target,z));
        return ok?1:0;
    }

    private static int show(ServerPlayer p, boolean squad, boolean chat) {
        LivingEntity target=p;
        if (squad) {
            var start=p.getEyePosition();
            var end=p.pick(6,1,false).getLocation();
            var hit=ProjectileUtil.getEntityHitResult(p.level(),p,start,end,new AABB(start,end).inflate(1),
                    e -> e instanceof Survivor,.1F);
            if (hit==null || !(hit.getEntity() instanceof Survivor npc) || !ArmorRig.authorized(p,npc)) {
                p.sendSystemMessage(Component.literal("Look at a squad member within six blocks."));
                return 0;
            }
            target=npc;
        }
        if (!chat) return PlateSync.open(p,target);
        p.sendSystemMessage(target.getDisplayName().copy().append(" • Plate load "+ArmorRig.load(target)));
        for (var z:ArmorZone.values()) p.sendSystemMessage(row(target,z));
        return 1;
    }

    private static String status(LivingEntity target, ArmorZone z) {
        var stack=ArmorRig.get(target,z);
        if (!(stack.getItem() instanceof PlateItem plate)) return z.label+" –";
        int max=stack.getMaxDamage(), hp=max-stack.getDamageValue();
        return z.label+" L"+plate.rating.level()+" "+hp+"/"+max+" "
                +Protection.stage(hp,max).name().toLowerCase(Locale.ROOT);
    }

    private static Component row(LivingEntity target, ArmorZone z) {
        var line=Component.literal(status(target,z));
        for (String action : new String[]{"fit","remove","repair"}) {
            String cmd="/afterfall armor "+action+" "+z.name().toLowerCase(Locale.ROOT)
                    +(target instanceof Survivor?" "+target.getStringUUID():"");
            line.append(Component.literal(" ["+action+"]").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,cmd))));
        }
        return line;
    }

    static String summary(Infected mob) {
        var result=new StringBuilder();
        if (mob.shell()>0 || mob.plate()>0) result.append(" / natural L").append(mob.strain().naturalLevel());
        for (var z:ArmorZone.values())
            if (!ArmorRig.get(mob,z).isEmpty()) result.append(" / ").append(status(mob,z));
        return result.toString();
    }
}
