package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Surveyed resource and crafting check in a fresh normal world. Travel and mining delays are skipped. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class SurvivalInlet {
    private static SurvivalInlet run;
    private final ServerLevel world;
    private final FakePlayer player;
    private final ChunkPos start;
    private final BlockPos table;
    private final List<BlockPos> sites = new ArrayList<>();
    private CraftingMenu bench;
    private Item wood;
    private int tick;

    private SurvivalInlet(ServerLevel world) {
        this.world = world;
        player = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "inlet-survival"));
        player.setGameMode(GameType.SURVIVAL);
        require(!player.isCreative() && player.getInventory().isEmpty(), "expected empty survival inventory");
        start = new ChunkPos(world.getSharedSpawnPos());
        world.setChunkForced(start.x, start.z, true);
        findSites();
        table = sites.getFirst();
        LogUtils.getLogger().info("AF_SURVIVAL_INLET empty start={} seed={}", table, world.getSeed());
    }

    private void findSites() {
        for (int x = 2; x <= 13; x++) {
            for (int z = 2; z <= 13; z++) {
                var pos = world.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start.getBlockAt(x, 0, z));
                if (!world.getBlockState(pos.below()).isFaceSturdy(world, pos.below(), Direction.UP)
                        || !world.getBlockState(pos).canBeReplaced() || !world.getFluidState(pos).isEmpty()
                        || !world.getBlockState(pos.above()).canBeReplaced()) continue;
                sites.add(pos);
                if (sites.size() == 4) return;
            }
        }
        throw new IllegalStateException("no four dry sites in " + start + " found=" + sites);
    }

    @SubscribeEvent
    public static void step(ServerTickEvent.Post event) {
        if (Integer.getInteger("afterfall.survivalPass", 0) != 1) return;
        var server = event.getServer();
        try {
            if (run == null) run = new SurvivalInlet(server.overworld());
            run.advance();
        } catch (RuntimeException error) {
            LogUtils.getLogger().error("AF_SURVIVAL_INLET failed", error);
            server.halt(false);
        }
    }

    private void advance() {
        tick++;
        if (tick == 1) {
            harvest(s -> s.is(Blocks.OAK_LOG) || s.is(Blocks.BIRCH_LOG) || s.is(Blocks.SPRUCE_LOG)
                    || s.is(Blocks.ACACIA_LOG) || s.is(Blocks.JUNGLE_LOG) || s.is(Blocks.DARK_OAK_LOG),
                    null, s -> s.is(ItemTags.LOGS), 6, "logs");
            for (int i = 0; i < 6; i++) {
                var log = player.getInventory().items.stream().filter(s -> s.is(ItemTags.LOGS)).findFirst().orElseThrow();
                var plank = craft(player.inventoryMenu, null, log.getItem());
                if (wood == null || count(plank) > count(wood)) wood = plank;
            }
            require(count(wood) >= 11, "not enough matching planks");
            craft(player.inventoryMenu, Items.CRAFTING_TABLE, wood, wood, wood, wood);
            place(table, Items.CRAFTING_TABLE);
            bench = new CraftingMenu(1, player.getInventory(), ContainerLevelAccess.create(world, table));
            craft(bench, Items.STICK, wood, null, null, wood);
            craft(bench, Items.STICK, wood, null, null, wood);
            pick(wood, Items.WOODEN_PICKAXE);
            gather(s -> s.is(Blocks.STONE), Items.WOODEN_PICKAXE, Items.COBBLESTONE, 19);
            pick(Items.COBBLESTONE, Items.STONE_PICKAXE);
            for (int n = 1; n <= 2; n++) {
                var c = Items.COBBLESTONE;
                craft(bench, Items.FURNACE, c, c, c, c, null, c, c, c, c);
                place(sites.get(n), Items.FURNACE);
            }
            gather(s -> s.is(Blocks.COAL_ORE) || s.is(Blocks.DEEPSLATE_COAL_ORE), Items.STONE_PICKAXE, Items.COAL, 2);
            gather(s -> s.is(Blocks.IRON_ORE) || s.is(Blocks.DEEPSLATE_IRON_ORE), Items.STONE_PICKAXE, Items.RAW_IRON, 7);
            gather(s -> s.is(Blocks.COPPER_ORE) || s.is(Blocks.DEEPSLATE_COPPER_ORE), Items.STONE_PICKAXE, Items.RAW_COPPER, 2);
            gather(s -> s.is(Blocks.SAND), null, Items.SAND, 1);
            for (int i = 1; i <= 2; i++) furnace(i).setItem(1, take(Items.COAL, 1));
            furnace(1).setItem(0, take(Items.RAW_IRON, 7));
            furnace(2).setItem(0, take(Items.RAW_COPPER, 2));
            LogUtils.getLogger().info("AF_SURVIVAL_INLET crafted table, tools and furnaces, smelting 7 iron and 2 copper");
        }
        if (tick == 450) {
            collect(2, Items.COPPER_INGOT, 2);
            furnace(2).setItem(0, take(Items.SAND, 1));
        }
        if (tick == 1450) {
            collect(1, Items.IRON_INGOT, 7);
            collect(2, Items.GLASS, 1);
            pick(Items.IRON_INGOT, Items.IRON_PICKAXE);
            gather(s -> s.is(Blocks.REDSTONE_ORE) || s.is(Blocks.DEEPSLATE_REDSTONE_ORE), Items.IRON_PICKAXE, Items.REDSTONE, 2);
            int dust = count(Items.REDSTONE);
            var iron = Items.IRON_INGOT;
            var copper = Items.COPPER_INGOT;
            var inlet = ShelterInlet.BLOCK.get().asItem();
            craft(bench, inlet, iron, copper, iron, Items.REDSTONE, Items.GLASS, Items.REDSTONE, iron, copper, iron);
            require(count(inlet) == 1 && count(iron) == 0 && count(copper) == 0 && count(Items.GLASS) == 0
                    && count(Items.REDSTONE) == dust - 2, "incorrect craft debit");
            place(sites.get(3), inlet);
            var installed = (ShelterInlet) world.getBlockEntity(sites.get(3));
            require(installed != null && installed.getEnergyStored() == 0 && count(inlet) == 0, "inlet placement");
            LogUtils.getLogger().info("AF_SURVIVAL_INLET PASS placed one uncharged inlet, redstone {} -> {}", dust, count(Items.REDSTONE));
            world.getServer().halt(false);
        }
    }

    private void pick(Item material, Item result) {
        craft(bench, result, material, material, material, null, Items.STICK, null, null, Items.STICK);
    }

    private FurnaceBlockEntity furnace(int n) {
        return (FurnaceBlockEntity) world.getBlockEntity(sites.get(n));
    }

    private void collect(int n, Item item, int amount) {
        var out = furnace(n).removeItem(2, amount);
        require(out.is(item) && out.getCount() == amount && player.getInventory().add(out), "smelting " + item);
    }

    private Item craft(AbstractContainerMenu menu, Item expected, Item... parts) {
        player.setPos(table.getX(), table.getY() + 1, table.getZ());
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] != null) menu.getSlot(i + 1).set(take(parts[i], 1));
        }
        menu.clicked(0, 0, ClickType.PICKUP, player);
        var result = menu.getCarried();
        require(expected == null ? result.is(ItemTags.PLANKS) : result.is(expected), "craft " + expected + " got " + result);
        for (int i = 0; i < parts.length; i++) require(menu.getSlot(i + 1).getItem().isEmpty(), "input left");
        var item = result.getItem();
        require(player.getInventory().add(result), "full inventory");
        menu.setCarried(ItemStack.EMPTY);
        return item;
    }

    private void place(BlockPos pos, Item item) {
        player.setPos(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
        require(world.getBlockState(pos).canBeReplaced(), "blocked site " + pos);
        select(item);
        var hit = new BlockHitResult(pos.below().getCenter(), Direction.UP, pos.below(), false);
        require(player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                && world.getBlockState(pos).getBlock().asItem() == item, "place " + item);
    }

    private int count(Item item) { return player.getInventory().countItem(item); }

    private void select(Item item) {
        var inv = player.getInventory();
        int slot = item == null ? inv.getFreeSlot() : -1;
        if (item != null) {
            for (int i = 0; i < inv.items.size(); i++) if (inv.items.get(i).is(item)) slot = i;
        }
        require(slot >= 0, "missing " + item);
        var current = inv.items.get(inv.selected);
        inv.items.set(inv.selected, inv.items.get(slot));
        inv.items.set(slot, current);
    }

    private ItemStack take(Item item, int amount) {
        require(count(item) >= amount, "short " + item);
        var result = ItemStack.EMPTY;
        for (var stack : player.getInventory().items) {
            if (!stack.is(item)) continue;
            if (result.isEmpty()) result = stack.split(amount);
            else result.grow(stack.split(amount - result.getCount()).getCount());
            if (result.getCount() == amount) return result;
        }
        throw new IllegalStateException("cannot take " + item);
    }

    private void gather(Predicate<BlockState> blocks, Item tool, Item item, int amount) {
        harvest(blocks, tool, s -> s.is(item), amount, item.toString());
    }

    private void harvest(Predicate<BlockState> blocks, Item tool, Predicate<ItemStack> drops, int amount, String label) {
        for (int radius = 0; radius <= 3; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    var chunk = world.getChunk(start.x + dx, start.z + dz);
                    var found = new ArrayList<BlockPos>();
                    chunk.findBlocks(blocks, (pos, state) -> found.add(pos.immutable()));
                    for (var pos : found) {
                        if (!blocks.test(world.getBlockState(pos)) || sites.stream().anyMatch(p -> p.distSqr(pos) < 4)) continue;
                        select(tool);
                        player.setPos(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
                        require(player.hasCorrectToolForDrops(world.getBlockState(pos), world, pos)
                                && player.gameMode.destroyBlock(pos), "harvest " + pos + " " + label);
                        for (var drop : world.getEntitiesOfClass(ItemEntity.class, new AABB(pos))) {
                            drop.setNoPickUpDelay();
                            drop.playerTouch(player);
                        }
                        int total = player.getInventory().items.stream().filter(drops).mapToInt(ItemStack::getCount).sum();
                        if (total >= amount) {
                            LogUtils.getLogger().info("AF_SURVIVAL_INLET harvested {} x{} radius={}", label, total, radius);
                            return;
                        }
                    }
                }
            }
        }
        throw new IllegalStateException("missing natural resource " + label);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_SURVIVAL_INLET " + reason);
    }
}
