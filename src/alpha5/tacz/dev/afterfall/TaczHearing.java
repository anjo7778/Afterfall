package dev.afterfall;

import com.tacz.guns.api.event.common.GunFireEvent;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;

/**
 * Lets Afterfall's zombies hear TaCZ guns. Only listens, so TaCZ keeps its own firing, sounds, screens and animations.
 *
 * <p>Isolated check only, nothing registers it in a playable build. Whether GunFireEvent fires once per bullet or per
 * trigger pull is not known yet. Repeated reports are harmless, because ZombieHearing limits noises and new routes.
 */
final class TaczHearing {
    /** Same range as an explosion and as the Point Blank trial. Does not consider silencers. */
    static final int RANGE = 24;

    private TaczHearing() {}

    static void fired(GunFireEvent event) {
        source(event).ifPresent(point ->
                ZombieHearing.investigate((ServerLevel) event.getShooter().level(), point, RANGE));
    }

    /** Where to look for the shooter, or empty if zombies ignore this shot. The rules match Afterfall's other noises. */
    static Optional<Vec3> source(GunFireEvent event) {
        var shooter = event.getShooter();
        // In single-player the client reports the same shot in the same JVM.
        if (event.getLogicalSide() != LogicalSide.SERVER || !(shooter.level() instanceof ServerLevel level)
                || level.dimension() != Level.OVERWORLD || !AfterfallConfig.ALPHA1_OUTBREAK.get()
                || !AfterfallConfig.ALPHA5_LOGISTICS.get() || ModList.get().isLoaded("zombieawareness")
                || shooter instanceof Player player && (player.isCreative() || player.isSpectator())) return Optional.empty();
        return Optional.of(shooter.position());
    }
}
