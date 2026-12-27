package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;

/** Optional hydration trial. Only controls the client and observes the existing water reader. */
final class FieldWater {
    static final boolean ENABLED = Boolean.getBoolean("afterfall.fieldWater");
    static final List<Item> RATIONS = List.of(Items.BREAD, Items.APPLE, Items.POTATO);
    private enum Step { INDOORS, ALIGN, EXIT, NORTH, WEST, FOUNTAIN, DRINK, BACK, EAST, SOUTH, ENTER, SHUT, EAT }
    private volatile Step step = Step.INDOORS;
    private volatile int level;
    private int ticks;
    private int trips;

    // Server thread. Pause daytime acceleration during the walk.
    void checkpoint(int day, OptionalInt water) {
        if (!ENABLED) return;
        level = water.orElseThrow(() -> new IllegalStateException("AF_FIELD missing water provider"));
        if (day == 9) {
            if (trips == 0 || level == 0) throw new IllegalStateException("AF_FIELD no successful water supply");
            LogUtils.getLogger().info("AF_FIELD fountain trips={} finalWater={}", trips, level);
        } else if (level <= 17) {
            trips++;
            LogUtils.getLogger().info("AF_FIELD fountain day={} trip={} water={}", day, trips, level);
            step = Step.ALIGN;
        }
    }

    boolean travelling(ServerPlayer player) {
        if (step == Step.INDOORS) return false;
        if (step == Step.DRINK && player.tickCount % 4 == 0) {
            int now = Hydration.read(player).orElseThrow();
            if (now != level) {
                LogUtils.getLogger().info("AF_FIELD sip water={} -> {} effects={}", level, now, player.getActiveEffects());
                level = now;
            }
        }
        return true;
    }

    boolean control(Minecraft mc, LocalPlayer player, BlockPos door) {
        if (step == Step.INDOORS) return false;
        mc.options.keyJump.setDown(false);
        mc.options.keyUp.setDown(false);
        mc.options.keyShift.setDown(false);
        mc.options.keyUse.setDown(false);
        if (++ticks % 80 == 0) LogUtils.getLogger().info("AF_FIELD fountain step={} ticks={} pos={} hit={} water={}",
                step, ticks, player.position(), player.pick(4, 1, true).getLocation(), level);
        if (ticks > 320) throw new IllegalStateException("AF_FIELD fountain stalled " + step);
        boolean open = mc.level.getBlockState(door).getValue(DoorBlock.OPEN);
        switch (step) {
            case ALIGN -> walk(mc, player, 48.45, 44.5, Step.EXIT);
            case EXIT, ENTER -> {
                if (!open) FieldJourney.interact(mc, player, door.above());
                else if (step == Step.EXIT) walk(mc, player, 50.45, 44.5, Step.NORTH);
                else walk(mc, player, 48.3, 44.5, Step.SHUT);
            }
            case NORTH -> walk(mc, player, 50.45, 39.75, Step.WEST);
            case WEST -> walk(mc, player, 49.4, 39.75, Step.FOUNTAIN);
            case FOUNTAIN -> walk(mc, player, 49.4, 36.5, Step.DRINK);
            case DRINK -> {
                if (level >= 19) {
                    next(Step.BACK);
                    break;
                }
                for (int i = 0; i < 9; i++) {
                    if (player.getInventory().getItem(i).isEmpty()) {
                        player.getInventory().selected = i;
                        break;
                    }
                }
                if (!player.getMainHandItem().isEmpty()) throw new IllegalStateException("AF_FIELD hand occupied");
                player.lookAt(EntityAnchorArgument.Anchor.EYES, new Vec3(52.5, 76.5, 36.5));
                mc.options.keyShift.setDown(true);
                mc.options.keyUse.setDown(ticks % 30 == 10);
            }
            case BACK -> walk(mc, player, 49.4, 39.75, Step.EAST);
            case EAST -> walk(mc, player, 50.45, 39.75, Step.SOUTH);
            case SOUTH -> walk(mc, player, 50.45, 44.5, Step.ENTER);
            case SHUT -> {
                if (ticks < 10) break;
                if (open) FieldJourney.interact(mc, player, door.above());
                else next(Step.EAT);
            }
            case EAT -> {
                // Eat from the actual chest haul until regeneration can resume.
                if (player.getFoodData().getFoodLevel() < 18) {
                    for (Item ration : RATIONS) {
                        for (int i = 0; i < 9; i++) {
                            if (player.getInventory().getItem(i).is(ration)) {
                                player.getInventory().selected = i;
                                player.setXRot(-80);
                                mc.options.keyUse.setDown(true);
                                return true;
                            }
                        }
                    }
                }
                next(Step.INDOORS);
            }
            default -> {}
        }
        return true;
    }

    private void walk(Minecraft mc, LocalPlayer player, double x, double z, Step to) {
        Vec3 target = new Vec3(x, player.getEyeY(), z);
        if (player.getEyePosition().distanceToSqr(target) < 0.08) {
            next(to);
            return;
        }
        player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.horizontalCollision);
    }

    private void next(Step to) {
        ticks = 0;
        step = to;
    }
}
