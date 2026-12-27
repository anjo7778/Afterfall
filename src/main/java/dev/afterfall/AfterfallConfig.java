package dev.afterfall;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class AfterfallConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ALPHA1_OUTBREAK;
    public static final ModConfigSpec.IntValue FATIGUE_MINUTES;
    public static final ModConfigSpec.BooleanValue INFECTION;
    public static final ModConfigSpec.BooleanValue PERSONNEL;
    public static final ModConfigSpec.BooleanValue ALPHA2_UTILITIES;
    public static final ModConfigSpec.BooleanValue ALPHA3_WORLDGEN;
    public static final ModConfigSpec.BooleanValue ALPHA4_SETTLEMENTS;
    public static final ModConfigSpec.IntValue STARTING_FRIENDS;
    public static final ModConfigSpec.BooleanValue ALPHA5_LOGISTICS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.comment("Unfinished alphas stay off. Save data uses SaveVersion.CURRENT and is not a config toggle.");
        ALPHA1_OUTBREAK = builder.define("alpha1Outbreak", false);
        PERSONNEL = builder.comment("Staff inhabited village bells once per district with alpha1Outbreak enabled.")
                .define("emergencyPersonnel", false);
        INFECTION = builder.comment("Enable infection and field suppressants with alpha1Outbreak. Disabled with Contagion.")
                .define("infection", false);
        FATIGUE_MINUTES = builder
                .comment("Minutes since rest per stage. After two stages sprinting costs extra food. Use 0 to disable.")
                .defineInRange("fatigueMinutes", 20, 0, 1440);
        ALPHA2_UTILITIES = builder.define("alpha2Utilities", false);
        ALPHA3_WORLDGEN = builder.define("alpha3Worldgen", false);
        ALPHA4_SETTLEMENTS = builder
                .comment("Crouch and use an emerald with an empty offhand on a safe unemployed adult villager.",
                        "With emergency personnel active, hiring a free officer or soldier permanently vacates their post.",
                        "The first hire starts your settlement. Each successful Survival hire costs one emerald.")
                .define("alpha4Settlements", false);
        STARTING_FRIENDS = builder.comment("Starting friends for new private worlds with Alpha 4 enabled. -1 asks on arrival.")
                .defineInRange("startingFriends", StartingParty.ASK, StartingParty.ASK, StartingParty.LIMIT);
        ALPHA5_LOGISTICS = builder.define("alpha5Logistics", false);
        SPEC = builder.build();
    }

    private AfterfallConfig() {
    }
}
