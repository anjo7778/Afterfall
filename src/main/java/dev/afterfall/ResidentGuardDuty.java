package dev.afterfall;

import static dev.afterfall.SettlementRoster.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.Level;

/** Roster authorization only. Never issues a weapon, starts an AI goal or moves supplies. */
final class ResidentGuardDuty {
    private static final String KEY="ResidentGuardDutyV1";
    record Grant(UUID id, UUID home, UUID founder, UUID member, Role role) {}
    private final SettlementData data;
    private final Map<UUID,Grant> records=new LinkedHashMap<>();
    private Tag invalid;
    private final ListTag quarantined=new ListTag();
    private final HashSet<UUID> blocked=new HashSet<>();
    private final GuardHistory history=new GuardHistory();

    private boolean attached;

    void attach(java.nio.file.Path directory) {
        if(attached) return;
        history.attach(directory);
        attached=true;
        if(records.values().removeIf(history::superseded)) data.setDirty();
    }

    // Only query the current world ledger. This is roster authority, never a bell or equipment grant.
    static java.util.Optional<Grant> live(net.minecraft.server.level.ServerLevel level, UUID member) {
        if(!level.getServer().isSameThread() || level.dimension()!=Level.OVERWORLD
                || !SquadOrder.enabled() || !(level.getEntity(member) instanceof Responder guard)
                || !member.equals(guard.getUUID()) || guard.level()!=level || !guard.availableForOrders() || guard.order()!=null) return java.util.Optional.empty();
        var book=SettlementData.guardLedger(level);
        if(book==null) return java.util.Optional.empty();
        var g=book.current(member);
        if(g==null || !book.history.confirms(g) || !GovernorCommands.founder(level,g.founder())
                || CampGuard.role(guard)!=g.role()) return java.util.Optional.empty();
        return java.util.Optional.of(g);
    }

    ResidentGuardDuty(SettlementData data) { this.data=data; }

    private boolean matches(Grant record) {
        var home=data.memberHome(record.member());
        return home!=null && home.kind()==Owner.PLAYER && home.id().equals(record.home())
                && home.owner().equals(record.founder()) && record.role()!=Role.CIVILIAN
                && data.guardMember(record.founder(),record.member(),record.role());
    }

    Grant current(UUID member) {
        var saved=records.get(member);
        return saved!=null && matches(saved) ? saved : null;
    }

    // A stale entity order cannot override a persisted duty, even after a split save.
    static boolean permitsSquad(UUID owner,Responder guard) {
        if(!SettlementData.canCommand(owner,guard)) return false;
        var data=SettlementData.get(guard.level().getServer()).orElse(null);
        UUID member=guard.getUUID();
        return data!=null && !data.guards.blocked.contains(member)
                && !data.guards.history.held(member) && !data.guards.records.containsKey(member);
    }

    static UUID revision(Responder guard) {
        return SettlementData.guardLedger((net.minecraft.server.level.ServerLevel)guard.level()).history.revision(guard.getUUID());
    }

    void removed(UUID member) {
        if(records.remove(member)!=null) data.setDirty();
    }

    boolean revoke(UUID founder,UUID duty) {
        for(var record:records.values()) {
            if(!record.id().equals(duty)) continue;
            if(!record.founder().equals(founder) || !matches(record)
                    || !data.mutable(data.memberHome(record.member()))) return false;
            if(!history.publish(record,true)) return false;
            removed(record.member());
            return true;
        }
        return false;
    }

    void save(CompoundTag tag) {
        if(invalid!=null) { tag.put(KEY,invalid.copy()); return; }
        if(records.isEmpty() && quarantined.isEmpty()) return;
        var rows=quarantined.copy();
        for(var item:records.values()) {
            var row=new CompoundTag();
            row.putUUID("Duty",item.id());
            row.putUUID("Member",item.member());
            row.putUUID("Home",item.home());
            row.putUUID("Founder",item.founder());
            row.putString("Role",item.role().name());
            rows.add(row);
        }
        tag.put(KEY,rows);
    }

