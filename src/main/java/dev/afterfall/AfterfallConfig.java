package dev.afterfall;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class AfterfallConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue CLOTHING_STRAIN;
    public static final ModConfigSpec.BooleanValue ALPHA1_OUTBREAK;
    public static final ModConfigSpec.IntValue FATIGUE_MINUTES;
    public static final ModConfigSpec.BooleanValue ALPHA2_UTILITIES;
    public static final ModConfigSpec.BooleanValue ALPHA3_WORLDGEN;
    public static final ModConfigSpec.BooleanValue ALPHA4_SETTLEMENTS;
    public static final ModConfigSpec.BooleanValue ALPHA5_LOGISTICS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.comment("Unfinished alphas stay off. Save data uses SaveVersion.CURRENT and is not a config toggle.");
        ALPHA1_OUTBREAK = builder.define("alpha1Outbreak", false);
        CLOTHING_STRAIN=builder.comment("Small food exhaustion cost when too hot or cold. Ratings remain visible when off.")
                .define("clothingStrain",true);
        FATIGUE_MINUTES = builder
                .comment("Minutes since rest per stage. After two stages sprinting costs extra food. Use 0 to disable.")
                .defineInRange("fatigueMinutes", 20, 0, 1440);
        ALPHA2_UTILITIES = builder.define("alpha2Utilities", false);
        ALPHA3_WORLDGEN = builder.define("alpha3Worldgen", false);
        ALPHA4_SETTLEMENTS = builder.define("alpha4Settlements", false);
        ALPHA5_LOGISTICS = builder.define("alpha5Logistics", false);
        SPEC = builder.build();
    }

    private AfterfallConfig() {
    }
}
