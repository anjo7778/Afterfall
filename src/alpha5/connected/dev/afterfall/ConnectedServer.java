package dev.afterfall;

import static dev.afterfall.LogisticsTrial.require;

import com.vicmatskiv.pointblank.item.GunItem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class ConnectedServer {
    private static final int PASS = Integer.getInteger("afterfall.link", 0);
    private static final Path IDENTITY = Path.of("identity.txt");
    private static Zombie listener;
    private static int ticks, stable;
    private static boolean unpacked, loaded, verified;

    @SubscribeEvent
    public static void useMagazine(PlayerInteractEvent.RightClickItem event) {
        Player player = event.getEntity();
        var inventory = player.getInventory();
        if (PASS != 1 || !event.getItemStack().is(TrialMagazine.item)
                || inventory.getItem(Armory.MAGAZINE) != event.getItemStack()) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);
        if (unpacked || !inventory.getItem(Armory.SUPPLY).isEmpty()) return;
        var armory = new Armory(inventory, TrialMagazine.item, BuiltInRegistries.ITEM.get(ProviderTrial.AMMO), 12);
        var rounds = armory.unpack(8);
        require(rounds.getCount() == 8, "unpack");
        inventory.setItem(Armory.SUPPLY, rounds);
        unpacked = true;
        event.setCancellationResult(InteractionResult.SUCCESS);
        System.out.println("AF5 server unpacked eight");
    }

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        if (PASS == 0) return;
        require(AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.ALPHA5_LOGISTICS.get(), "flags");
        var server = event.getServer();
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, ProviderTrial::hear);
        System.out.println("AF5 ready " + PASS);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (PASS == 0) return;
        var server = event.getServer();
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            if (verified) server.halt(false);
            return;
        }
        var player = players.getFirst();
        var level = server.overworld();
        require(!player.isCreative() && !player.isSpectator() && !player.hasPermissions(2), "Survival required");
        var ammo = BuiltInRegistries.ITEM.get(ProviderTrial.AMMO);
        if (++ticks == 1 && PASS == 1) {
            require(player.getInventory().isEmpty(), "expected fresh player");
            player.teleportTo(12.5, -60, 8.5);
            var gun = new ItemStack(BuiltInRegistries.ITEM.get(ProviderTrial.GLOCK));
            GunItem.initStackForCrafting(gun);
            GunItem.assignFreshItemStackId(gun);
            GunItem.setAmmo(gun, GunItem.getFireModeInstance(gun), 0);
            player.getInventory().setItem(0, gun);
            player.getInventory().setItem(Armory.MAGAZINE, new ItemStack(TrialMagazine.item));
            player.getInventory().setItem(Armory.SUPPLY, new ItemStack(ammo, 11));
            require(new Armory(player.getInventory(), TrialMagazine.item, ammo, 12).fill(11) == 11, "magazine fill");
            listener = EntityType.HUSK.create(level);
            listener.moveTo(3.5, -60, 8.5);
            listener.setPersistenceRequired();
            listener.goalSelector.removeAllGoals(goal -> true);
            listener.targetSelector.removeAllGoals(goal -> true);
            require(level.addFreshEntity(listener), "spawn listener");
            Files.writeString(IDENTITY, player.getUUID() + "/" + GunItem.getItemStackId(gun));
        }
        var gun = player.getInventory().getItem(Armory.EQUIPMENT);
        require(gun.is(BuiltInRegistries.ITEM.get(ProviderTrial.GLOCK)), "missing Glock");
        int rounds = GunItem.getAmmo(gun, GunItem.getFireModeInstance(gun));
        int loose = player.getInventory().countItem(ammo);
        var shell = player.getInventory().getItem(Armory.MAGAZINE);
        require(shell.is(TrialMagazine.item) && shell.getCount() == 1, "missing magazine");
        var contents = shell.get(DataComponents.CONTAINER).stream().toList();
        require(contents.size() == 1 && contents.getFirst().is(ammo)
                && contents.getFirst().getCount() == (PASS == 1 && !unpacked ? 11 : 3), "magazine contents");
        if (ticks % 100 == 0) System.out.println("AF5 server tick=" + ticks + " rounds=" + rounds + " loose=" + loose);
        require(ticks < 1800, "client timeout");
        if (PASS == 1 && !loaded && rounds == 8) {
            require(unpacked && loose == 0 && ProviderTrial.sounds == 0 && listener.getNavigation().isDone(), "reload baseline");
            loaded = true;
            System.out.println("AF5 server loaded eight");
        }
        if (PASS == 1 && stable == 0 && rounds == 7) {
            require(loaded && listener.getTarget() == null && !listener.getNavigation().isDone(), "investigation");
        }
        if (PASS == 1 && !loaded) return;
        if (PASS == 1 && rounds == 8 && stable == 0) return;
        require(rounds == 7 && loose == 0 && ProviderTrial.sounds == (PASS == 1 ? 1 : 0)
                && ProviderTrial.routes == ProviderTrial.sounds, "shot or restart");
        if (++stable == 40) {
            require(Files.readString(IDENTITY).equals(player.getUUID() + "/" + GunItem.getItemStackId(gun)), "identity");
            verified = true;
            System.out.println("AF5 server PASS " + PASS + " rounds=7 magazine=3 sounds=" + ProviderTrial.sounds
                    + " paths=" + ProviderTrial.routes);
            player.sendSystemMessage(Component.literal("AF5 verified " + PASS));
        }
    }
}
