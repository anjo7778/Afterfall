package dev.afterfall;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class AfterfallConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue ALPHA1_OUTBREAK;
    public static final ModConfigSpec.BooleanValue COLONY_PLANTS;
    public static final ModConfigSpec.BooleanValue BLOOM_ENCOUNTERS;
    public static final ModConfigSpec.BooleanValue BLOOM_REGENERATION;
    public static final ModConfigSpec.BooleanValue HOUND_ENCOUNTERS;
    public static final ModConfigSpec.BooleanValue PALLBEARER_ENCOUNTERS;
    public static final ModConfigSpec.BooleanValue KNELLBACK_ENCOUNTERS;
    public static final ModConfigSpec.IntValue FATIGUE_MINUTES;
    public static final ModConfigSpec.BooleanValue INFECTION;
    public static final ModConfigSpec.BooleanValue INFECTED_ANATOMY;
    public static final ModConfigSpec.BooleanValue GORE_DETAILS;
    public static final ModConfigSpec.BooleanValue RAGDOLLS;
    public static final ModConfigSpec.BooleanValue FIELD_RESCUE;
    public static final ModConfigSpec.IntValue CORPSE_SECONDS, RESCUE_SECONDS;
    public static final ModConfigSpec.BooleanValue ALPHA2_UTILITIES;
    public static final ModConfigSpec.BooleanValue ALPHA3_WORLDGEN;
    public static final ModConfigSpec.BooleanValue ALPHA4_SETTLEMENTS;
    public static final ModConfigSpec.BooleanValue ALPHA5_LOGISTICS;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.comment("Unfinished alphas stay off. Save data uses SaveVersion.CURRENT and is not a config toggle.");
        ALPHA1_OUTBREAK = builder.comment("Fresh worlds only. Removes other mobs including saved pets and replaces village residents. Back up first. Restart after changing.")
                .define("alpha1Outbreak", false);
        BLOOM_REGENERATION = builder.comment("Blooms recover from combat until their exposed heart is struck. Lost parts never regrow.")
                .define("bloomRegeneration", true);
        COLONY_PLANTS = builder.comment("Outdoor Rattlepods, Sunveils and Gutmaws from outbreak day 18. Summons work independently.")
                .define("colonyPlants", false);
        BLOOM_ENCOUNTERS = builder.comment("Rare solitary Blooms in dark Overworld areas from outbreak day 18. Carry a working gas mask.")
                .define("bloomEncounters", false);
        HOUND_ENCOUNTERS = builder.comment("Uncommon outdoor Carrion Hounds from outbreak day 14. Weight 6, groups of 2-3. Summons work with this off.")
                .define("carrionHoundEncounters", false);
        PALLBEARER_ENCOUNTERS = builder.comment("Rare night scavengers from day 21. Requires outbreak, field rescue and temporary bodies. Summons always work.")
                .define("pallbearerEncounters", false);
        KNELLBACK_ENCOUNTERS = builder.comment("Rare solitary Knellbacks at night from outbreak day 35. Leave off for outdoor settlements. Summons still work.")
                .define("knellbackEncounters", false);
        INFECTION = builder.comment("Enable infection and field suppressants with alpha1Outbreak. Disabled with Contagion.")
                .define("infection", false);
        INFECTED_ANATOMY = builder.comment("Enables localized infected injuries with alpha1Outbreak. Restart when changing. Exclude afterfall:zombie and afterfall:survivor from external ragdoll mods.")
                .define("infectedAnatomy", false);
        GORE_DETAILS = builder.comment("Client. Show exposed tissue, blood and detached limbs. Disabled limbs and crawl poses remain readable.")
                .define("infectedGoreDetails", true);
        RAGDOLLS = builder.comment("Client. Animate casualties and death poses. Disable for static poses.")
                .define("afterfallRagdolls", true);
        FIELD_RESCUE = builder.comment("Down players and survivors before death. Requires alpha1Outbreak. Do not combine with other revive mods.")
                .define("fieldRescue", false);
        CORPSE_SECONDS = builder.comment("Draggable bodies with fieldRescue. Zero disables them. Unload removes them.")
                .defineInRange("corpseSeconds",60,0,300);
        RESCUE_SECONDS = builder.comment("Time to reach and bandage a downed ally, in game seconds.")
                .defineInRange("rescueSeconds",45,10,300);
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
