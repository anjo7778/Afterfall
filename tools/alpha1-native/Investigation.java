package dev.afterfall;

/** One temporary claim on the vanilla navigator, local to that navigator and never serialized. */
public interface Investigation {
    void afterfall$claim();
    boolean afterfall$owns();
    void afterfall$release();
    boolean afterfall$pending();
}
