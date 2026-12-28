package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.util.AttachmentDataUtils;
import com.tacz.guns.util.time.GunTime;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;

/** Optional single-player trial. No registration, targeting, drawing, reload or sound generation. */
public final class SoldierFire {
    private static final ResourceLocation AUG = ResourceLocation.fromNamespaceAndPath("tacz", "aug");

    private SoldierFire() {}

    @FunctionalInterface
    public interface Authority {
        /** Read current server assignment, issue and combat permission. Return the owning UUID or null to refuse. */
        UUID ownerOf(Responder soldier, ItemStack issued);

        /** Read only. A grant alone cannot attest that the live pair finished preparation. */
        default boolean preparedFor(Responder soldier, ItemStack issued) { return false; }
    }

    /** One synchronous trigger. Empty means not attempted. Even SUCCESS can precede a cancelled firing cycle. */
    public static Optional<ShootResult> tryShoot(Responder soldier, ItemStack issued, Authority authority,
                                                  float pitch, float yaw) {
        if (!Boolean.getBoolean("afterfall.soldierFire") || soldier == null || issued == null || authority == null
                || !Float.isFinite(pitch) || Math.abs(pitch) > 90 || !Float.isFinite(yaw)
                || !(soldier.level() instanceof ServerLevel level)) return Optional.empty();
        var server = level.getServer();
        if (!server.isSameThread() || !server.isSingleplayer() || server.isPublished()
                || server.getPlayerList().getPlayerCount() != 1 || level != server.overworld()
                || ModList.get().isLoaded("taczmagazines") || !ready(level, soldier, issued)) return Optional.empty();

        var id = authority.ownerOf(soldier, issued);
        var owner = id == null ? null : server.getPlayerList().getPlayer(id);
        if (owner == null || !owner.isAlive() || owner.isRemoved() || level.getEntity(id) != owner
                || !server.isSingleplayerOwner(owner.getGameProfile()) || owner.connection == null
                || !owner.connection.getConnection().isMemoryConnection()
                || owner.gameMode.getGameModeForPlayer() != GameType.SURVIVAL
                || !authority.preparedFor(soldier, issued) || !ready(level, soldier, issued)) return Optional.empty();

        var gun = IGun.getIGunOrNull(issued);
        if (gun == null || !AUG.equals(gun.getGunId(issued)) || gun.getFireMode(issued) != FireMode.SEMI
                || gun.useInventoryAmmo(issued) || gun.useDummyAmmo(issued)) return Optional.empty();
        var index = TimelessAPI.getCommonGunIndex(AUG);
        if (index.isEmpty() || index.get().getGunData().getReloadData().isInfinite()) return Optional.empty();
        int mag = gun.getCurrentAmmoCount(issued);
        if (mag < 0 || mag > AttachmentDataUtils.getAmmoCountWithAttachment(issued, index.get().getGunData())
                || (mag == 0 && !gun.hasBulletInBarrel(issued))) return Optional.empty();

        var op = IGunOperator.fromLivingEntity(soldier);
        if (op.getCacheProperty() == null || !op.needCheckAmmo() || !op.consumesAmmoOrNot()
                || op.getSynReloadState().getStateType().isReloading()) return Optional.empty();
        return Optional.of(op.shoot(() -> pitch, () -> yaw, GunTime.nowMillis() - op.getDataHolder().baseTimestamp));
    }

    private static boolean ready(ServerLevel level, Responder soldier, ItemStack issued) {
        return soldier.role == Responder.Role.SOLDIER && soldier.getType() == Responder.Role.SOLDIER.type.get()
                && level.getEntity(soldier.getUUID()) == soldier && level.getEntity(soldier.getId()) == soldier
                && soldier.onDuty() && issued == soldier.getMainHandItem() && issued.getCount() == 1;
    }
}
