package dev.afterfall;

import java.util.Locale;
import net.minecraft.util.RandomSource;

enum Strain {
    WALKER(1, 0, .21, 3, 0),
    FRESH(1, 0, .31, 3, 0),
    STALKER(4, 1, .26, 4, 0),
    SCREAMER(6, 1, .23, 2, 0),
    LISTENER(10, 1, .32, 6, 0),
    CRAWLER(12, 1, .19, 3, 0),
    BRUTE(18, 2, .18, 9, 0),
    SPORE_CARRIER(25, 2, .17, 3, 0),
    NIGHT_HUNTER(35, 2, .34, 6, 0),
    OVERGROWN(60, 3, .16, 9, 28),
    FALLEN_SOLDIER(1, 1, .22, 4, 0),
    RIOT_INFECTED(6, 1, .19, 4, 0),
    THICKSKULL(12, 2, .23, 5, 22),
    CRUSTBORN(20, 2, .20, 5, 30),
    BULWARK(35, 3, .14, 10, 40),
    ELDER(60, 3, .19, 8, 54);

    final int day, tier, shell;
    final double speed, attack;

    Strain(int day, int tier, double speed, double attack, int shell) {
        this.day = day;
        this.tier = tier;
        this.speed = speed;
        this.attack = attack;
        this.shell = shell;
    }

    String key() { return name().toLowerCase(Locale.ROOT); }
    boolean heavy() { return this == BRUTE || this == BULWARK || this == OVERGROWN || this == ELDER; }
    int naturalLevel() {
        return switch (this) {
            case THICKSKULL -> 3;
            case OVERGROWN, CRUSTBORN -> 4;
            case BULWARK -> 5;
            case ELDER -> 6;
            default -> 0;
        };
    }
    boolean plated() { return this == BULWARK || this == ELDER || this == OVERGROWN; }

    static Strain parse(String key) {
        for (var strain : values()) if (strain.key().equals(key)) return strain;
        return WALKER;
    }

    static Strain choose(long day, boolean night, boolean underground, boolean wet, RandomSource random) {
        int roll = random.nextInt(100);
        int tier = roll < 75 ? 0 : roll < 90 ? 1 : roll < 98 ? 2 : 3;
        Strain result = null;
        int total = 0;
        for (var type : values()) {
            if (type.tier != tier || type.day > day || type == NIGHT_HUNTER && !night) continue;
            int weight = underground && (type == LISTENER || type == CRAWLER || type == ELDER)
                    || wet && (type == CRUSTBORN || type == SPORE_CARRIER || type == OVERGROWN) ? 3 : 1;
            total += weight;
            if (random.nextInt(total) < weight) result = type;
        }
        return result == null ? WALKER : result;
    }
}