    void load(CompoundTag tag) {
        if(!tag.contains(KEY)) return;
        var raw=tag.get(KEY);
        if(!(raw instanceof ListTag rows) || (!rows.isEmpty() && rows.getElementType()!=Tag.TAG_COMPOUND)) {
            invalid=raw.copy();
            return;
        }
        var ids=new HashSet<UUID>();
        var duplicates=new HashSet<UUID>();
        var members=new HashSet<UUID>();
        for(var entry:rows) {
            var row=(CompoundTag)entry;
            if(row.hasUUID("Duty") && !ids.add(row.getUUID("Duty"))) duplicates.add(row.getUUID("Duty"));
            if(row.hasUUID("Member") && !members.add(row.getUUID("Member"))) blocked.add(row.getUUID("Member"));
        }
        for(var entry:rows) {
            var row=(CompoundTag)entry;
            try {
                if(!row.hasUUID("Duty") || !row.hasUUID("Member") || !row.hasUUID("Home") || !row.hasUUID("Founder")
                        || duplicates.contains(row.getUUID("Duty")) || blocked.contains(row.getUUID("Member")))
                    throw new IllegalArgumentException();
                var item=new Grant(row.getUUID("Duty"),row.getUUID("Home"),row.getUUID("Founder"),
                        row.getUUID("Member"),Role.valueOf(row.getString("Role")));
                if(matches(item)) records.put(item.member(),item);
            } catch(IllegalArgumentException malformed) {
                if(row.hasUUID("Member")) blocked.add(row.getUUID("Member"));
                quarantined.add(row.copy());
            }
        }
    }

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root=Commands.literal("guard").requires(c->c.getEntity() instanceof ServerPlayer && SquadOrder.enabled());
        root.executes(c->run(c.getSource().getPlayerOrException(),"status",null));
        for(String op:new String[]{"assign","status","clearorder"})
            root.then(Commands.literal(op).executes(c->run(c.getSource().getPlayerOrException(),op,null)));
        root.then(Commands.literal("revoke").then(Commands.argument("duty",StringArgumentType.word())
                .executes(c->run(c.getSource().getPlayerOrException(),"revoke",StringArgumentType.getString(c,"duty")))));
        return root;
    }

    private static int say(ServerPlayer p,int result,String message) {
        p.sendSystemMessage(Component.literal(message));
        return result;
    }

    private static int run(ServerPlayer player,String action,String id) {
        var level=player.serverLevel();
        var owner=player.getUUID();
        if(!SquadOrder.enabled() || level.dimension()!=Level.OVERWORLD || !level.getServer().isSameThread()
                || level.getPlayerByUUID(owner)!=player || !GovernorCommands.founder(level,owner)) return 0;
        var data=SettlementData.get(level.getServer()).orElse(null);
        if(data==null || data.guards.invalid!=null) return say(player,0,"Guard duty records unavailable.");
        var book=data.guards;
        if(action.equals("revoke")) {
            UUID key;
            try { key=UUID.fromString(id); }
            catch(IllegalArgumentException bad) { return say(player,0,"Use the full duty ID from /afterfall guard status."); }
            if(!key.toString().equalsIgnoreCase(id) || !book.revoke(owner,key))
                return say(player,0,"No matching current duty or revocation could not be recorded. Check status.");
            return say(player,1,"Guard duty revoked. Save and quit to update the roster.");
        }
        if(action.equals("status")) {
            int count=0;
            for(var record:book.records.values()) {
                if(!record.founder().equals(owner) || !book.matches(record)) continue;
                count++;
                String state=live(level,record.member()).isPresent() ? "present"
                        : book.history.confirms(record) ? "unavailable" : "unverified";
                say(player,1,record.role()+" "+record.member()+" ("+state+") /afterfall guard revoke "+record.id());
            }
            return say(player,1,"Guard duties "+count+". Aim at your recruited officer or soldier and use /afterfall guard assign.");
        }
        double reach=player.entityInteractionRange();
        var eye=player.getEyePosition();
        var ray=player.getViewVector(1).scale(reach);
        var hit=ProjectileUtil.getEntityHitResult(player,eye,eye.add(ray),
                player.getBoundingBox().expandTowards(ray).inflate(1),Entity::isPickable,reach*reach);
        if(hit==null || !(hit.getEntity() instanceof Responder guard) || !player.canInteractWithEntity(guard,0)
                || !player.hasLineOfSight(guard) || !guard.availableForOrders()
                || !SettlementData.canCommand(owner,guard))
            return say(player,0,"Look at an available officer or soldier from your settlement.");
        var member=guard.getUUID();
        var home=data.memberHome(member);
        if(home==null || !data.mutable(home)) return 0;
        if(book.blocked.contains(member) || book.history.held(member))
            return say(player,0,"Duty history unavailable for this resident.");
        if(action.equals("clearorder")) {
            if(guard.order()==null || !guard.order().issuer().equals(owner)) return say(player,0,"No matching squad order.");
            guard.order(null);
            return say(player,1,"Squad order cleared. Duty unchanged.");
        }
        if(book.records.containsKey(member)) return say(player,0,"Duty already recorded. Use /afterfall guard status.");
        if(guard.order()!=null) return say(player,0,"Clear the existing order with /afterfall guard clearorder first.");
        if(guard.alerted() || guard.getTarget()!=null || !guard.patrolIdle() || guard.isInWall())
            return say(player,0,"This responder is busy.");
        var record=new Grant(UUID.randomUUID(),home.id(),owner,member,CampGuard.role(guard));
        if(!book.history.publish(record,false)) return say(player,0,"Could not record guard duty.");
        book.records.put(member,record);
        data.setDirty();
        return say(player,1,"Guard duty recorded. Save and quit to keep it. /afterfall guard revoke "+record.id());
    }
}
