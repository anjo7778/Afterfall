package dev.afterfall;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

/** Integrated owner inventory only. No input events or player movement. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class OwnerDelivery {
    private static final String WORLD = "MeterLab";
    private static final String PHASE = System.getProperty("afterfall.ownerBoot");
    private static boolean opened;
    private static boolean ran;
    private static volatile boolean done;

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_OWNER failed " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (done) {
            done = false;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
            return;
        }
        if (opened || mc.getOverlay() != null || !(mc.screen instanceof TitleScreen title)) return;
        String observation = System.getenv("AF_OBSERVATION");
        var dir = Path.of(System.getenv("RUNNER_TEMP"), "inlet-owner" + (observation == null ? "" : "-" + observation));
        require("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("AF_OWNER"))
                && mc.gameDirectory.toPath().toAbsolutePath().normalize().equals(dir)
                && Path.of("").toAbsolutePath().normalize().equals(dir), "scope");
        opened = true;
        System.out.println("AF_OWNER opening " + PHASE);
        if ("debit".equals(PHASE)) {
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.PEACEFUL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7211L, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else mc.createWorldOpenFlows().openWorld(WORLD, () -> require(false, "cancelled"));
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (ran || server.getPlayerList().getPlayers().isEmpty()) return;
        var player = server.getPlayerList().getPlayers().getFirst();
        if (player.tickCount < 60) return;
        require(server == Minecraft.getInstance().getSingleplayerServer() && !server.isDedicatedServer()
                && server.getPlayerCount() == 1 && server.isSingleplayerOwner(player.getGameProfile())
                && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "owner");
        ran = true;
        boolean pending = "true".equals(System.getenv("AF_PENDING"));
        AfterfallConfig.ALPHA2_UTILITIES.set(!pending || PHASE.equals("debit"));
        var trial = new Trial(player);
        if ("true".equals(System.getenv("AF_FENCE"))) new InletFence(trial).run(PHASE);
        else if (pending) new PendingBottle(trial).run(PHASE);
        else trial.run();
        AfterfallConfig.ALPHA2_UTILITIES.set(false);
        done = true;
    }

    static final class Trial {
        final ServerPlayer player;
        final BlockPos pos;
        final ShelterInlet inlet;
        final CompoundTag receipt;
        final MunicipalWater ledger;
        final District district;
        final ItemStack bottle = ThirstWasTaken2.pureBottle();

        Trial(ServerPlayer owner) {
            player = owner;
            var level = player.serverLevel();
            receipt = player.getPersistentData();
            boolean fresh = PHASE.equals("debit");
            require(!bottle.isEmpty(), "provider");
            if (fresh) {
                require(player.getInventory().isEmpty(), "initial inventory");
                receipt.putLong("Inlet", player.blockPosition().east(2).asLong());
                receipt.putUUID("Meter", UUID.randomUUID());
                receipt.putInt("Delivered", 0);
            }
            require(receipt.contains("Inlet", 4) && receipt.hasUUID("Meter")
                    && receipt.contains("Delivered", 3), "owner record");
            pos = BlockPos.of(receipt.getLong("Inlet"));
            ledger = MunicipalWater.get(level.getDataStorage());
            district = District.at(pos.getX(), pos.getZ());
            require(level.hasChunkAt(pos), "unloaded");
            if (fresh) {
                require(level.isEmptyBlock(pos), "occupied");
                level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
            }
            inlet = (ShelterInlet) level.getBlockEntity(pos);
            if (fresh) {
                require(inlet.receiveEnergy(750, false) == 750
                        && ledger.transfer(district, District.Stage.OPEN, inlet) == 750
                        && inlet.receiveEnergy(125, false) == 125, "seed");
                data().putUUID("Meter", id());
                data().putUUID("Owner", player.getUUID());
                data().putInt("Requested", 1);
                data().putInt("Applied", 0);
                inlet.setChanged();
                var inv = player.getInventory();
                inv.setItem(0, new ItemStack(Items.GLASS_BOTTLE, 3));
                inv.setItem(1, new ItemStack(Items.IRON_INGOT));
                inv.setItem(2, new ItemStack(Items.IRON_INGOT));
                inv.setItem(3, new ItemStack(Items.IRON_INGOT, 62));
                for (int i = 4; i < 36; i++) inv.setItem(i, new ItemStack(Items.STONE, 64));
                inv.setChanged();
            }
        }

        CompoundTag data() { return inlet.getPersistentData(); }
        UUID id() { return receipt.getUUID("Meter"); }

        void check(int request, int applied, int delivered, int free) {
            var inv = player.getInventory();
            require(data().getUUID("Owner").equals(player.getUUID()) && data().getUUID("Meter").equals(id())
                    && data().getInt("Requested") == request && data().contains("Applied", 3)
                    && data().getInt("Applied") == applied && receipt.getInt("Delivered") == delivered, "binding");
            require(inlet.getEnergyStored() == 125 && ledger.remaining(district) == 7250
                    && inlet.saveWithFullMetadata(player.registryAccess()).getInt("PureMb") == 750 - applied * 250, "balance");
            require(inv.selected == 0 && ItemStack.matches(player.getMainHandItem(),
                    new ItemStack(Items.GLASS_BOTTLE, 3 - delivered)), "glass");
            for (int i = 1; i <= 2; i++) {
                var wanted = i <= delivered ? bottle : i == free ? ItemStack.EMPTY : new ItemStack(Items.IRON_INGOT);
                require(ItemStack.matches(inv.getItem(i), wanted), "bottle slot " + i);
            }
            require(ItemStack.matches(inv.getItem(3), new ItemStack(Items.IRON_INGOT, 62 + delivered + (free == 0 ? 0 : 1))), "iron");
            for (int i = 4; i < 36; i++) require(ItemStack.matches(inv.getItem(i), new ItemStack(Items.STONE, 64)), "stone");
            for (int i = 36; i < inv.getContainerSize(); i++) require(inv.getItem(i).isEmpty(), "extra slot");
            require(player.serverLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(6)).isEmpty(), "spill");
        }

        void use() {
            var level = player.serverLevel();
            var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.WEST, pos, false);
            level.getBlockState(pos).useItemOn(player.getMainHandItem(), level, player, InteractionHand.MAIN_HAND, hit);
        }

        void open(int slot) {
            var inv = player.getInventory();
            require(inv.removeItem(slot, 1).is(Items.IRON_INGOT), "blocker");
            inv.getItem(3).grow(1);
            inv.setChanged();
        }

        boolean repair(UUID token, int n) {
            if (!id().equals(token) || !data().getUUID("Meter").equals(token)
                    || !data().getUUID("Owner").equals(player.getUUID()) || data().getInt("Requested") != n) return false;
            if (data().contains("TrialHold")) return false;
            if ("true".equals(System.getenv("AF_PENDING")) && !new PendingBottle(this).authorize()) return false;
            int a = data().getInt("Applied"), d = receipt.getInt("Delivered");
            if (a == n && d == n - 1 && player.getInventory().getFreeSlot() == n) {
                check(n, a, d, n);
                player.getMainHandItem().shrink(1);
                player.getInventory().setItem(n, bottle.copy());
                player.getInventory().setChanged();
                receipt.putInt("Delivered", n);
            } else if (a == n - 1 && d == n) {
                check(n, a, d, 0);
                var port = player.serverLevel().getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
                require(FluidStack.matches(port.drain(250, IFluidHandler.FluidAction.EXECUTE), ShelterInlet.pure(250)), "debit");
                data().putInt("Applied", n);
                inlet.setChanged();
            } else return false;
            return true;
        }

        void flush() {
            require(player.serverLevel().getServer().saveEverything(true, true, true), "flush");
        }

        void finish(int status) {
            try {
                Files.writeString(Path.of("proof-" + PHASE), PHASE, StandardOpenOption.CREATE_NEW);
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
            if (status != 0) Runtime.getRuntime().halt(status);
        }

        void run() {
            var inv = player.getInventory();
            switch (PHASE) {
                case "debit" -> {
                    check(1, 0, 0, 0);
                    use();
                    check(1, 0, 0, 0);
                    open(1);
                    flush();
                    use();
                    data().putInt("Applied", 1);
                    receipt.putInt("Delivered", 1);
                    check(1, 1, 1, 0);
                    // Select stale player image for the first crash.
                    inv.setItem(0, new ItemStack(Items.GLASS_BOTTLE, 3));
                    inv.setItem(1, ItemStack.EMPTY);
                    receipt.putInt("Delivered", 0);
                    inv.setChanged();
                    inlet.setChanged();
                    check(1, 1, 0, 1);
                    flush();
                    finish(86);
                }
                case "credit" -> {
                    check(1, 1, 0, 1);
                    require(!repair(UUID.randomUUID(), 1) && repair(id(), 1) && !repair(id(), 1), "first replay");
                    check(1, 1, 1, 0);
                    use();
                    check(1, 1, 1, 0);
                    open(2);
                    data().putInt("Requested", 2);
                    inlet.setChanged();
                    flush();
                    var before = inlet.saveWithFullMetadata(player.registryAccess()).copy();
                    use();
                    data().putInt("Applied", 2);
                    receipt.putInt("Delivered", 2);
                    check(2, 2, 2, 0);
                    // Select stale machine image for the second crash.
                    inlet.loadWithComponents(before, player.registryAccess());
                    inlet.setChanged();
                    check(2, 1, 2, 0);
                    flush();
                    finish(87);
                }
                case "resume" -> {
                    check(2, 1, 2, 0);
                    require(!repair(id(), 1) && repair(id(), 2), "second replay");
                }
                case "verify" -> { }
                default -> throw new IllegalStateException("phase");
            }
            check(2, 2, 2, 0);
            for (int n = 0; n <= 3; n++) require(!repair(id(), n), "repeat");
            check(2, 2, 2, 0);
            flush();
            System.out.println("AF_OWNER PASS " + PHASE + " bottles=2 glass=1 water=250 fe=125 reserve=7250");
            finish(0);
        }
    }
}
