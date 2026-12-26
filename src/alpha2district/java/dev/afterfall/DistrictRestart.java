package dev.afterfall;

import static dev.afterfall.District.Stage.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Three boots of one flat world. Seed 7211 gives the western district three extra days. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class DistrictRestart {
    private static final int PASS = Integer.getInteger("afterfall.districtPass", 0);
    private static final BlockPos HOME = new BlockPos(15, -59, 4); // Motor and cog at x=16
    private static final BlockPos WEST = HOME.west(18);
    private static int ticks;
    private static boolean done;

    private DistrictRestart() {}

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (PASS == 0 || done) return;
        var level = event.getServer().overworld();
        try {
            if (++ticks == 1) {
                AfterfallConfig.ALPHA1_OUTBREAK.set(true);
                for (int x = -1; x <= 1; x++) {
                    level.setChunkForced(x, 0, true);
                    level.getChunk(x, 0);
                }
                begin(level);
            }
            if (ticks < 220 && PASS != 3) return;
            finish(level);
            done = true;
            LogUtils.getLogger().info("AF_DISTRICT_RESTART PASS {} clock={} outbreak={} remaining={}/{}",
                    PASS, OutbreakCalendar.day(level.getDayTime()), RegionalOutbreak.get(level).day(),
                    remaining(level, HOME), remaining(level, WEST));
        } catch (RuntimeException failure) {
            done = true;
            LogUtils.getLogger().error("AF_DISTRICT_RESTART failure at tick " + ticks, failure);
        }
        event.getServer().halt(false);
    }

    private static void begin(ServerLevel level) {
        var rig = new WaterRig(level, HOME);
        if (PASS == 1) {
            rig.install(false);
            level.setBlockAndUpdate(HOME.west(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(WEST, ShelterInlet.BLOCK.get().defaultBlockState());
            stages(level, 1, OPEN, OPEN);
            buy(level, HOME, 500, 7500);
            buy(level, WEST, 100, 7900);
            inlet(level, HOME).receiveEnergy(500, false);
            level.setDayTime(24000);
            stages(level, 2, STRAINED, OPEN);
            request(level, HOME, "unsafe", 0, 7500);
            buy(level, WEST, 100, 7800);
            level.setBlockAndUpdate(HOME.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            draw(level, HOME, 250);
        } else if (PASS == 2) {
            checkpoint(level);
            level.setBlockAndUpdate(HOME.west(), Blocks.AIR.defaultBlockState());
            request(level, HOME, "unsafe", 0, 7500);
            level.setDayTime(3 * 24000);
            stages(level, 4, ISOLATED, OPEN);
            request(level, HOME, "offline", 0, 7500);
            buy(level, WEST, 100, 7700);
            inlet(level, WEST).receiveEnergy(100, false);
            level.setDayTime(5 * 24000);
            stages(level, 6, OFFLINE, STRAINED);
            request(level, WEST, "unsafe", 0, 7700);
            request(level, HOME, "offline", 0, 7500);
            level.setDayTime(8 * 24000);
            stages(level, 9, OFFLINE, OFFLINE);
            level.setDayTime(0);
            closed(level);
            stock(level, HOME, 250, 500);
            rig.motor(1, true);
        }
    }

    private static void finish(ServerLevel level) {
        if (PASS == 1) {
            checkpoint(level);
            return;
        }
        pipeline(level, 0);
        if (PASS == 2) {
            stock(level, HOME, 750, 0);
            draw(level, HOME, 250);
            inlet(level, HOME).receiveEnergy(250, false);
        }
        closed(level);
        stock(level, HOME, 500, 250);
        if (PASS == 3) {
            draw(level, HOME, 500);
            draw(level, WEST, 300);
            stock(level, HOME, 0, 250);
            stock(level, WEST, 0, 100);
            for (int x = -1; x <= 1; x++) level.setChunkForced(x, 0, false);
        }
    }

    private static void checkpoint(ServerLevel level) {
        stages(level, 2, STRAINED, OPEN);
        require(level.hasNeighborSignal(HOME), "shutoff lost");
        require(remaining(level, HOME) == 7500 && remaining(level, WEST) == 7800, "ledger changed");
        stock(level, HOME, 250, 500);
        stock(level, WEST, 200, 0);
        pipeline(level, 500);
    }

    private static void closed(ServerLevel level) {
        require(OutbreakCalendar.day(level.getDayTime()) == 1, "clock did not rewind");
        stages(level, 9, OFFLINE, OFFLINE);
        request(level, HOME, "offline", 0, 7500);
        request(level, WEST, "offline", 0, 7700);
        stock(level, WEST, 300, 100);
    }

    private static void stages(ServerLevel level, int day, District.Stage home, District.Stage west) {
        var data = RegionalOutbreak.get(level);
        require(data.day() == day && data.report(level.getSeed(), district(HOME)).stage() == home
                && data.report(level.getSeed(), district(WEST)).stage() == west, "wrong stages on day " + day);
    }

    private static District district(BlockPos pos) {
        return District.at(pos.getX(), pos.getZ());
    }

    private static int remaining(ServerLevel level, BlockPos pos) {
        return MunicipalWater.get(level.getDataStorage()).remaining(district(pos));
    }

    private static ShelterInlet inlet(ServerLevel level, BlockPos pos) {
        return (ShelterInlet) level.getBlockEntity(pos);
    }

    private static void buy(ServerLevel level, BlockPos pos, int amount, int left) {
        require(inlet(level, pos).receiveEnergy(amount, false) == amount, "charge rejected");
        request(level, pos, "imported", amount, left);
    }

    private static void request(ServerLevel level, BlockPos pos, String key, int amount, int left) {
        var result = MunicipalWater.request(level, inlet(level, pos));
        require(result.equals(Component.translatable("message.afterfall.water." + key, amount, left))
                && remaining(level, pos) == left, "unexpected response " + result);
    }

    private static IFluidHandler output(ServerLevel level, BlockPos pos) {
        return level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
    }

    private static void pipeline(ServerLevel level, int filtered) {
        require(output(level, HOME.above(4)).getFluidInTank(0).isEmpty()
                && level.getCapability(Capabilities.FluidHandler.BLOCK, HOME.above(2), Direction.UP)
                .getFluidInTank(0).isEmpty(), "raw water remains");
        pure(output(level, HOME.above(2)).getFluidInTank(0), filtered);
    }

    private static void stock(ServerLevel level, BlockPos pos, int amount, int fe) {
        pure(output(level, pos).getFluidInTank(0), amount);
        require(inlet(level, pos).getEnergyStored() == fe, "expected " + fe + " FE at " + pos);
    }

    private static void draw(ServerLevel level, BlockPos pos, int amount) {
        pure(output(level, pos).drain(amount, EXECUTE), amount);
    }

    private static void pure(FluidStack actual, int amount) {
        require(amount == 0 ? actual.isEmpty() : FluidStack.matches(actual, ShelterInlet.pure(amount)),
                "expected " + amount + " Pure, found " + actual);
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }
}
