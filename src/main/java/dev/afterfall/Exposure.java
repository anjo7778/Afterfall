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
        // Round protection down, equivalently rounding residual risk up.
        // Floating point can give 56% instead of 55% on a bite at 3/5 durability.
        long protection = 3L * percent * Math.min(durability, maximum) / (4L * maximum);
        return percent - (int) protection;
    }
}
