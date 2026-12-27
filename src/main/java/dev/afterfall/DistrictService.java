package dev.afterfall;

/** Limits are cumulative across a district's lifetime. Decline can only lower them. */
enum DistrictService {
    POLICE("police", 2, 1, 0),
    HOSPITAL("hospital", 2, 1, 0),
    MILITARY("military", 2, 2, 1);

    final String id;
    private final int open;
    private final int strained;
    private final int isolated;

    DistrictService(String id, int open, int strained, int isolated) {
        this.id = id;
        this.open = open;
        this.strained = strained;
        this.isolated = isolated;
    }

    int remaining(District.Stage stage, int spent) {
        int limit = switch (stage) {
            case OPEN -> open;
            case STRAINED -> strained;
            case ISOLATED -> isolated;
            case OFFLINE -> 0;
        };
        return Math.max(0, limit - spent);
    }
}
