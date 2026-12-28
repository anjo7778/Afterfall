package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.EntityKineticBullet;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Two prescribed server-side single shots in a disposable world. No player inputs, targeting or firing goal. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardKeptFire {
    private static final String WORLD = "GuardKeptFire";
    private static final ResourceLocation AUG = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_fire_check", Comparator.comparingLong(ChunkPos::toLong));
    private static final long START = System.nanoTime();
    private enum Stage { TITLE, START, LOAD, DRAW, RELOAD, SECOND_DRAW, FIRE, SETTLE, QUIT, CLOSED }
    private static volatile Stage stage = Stage.TITLE;
    private static int ticks, init, draw, reload, pulls, posts, lookups, denials, admitted, idle, shot = 1;
    private static boolean deniedBusy, sawDraw;
    private static UUID owner;
    private static BlockPos bell, observer;
    private static ChunkPos chunk;
    private static Responder guard;
    private static Issue current, retired;
    private static EntityKineticBullet bullet;
    private static UUID firstBullet;
    private static PreparedGuns guns;
    private static KeptReloadWeapon kept;

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_KEPT ERROR " + reason + " shot=" + shot + " stage=" + stage);
    }

    // Synthetic server assignment. Neither callback can draw, reload, grant permission or replay a trigger.
    private record Issue(Responder actor, ItemStack gun) implements SoldierFire.Authority {
        public UUID ownerOf(Responder r, ItemStack stack) {
            return this == current && r == actor && stack == gun && r.assignedTo(bell) ? owner : null;
        }
        public boolean preparedFor(Responder r, ItemStack stack) {
            lookups++;
            return r.getMainHandItem() == stack && kept.ready(r);
        }
    }

    // Count calls at the sole TaCZ boundary. Neither the grant nor the fire path prepares a gun.
    private static final PreparedGuns.Access COUNTED = new PreparedGuns.Access() {
        public Object operator(Responder r) { return PreparedGuns.TACZ.operator(r); }
        public Object data(Responder r) { return PreparedGuns.TACZ.data(r); }
        public void initialData(Responder r) {
            check(r == guard && ++init == shot, "reinitialized");
            PreparedGuns.TACZ.initialData(r);
        }
        public void draw(Responder r) {
            check(r == guard && ++draw == shot, "redrawn");
            PreparedGuns.TACZ.draw(r);
        }
    };

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        check(System.nanoTime() - START < 420_000_000_000L, "timeout");
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) {
            check(mc.level == null && mc.getSingleplayerServer() == null, "unexpected world");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            stage = Stage.START;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7213L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (stage == Stage.QUIT) {
            stage = Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_KEPT PASS init={} draw={} reload={} paid={} projectiles={} denials={} requests={}/{}",
                    init, draw, reload, posts, admitted, denials, NpcShot.requests, ShotListener.staffRequests);
            mc.stop();
        }
    }

    private static GuardWeapon selected() {
        var found = GuardWeapon.of(guard).orElseThrow();
        check(GuardWeapon.KNOWN.size() == 1 && found == kept, "wrong or duplicate adapter");
        return found;
    }

    private static void spawn(ServerLevel level) {
        check(GuardWeapon.KNOWN.isEmpty(), "unexpected existing registrar");
        guns = new PreparedGuns(COUNTED);
        kept = new KeptReloadWeapon(guns);
        GuardWeapon.KNOWN.add(kept);
        kept.listen();
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(bell.offset(0, 0, 3).getBottomCenter());
        guard.station(bell);
        var data = TimelessAPI.getCommonGunIndex(AUG).orElseThrow().getGunData();
        var gun = GunItemBuilder.create().setId(AUG).setFireMode(FireMode.SEMI)
                .setAmmoCount(2).setAmmoInBarrel(true).build();
        guard.setItemSlot(EquipmentSlot.MAINHAND, gun);
        guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(28).build());
        check(level.addFreshEntity(guard) && guard.onDuty() && !NpcShot.isGunner(guard)
                && selected().gun(guard).orElseThrow().capacity() == 30 && GuardRoute.rounds(gun) == 3, "initial issue");
        current = new Issue(guard, gun);
        denied(gun, current, 1);
        prepare();
        stage = Stage.DRAW;
    }

    private static void prepare() {
        var level = (ServerLevel) guard.level();
        var stack = current.gun();
        check(level.getServer().isSameThread() && level.isPositionEntityTicking(guard.blockPosition())
                && level.getEntity(guard.getUUID()) == guard && level.getEntity(guard.getId()) == guard
                && guard.onDuty() && current.ownerOf(guard, stack) != null && guard.getMainHandItem() == stack
                && selected() == kept && !IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()
                && kept.prepare(guard) && guns.preparedFor(guard, stack) && !kept.ready(guard), "bad preparation");
        denied(stack, current, 1);
        sawDraw = false;
        ticks = 0;
    }

    private static void denied(ItemStack stack, Issue grant, int reads) {
        int before = lookups, loaded = GuardRoute.rounds(guard.getMainHandItem()), calls = draw;
        check(SoldierFire.tryShoot(guard, stack, grant, 80f, 0f).isEmpty() && lookups == before + reads
                && calls == draw && init == draw && pulls == posts && NpcShot.requests == posts
                && ShotListener.staffRequests == posts && GuardRoute.rounds(guard.getMainHandItem()) == loaded,
                "refusal changed gun, operator or hearing");
        denials++;
    }

    private static void swap() {
        retired = current;
        current = null;
        var copy = retired.gun().copy();
        guard.setItemSlot(EquipmentSlot.MAINHAND, copy);
        check(copy != retired.gun() && ItemStack.matches(copy, retired.gun()) && guard.getMainHandItem() == copy
                && !kept.ready(guard) && !guns.preparedFor(guard, copy), "inherited old draw");
        denied(retired.gun(), retired, 0);
        denied(copy, retired, 0);
        current = new Issue(guard, copy);
        prepare();
        stage = Stage.SECOND_DRAW;
    }

    @SubscribeEvent
    public static void reloading(GunReloadEvent e) {
        if (e.getLogicalSide() == LogicalSide.SERVER)
            check(stage == Stage.RELOAD && e.getEntity() == guard && ++reload == 1, "unexpected reload");
    }

    @SubscribeEvent
    public static void pull(GunShootEvent e) {
        if (e.getLogicalSide() == LogicalSide.SERVER)
            check(e.getShooter() == guard && ++pulls == shot && stage == Stage.FIRE, "unexpected trigger");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent e) {
        if (e.getLevel() instanceof ServerLevel && e.getEntity() instanceof EntityKineticBullet b) {
            check(bullet == null && b.getOwner() == guard && !b.getUUID().equals(firstBullet), "extra or foreign bullet");
            bullet = b;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void paid(GunFirePostEvent e) {
        if (e.getLogicalSide() != LogicalSide.SERVER) return;
        var level = (ServerLevel) guard.level();
        check(++posts == shot && pulls == posts && e.getShooter() == guard && e.getGunItemStack() == current.gun()
                && GuardRoute.rounds(current.gun()) == 31 - shot && bullet != null && !bullet.isRemoved()
                && bullet.getOwner() == guard && level.getEntity(bullet.getId()) == bullet
                && level.getEntity(bullet.getUUID()) == bullet, "post, debit or admitted projectile mismatch");
        admitted++;
        ShotListener.audit.observe(e, true, NpcShot.requests, ShotListener.staffRequests);
    }

    private static void single() {
        var stack = current.gun();
        check(kept.ready(guard) && reload == 1 && posts == shot - 1 && pulls == posts && bullet == null
                && GuardRoute.rounds(stack) == 32 - shot && guard.getOffhandItem().isEmpty(), "not ready to fire");
        int before = lookups;
        stage = Stage.FIRE;
        check(SoldierFire.tryShoot(guard, stack, current, 80f, 0f).orElseThrow() == ShootResult.SUCCESS
                && lookups == before + 1, "single refused");
        stage = Stage.SETTLE;
        ticks = 0;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.QUIT || stage == Stage.CLOSED) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        check(level.getSeed() == 7213L && level.players().size() == 1 && !player.hasPermissions(1)
                && ++ticks < 600, "world or deadline");
        if (stage == Stage.START) {
            if (player.tickCount < 60 || !player.onGround()) return;
            owner = player.getUUID();
            observer = player.blockPosition();
            // Keep the server-only adapter maps away from any client copy of this responder.
            chunk = new ChunkPos(observer.offset(320, 0, 0));
            bell = new BlockPos(chunk.getMinBlockX() + 8, observer.getY(), chunk.getMinBlockZ() + 8);
            level.getChunkSource().addRegionTicket(TICKET, chunk, 2, chunk);
            stage = Stage.LOAD;
            return;
        }
        check(owner.equals(player.getUUID()) && observer.equals(player.blockPosition()), "owner changed or moved");
        if (stage == Stage.LOAD) {
            if (level.areEntitiesLoaded(chunk.toLong()) && level.isPositionEntityTicking(bell)) spawn(level);
            return;
        }
        var stack = current.gun();
        var op = IGunOperator.fromLivingEntity(guard);
        boolean busy = op.getSynReloadState().getStateType().isReloading();
        check(guard.onDuty() && guard.getTarget() == null && GuardRoute.eligible(guard, stack)
                && selected() == kept && guns.size() == 1 && guns.preparedFor(guard, stack)
                && draw == shot && init == shot && (!busy || !kept.ready(guard)), "binding or readiness");
        check(GuardRoute.rounds(stack) + guard.getOffhandItem().getCount() + posts == 31
                && (retired == null || GuardRoute.rounds(retired.gun()) == 30), "round balance");
        if (stage == Stage.DRAW || stage == Stage.SECOND_DRAW) {
            if (op.getSynDrawCoolDown() > 0) {
                check(!kept.ready(guard), "ready while drawing");
                sawDraw = true;
            }
            if (ticks < 100) return;
            check(sawDraw && kept.ready(guard) && !busy && op.getCacheProperty() != null, "draw not observed");
            if (stage == Stage.DRAW) {
                stage = Stage.RELOAD;
                ticks = 0;
            } else {
                check(!current.preparedFor(guard, retired.gun()), "ready for a different gun");
                denied(retired.gun(), current, 0);
                denied(stack, retired, 0);
                LogUtils.getLogger().info("AF_KEPT SWAP oldStack=denied oldGrant=denied newReady=true draws={}", draw);
                single();
            }
        } else if (stage == Stage.RELOAD) {
            if (busy && !deniedBusy) {
                denied(stack, current, 1);
                deniedBusy = true;
            }
            if (!guard.getOffhandItem().isEmpty()) {
                selected().reload(guard);
                return;
            }
            if (busy || !kept.ready(guard)) {
                idle = 0;
                return;
            }
            if (++idle < 20) return;
            check(deniedBusy && reload == 1 && GuardRoute.rounds(stack) == 31, "missed reload");
            LogUtils.getLogger().info("AF_KEPT LOAD adapters=1 reloads=1 busy=denied rounds=31");
            single();
        } else if (stage == Stage.SETTLE && ticks >= 40) {
            check(pulls == shot && posts == shot && bullet != null && reload == 1 && !busy
                    && ShotListener.audit.matches(shot, shot, NpcShot.requests, ShotListener.staffRequests, admitted, shot)
                    && NpcShot.searches == shot && ShotListener.staffSearches == shot, ShotListener.audit.summary());
            LogUtils.getLogger().info("AF_KEPT SHOT paid={} left={} {}", posts, GuardRoute.rounds(stack), ShotListener.audit.summary());
            if (shot == 1) {
                firstBullet = bullet.getUUID();
                bullet = null;
                shot++;
                swap();
            } else {
                check(denials == 8 && GuardWeapon.KNOWN.remove(kept) && GuardWeapon.of(guard).isEmpty(), "cleanup");
                kept.close();
                check(guns.size() == 0, "preparation leaked");
                level.getChunkSource().removeRegionTicket(TICKET, chunk, 2, chunk);
                stage = Stage.QUIT;
            }
        }
    }
}
