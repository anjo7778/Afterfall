package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.level.storage.LevelResource;

/** Test the public COMMON setting and a synthetic hook before any city entities are sampled. */
final class SunControl {
    static void verify(ServerLevel level) {
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        requireFalseFile(root.resolve("serverconfig/afterfall-common.toml"));
        requireFalseFile(Path.of("defaultconfigs/afterfall-common.toml"));
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        if (!flag.get()) throw new IllegalStateException("AF_CITY common opt-in lost");
        var zombie = new Zombie(EntityType.ZOMBIE, level) {
            boolean sensitive() { return isSunSensitive(); }
        };
        var villager = new ZombieVillager(EntityType.ZOMBIE_VILLAGER, level) {
            boolean sensitive() { return isSunSensitive(); }
        };
        if (!zombie.sensitive() || !villager.sensitive()) throw new IllegalStateException("AF_CITY invalid controls");
        zombie.addTag("afterfall.ci.unspawned");
        villager.addTag("afterfall.ci.unspawned");
        if (zombie.sensitive() || villager.sensitive()) throw new IllegalStateException("AF_CITY missing synthetic hook");
        try {
            flag.set(false);
            if (!zombie.sensitive() || !villager.sensitive()) throw new IllegalStateException("AF_CITY opt-out failed");
        } finally {
            flag.set(true);
        }
        if (zombie.sensitive() || villager.sensitive()) throw new IllegalStateException("AF_CITY opt-in restore failed");
        LogUtils.getLogger().info("AF_CITY CONFIG common=true world=false defaults=false unspawned=2 toggle=on-off-on");
    }

    private static void requireFalseFile(Path path) {
        try {
            if (!Files.readString(path).trim().equals("alpha1Outbreak = false")) {
                throw new IllegalStateException("AF_CITY conflicting setting absent");
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
