package dev.afterfall;

import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;

final class FieldTerminal extends Item {
    static final int CAPACITY = 24;
    static final String[] MODES = {"PULSE", "MARKER", "SQUAD", "RADIO", "WATCH", "LIGHT", "NV", "RECON", "DRONE", "SHARE"};

    FieldTerminal() { super(new Properties().stacksTo(1)); }

    static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }
    static int mode(CompoundTag tag) { return Math.floorMod(tag.getInt("AFMode"), MODES.length); }
    static int power(CompoundTag tag) {
        return tag.contains("AFPower") ? Math.clamp(tag.getInt("AFPower"), 0, CAPACITY) : CAPACITY;
    }
    static BlockPos marker(CompoundTag tag, Level level) {
        return tag.contains("AFPoint") && level.dimension().location().toString().equals(tag.getString("AFDim"))
                ? BlockPos.of(tag.getLong("AFPoint")) : null;
    }

    @Override public boolean isBarVisible(ItemStack stack) { return power(data(stack)) < CAPACITY; }
    @Override public int getBarWidth(ItemStack stack) { return Math.round(13F * power(data(stack)) / CAPACITY); }
    @Override public int getBarColor(ItemStack stack) { return 0x5ce6bd; }

    @Override public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (!(target instanceof Survivor npc) || !AfterfallConfig.ALPHA1_OUTBREAK.get()) return InteractionResult.PASS;
        if (!player.level().isClientSide) {
            if (FieldTerminal.mode(data(stack))==FieldOps.SHARE && npc.squad.belongs(player) && !player.isShiftKeyDown()) {
                boolean sent=npc.squad.sweep.begin(npc,marker(data(stack),player.level()));
                message(player,sent?"Sweep ordered":"Needs an available guard and a nearby marker");
                return InteractionResult.CONSUME;
            }
            String result = npc.squad.command(player, player.isShiftKeyDown(), marker(data(stack), player.level()));
            player.displayClientMessage(npc.getDisplayName().copy().append("  /  " + result), true);
        }
        return InteractionResult.sidedSuccess(player.level().isClientSide);
    }

    @Override public InteractionResult useOn(net.minecraft.world.item.context.UseOnContext ctx) { return FieldOps.bind(ctx); }

    @Override public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slot, boolean selected) {
        if (level instanceof ServerLevel server && entity instanceof Player p && (selected || p.getOffhandItem()==stack || FieldOps.mounted(p,stack))
                && AfterfallConfig.ALPHA1_OUTBREAK.get()) FieldOps.tick(stack,server,p);
    }

    @Override public InteractionResultHolder<ItemStack> use(Level world, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || player.isSpectator()) return InteractionResultHolder.pass(stack);
        if (world.isClientSide && !player.isShiftKeyDown() && mode(data(stack))==FieldOps.RECON && power(data(stack))>0
                && !player.getCooldowns().isOnCooldown(this)) ReconPhoto.shutter();
        if (world instanceof ServerLevel level && !player.getCooldowns().isOnCooldown(this)) {
            var tag = data(stack);
            int charge = power(tag);
            ItemStack cell = player.getItemInHand(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
            if (player.isShiftKeyDown()) {
                if (cell.is(Items.REDSTONE) && charge < CAPACITY) {
                    if (!player.isCreative()) cell.shrink(1);
                    tag.putInt("AFPower", Math.min(CAPACITY, charge + 8));
                    message(player, "Recharged");
                } else {
                    tag.remove("AFView");
                    tag.putInt("AFMode", (mode(tag)+1) % MODES.length);
                    message(player, MODES[mode(tag)]);
                }
            } else if (charge == 0 && !(mode(tag)==tag.getInt("AFLamp") && mode(tag)>=FieldOps.LIGHT) && !FieldOps.active(tag,world) && !FieldOps.wired(world,player,tag)) {
                message(player, "Empty • crouch-use with redstone in opposite hand");
                return InteractionResultHolder.fail(stack);
            } else {
                boolean spend=true;
                switch (mode(tag)) {
                    case 0 -> pulse(level, player, tag);
                    case 1 -> {
                        tag.putLong("AFPoint", player.blockPosition().asLong());
                        tag.putString("AFDim", level.dimension().location().toString());
                        message(player, "Marker set at your feet");
                    }
                    case 2 -> roster(level, player);
                    case 3 -> {
                        if (level.dimension() == Level.OVERWORLD && RegionalOutbreak.get(level).readable())
                            player.sendSystemMessage(OutbreakBroadcasts.report(player, RegionalOutbreak.get(level), level.getSeed()));
                        else message(player, "No district signal");
                        if (player instanceof net.minecraft.server.level.ServerPlayer user)
                            player.sendSystemMessage(SurvivalNeeds.report(user));
                        if (Infection.enabled()) player.sendSystemMessage(Infection.report(player));
                    }
                    default -> spend=FieldOps.use(level,player,tag);
                }
                if (spend && !player.isCreative() && !FieldOps.wired(world,player,tag)) tag.putInt("AFPower", charge - 1);
            }
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            player.getCooldowns().addCooldown(this, player.isShiftKeyDown() ? 5 : 20);
        }
        return InteractionResultHolder.sidedSuccess(stack, world.isClientSide);
    }

    private static void message(Player player, String text) { player.displayClientMessage(Component.literal(text), true); }

    static void pulse(ServerLevel level, Player player, CompoundTag tag) {
        var contacts = new ArrayList<Mob>();
        level.getEntities(EntityTypeTest.forClass(Mob.class), player.getBoundingBox().inflate(24),
                m -> (m instanceof Infected || m instanceof Survivor) && m.isAlive()
                        && player.distanceToSqr(m) <= 576 && m.getDeltaMovement().horizontalDistanceSqr() > .0001,
                contacts, 32);
        tag.putLongArray("AFBlips", contacts.stream().mapToLong(m -> m.blockPosition().asLong()).toArray());
        tag.putLong("AFTime", level.getGameTime());
        tag.putString("AFScanDim", level.dimension().location().toString());
        level.playSound(null, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, .65F, 1.45F);
        ZombieHearing.investigate(level, player.position(), 0);
        message(player, "Motion returns  " + contacts.size() + (contacts.size() == 32 ? "+" : ""));
    }

    private static void roster(ServerLevel level, Player player) {
        var team = new ArrayList<Survivor>();
        level.getEntities(Population.HUMAN.get(), player.getBoundingBox().inflate(64),
                npc -> npc.squad.belongs(player) && npc.isAlive() && npc.distanceToSqr(player) <= 4096, team, 16);
        team.sort(Comparator.comparingDouble(n -> n.distanceToSqr(player)));
        if (team.isEmpty()) message(player, "No squad in range • use terminal on a survivor");
        for (var npc : team) {
            var status = Infection.offDuty(npc) ? "OFF DUTY" : npc.hiding ? "SHELTER" : npc.squad.order().name();
            player.sendSystemMessage(npc.getDisplayName().copy().append(" / " + status + " / "
                    + Math.round(npc.getHealth()) + " HP / " + npc.tactics.stock() + " stock / " + Math.round(npc.distanceTo(player)) + " m / "
                    + npc.getBlockX() + ", " + npc.getBlockZ()));
        }
    }
}
