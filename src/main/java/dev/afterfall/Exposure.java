package dev.afterfall;

/** The chance is conditional on a damaging hit reaching the selected body region. */
enum Exposure {
    SCRATCH(3), DEEP_SCRATCH(15), BITE(100), BLOOD(10);

    private final int percent;

    Exposure(int percent) {
        this.percent = percent;
    }

    // Retain a chance of penetration. A fully blocked hit never reaches this roll.
    int risk(int durability, int maximum) {
        if (maximum <= 0 || durability <= 0) return percent;
        double coverage = Math.min(1.0, (double) durability / maximum);
        return (int) Math.ceil(percent * (1.0 - 0.75 * coverage));
    }
}
