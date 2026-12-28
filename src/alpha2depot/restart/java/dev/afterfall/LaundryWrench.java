package dev.afterfall;

import static dev.afterfall.LaundryMining.CONTROL;
import static dev.afterfall.LaundryMining.WITNESS;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** Hosted right-click guard for the actual Create wrench. No synthetic removal or reward. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class LaundryWrench {
    static final boolean ENABLED = "true".equals(System.getenv("AF_WASH_WRENCH"));
    private static final ResourceLocation WRENCH = ResourceLocation.parse("create:wrench");
    private static int reserved, wet, dry;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void protect(PlayerInteractEvent.RightClickBlock event) {
        if (!ENABLED || !(event.getLevel() instanceof ServerLevel level)
                || !event.getEntity().isShiftKeyDown() || !event.getItemStack().is(BuiltInRegistries.ITEM.get(WRENCH))
                || !level.getBlockState(event.getPos()).is(WaterRig.state("create:fluid_tank").getBlock())) return;
        var base = LaundryTower.base(event.getPos());
        if (base.equals(LaundryPort.FEED) || base.equals(LaundryPort.RETURN)) reserved++;
        else if (!LaundryDry.empty(level, event.getPos())) wet++;
        else {
            dry++;
            return;
        }
        event.setCancellationResult(InteractionResult.FAIL);
        event.setCanceled(true);
    }

    private static InteractionResult use(GameTestHelper h, FakePlayer player, BlockPos pos) {
        player.setPos(pos.getX() + 1.5, pos.getY(), pos.getZ() + 0.5);
        var hit = new BlockHitResult(Vec3.atCenterOf(pos).add(0.5, 0, 0), Direction.EAST, pos, false);
        return player.gameMode.useItemOn(player, h.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
    }

    private static void deny(GameTestHelper h, LaundryCut rig, FakePlayer player, int amount) {
        int before = wet;
        for (var p : new BlockPos[]{CONTROL, CONTROL.above()})
            h.assertTrue(use(h, player, p) == InteractionResult.FAIL && rig.stock(p, ShelterInlet.pure(amount))
                    && rig.tank(p).getTankCapacity(0) == 16000, "Occupied wrench bypass");
        h.assertTrue(wet == before + 2 && h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(CONTROL).inflate(2)).isEmpty(), "Occupied salvage");
    }

    private static void salvage(GameTestHelper h, FakePlayer player) {
        var level = h.getLevel();
        int before = dry;
        var result = use(h, player, CONTROL);
        h.assertTrue(dry == before + 1 && result.consumesAction() && level.isEmptyBlock(CONTROL),
                "Native empty wrench refused " + result);
        var plain = new ItemStack(WaterRig.state("create:fluid_tank").getBlock());
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(CONTROL).inflate(2));
        var inv = player.getInventory();
        int inBag = inv.countItem(plain.getItem());
        h.assertTrue(inBag + drops.size() == 1, "Wrong salvage count");
        ItemStack recovered;
        if (inBag == 1) {
            int slot = inv.findSlotMatchingItem(plain);
            h.assertTrue(slot >= 0, "Unexpected components");
            recovered = inv.removeItemNoUpdate(slot);
        } else {
            recovered = drops.getFirst().getItem().copy();
            drops.getFirst().discard();
        }
        var witness = (BarrelBlockEntity) level.getBlockEntity(WITNESS);
        h.assertTrue(ItemStack.matches(plain, recovered) && witness.getItem(0).isEmpty(), "Duplicate tank");
        witness.setItem(0, recovered);
        witness.setChanged();
        LogUtils.getLogger().info("AF_WRENCH salvage=1 inventory={} drops={}", inBag, drops.size());
    }

    static void exercise(GameTestHelper h, LaundryCut rig, FakePlayer player, String phase) {
        var wrench = new ItemStack(BuiltInRegistries.ITEM.get(WRENCH));
        h.assertTrue(!wrench.isEmpty(), "Missing wrench");
        player.setItemInHand(InteractionHand.MAIN_HAND, wrench.copy());
        player.setShiftKeyDown(true);
        player.setPose(Pose.CROUCHING);
        int before = reserved;
        for (var p : new BlockPos[]{rig.feed, rig.feed.above(), rig.outlet, rig.outlet.above()})
            h.assertTrue(use(h, player, p) == InteractionResult.FAIL, "Reserved wrench bypass");
        h.assertTrue(reserved == before + 4, "Reservation hook missed");
        if (phase.equals("block")) {
            deny(h, rig, player, 8500);
            LaundryDry.drain(h, rig, LaundryDry.MAIN, 8000);
            LaundryDry.drain(h, rig, LaundryDry.REST, 499);
            deny(h, rig, player, 1);
        } else if (phase.equals("release")) {
            LaundryDry.check(h, rig, true);
            deny(h, rig, player, 1);
            LaundryDry.drain(h, rig, LaundryDry.REST, 1);
            salvage(h, player);
        } else h.assertTrue(phase.equals("verify"), "Unknown boot");
        h.assertTrue(ItemStack.matches(wrench, player.getMainHandItem()), "Wrench changed");
        for (int i = 1; i < player.getInventory().getContainerSize(); i++)
            h.assertTrue(player.getInventory().getItem(i).isEmpty(), "Extra inventory item");
    }
}
