package dev.afterfall;

import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Hosted server break hook only. The independent unreserved control measures native drops. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class LaundryMining {
    static final boolean ENABLED = "true".equals(System.getenv("AF_WASH_MINING"));
    static final BlockPos CONTROL = LaundryPort.FEED.north(5);
    static final BlockPos WITNESS = CONTROL.west(3);
    private static int denied;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeBreak(BlockEvent.BreakEvent event) {
        if (!ENABLED) return;
        var base = LaundryTower.base(event.getPos());
        if (!base.equals(LaundryPort.FEED) && !base.equals(LaundryPort.RETURN)) {
            if (LaundryDry.ENABLED) LaundryDry.guard(event);
            return;
        }
        if (event.getLevel().getBlockEntity(base.below()) instanceof BarrelBlockEntity ledger
                && ledger.getItem(0).is(Items.LIME_DYE)) return;
        denied++;
        event.setCanceled(true);
    }

    static boolean mine(GameTestHelper h, FakePlayer player, BlockPos pos) {
        var level = h.getLevel();
        player.setPos(pos.getX() + 1.5, pos.getY(), pos.getZ() + 0.5);
        h.assertTrue(player.hasCorrectToolForDrops(level.getBlockState(pos), level, pos), "Mining tool");
        return player.gameMode.destroyBlock(pos);
    }

    private static void audit(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        for (var p : new BlockPos[]{rig.feed, rig.outlet}) {
            h.assertTrue(((LaundryPort) rig.tank(p)).token(rig.order(false)), "Reservation lost");
            for (var part : new BlockPos[]{p, p.above()})
                h.assertTrue(rig.tank(part).getTankCapacity(0) == 16000 && rig.stock(part, p.equals(rig.feed)
                        ? ShelterInlet.pure(8500) : rig.marked("GREY", 300)), "Stock changed " + part);
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).inflate(2)).isEmpty(), "Tank drop");
        }
        rig.inventory(0, false);
        LaundryPort.probe(h, LaundryPort.ports(h), true);
    }

    private static void control(GameTestHelper h, LaundryCut rig, String phase) {
        var level = h.getLevel();
        var witness = (BarrelBlockEntity) level.getBlockEntity(WITNESS);
        var survivor = rig.tank(CONTROL.above());
        int count = survivor.getFluidInTank(0).getAmount();
        var plain = new ItemStack(WaterRig.state("create:fluid_tank").getBlock());
        var drop = witness.getItem(0);
        h.assertTrue(level.isEmptyBlock(CONTROL) && survivor.getTankCapacity(0) == 8000
                && (count == 0 || rig.stock(CONTROL.above(), ShelterInlet.pure(count)))
                && count <= 8000 && drop.is(plain.getItem()) && drop.getCount() == 1, "Control state");
        if (phase.equals("block")) {
            witness.getPersistentData().putInt("Remaining", count);
            witness.setChanged();
        } else h.assertTrue(witness.getPersistentData().contains("Remaining")
                && witness.getPersistentData().getInt("Remaining") == count, "Control changed on reopen");
        LogUtils.getLogger().info("AF_MINING native {} remaining={} plainDrop={}", phase, count, ItemStack.matches(plain, drop));
    }

    static void harvest(GameTestHelper h, LaundryCut rig, FakePlayer player, int amount) {
        var level = h.getLevel();
        h.assertTrue((amount == 0 ? rig.tank(CONTROL.above()).getFluidInTank(0).isEmpty()
                : rig.stock(CONTROL.above(), ShelterInlet.pure(amount))) && mine(h, player, CONTROL),
                "Native mining refused");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(CONTROL).inflate(1));
        h.assertTrue(drops.size() == 1, "Native drop count " + drops.size());
        var witness = (BarrelBlockEntity) level.getBlockEntity(WITNESS);
        witness.setItem(0, drops.getFirst().getItem().copy());
        witness.setChanged();
        drops.getFirst().discard();
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
            }
            if (LaundryDry.ENABLED) LaundryDry.setup(level);
            level.setBlockAndUpdate(WITNESS, Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(CONTROL, WaterRig.state("create:fluid_tank"));
            level.setBlockAndUpdate(CONTROL.above(), WaterRig.state("create:fluid_tank"));
        }
        h.runAtTickTime(100, () -> {
            var player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "wash-break"));
            player.setGameMode(GameType.SURVIVAL);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
            h.assertTrue(!player.isCreative() && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL,
                    "Survival required");
            if (seed) {
                for (var p : new BlockPos[]{rig.feed, rig.outlet})
                    LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                rig.fill(CONTROL, ShelterInlet.pure(8500));
                if (!LaundryDry.ENABLED) harvest(h, rig, player, 8500);
            }
            if (LaundryWrench.ENABLED) {
                audit(h, rig);
                LaundryWrench.exercise(h, rig, player, phase);
                audit(h, rig);
                return;
            }
            if (LaundryDry.ENABLED) LaundryDry.exercise(h, rig, player, phase);
            audit(h, rig);
            int wear = player.getMainHandItem().getDamageValue();
            int before = denied;
            var cached = LaundryPort.ports(h);
            for (var p : new BlockPos[]{rig.feed, rig.feed.above(), rig.outlet, rig.outlet.above()})
                h.assertTrue(!mine(h, player, p), "Reserved tank mined");
            h.assertTrue(denied - before == 4 && player.getMainHandItem().getDamageValue() == wear, "Break bypass");
            LaundryPort.probe(h, cached, true);
            audit(h, rig);
        });
        h.runAtTickTime(940, () -> {
            audit(h, rig);
            if (LaundryDry.ENABLED) {
                LaundryDry.check(h, rig, seed);
                LogUtils.getLogger().info("AF_DRY PASS {} stored={} remaining={} drops={}",
                        phase, seed ? 8499 : 8500, seed ? 1 : 0, seed ? 0 : 1);
            } else control(h, rig, phase);
            LogUtils.getLogger().info("{} PASS {} denied=4 clean=8500 grey=300 held=1",
                    LaundryWrench.ENABLED ? "AF_WRENCH" : "AF_MINING", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
