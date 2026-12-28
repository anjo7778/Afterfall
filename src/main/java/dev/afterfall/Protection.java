package dev.afterfall;

/** Armor points absorb part of a hit. Excess force passes through a breaking plate. */
final class Protection {
    enum Stage { DESTROYED, COMPROMISED, DAMAGED, INTACT }
    record Hit(float damage, int remaining) {}

    static Stage stage(int points, int max) {
        if (points <= 0 || max <= 0) return Stage.DESTROYED;
        if (points * 3 <= max) return Stage.COMPROMISED;
        if (points * 3 <= max * 2) return Stage.DAMAGED;
        return Stage.INTACT;
    }

    static Hit hit(float damage, int points, int max, boolean piercing, boolean heavy) {
        float coverage = switch (stage(points, max)) {
            case INTACT -> .90F;
            case DAMAGED -> .70F;
            case COMPROMISED -> .40F;
            case DESTROYED -> 0F;
        };
        if (piercing) coverage *= .45F;
        float wear = heavy ? 1.75F : 1F;
        float absorbed = Math.min(points / wear, damage * coverage);
        return new Hit(damage - absorbed, Math.max(0, points - (int) Math.ceil(absorbed * wear)));
    }

    private Protection() {}
}
