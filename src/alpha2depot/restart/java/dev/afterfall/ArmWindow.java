package dev.afterfall;

/** Four boots only when requested by the dedicated hosted case. */
final class ArmWindow {
    static final boolean ENABLED = "true".equals(System.getenv("AF_ARM_WINDOW"));

    static boolean mustStayLocked(String phase, boolean obstructed, boolean collected) {
        return ENABLED && !collected && (obstructed || phase.equals("settle") || phase.equals("release"));
    }
}