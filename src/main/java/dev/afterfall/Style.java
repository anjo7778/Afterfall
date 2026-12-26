package dev.afterfall;

// Palette order follows the four inventory slots. Accents are shared across an outfit.
public enum Style {
    VARSITY("varsity_jacket|campus_tee|indigo_jeans|court_sneakers",0xac253e,0xf4e4c0,0x375582,0xbe3543,0xf8eacf),
    UTILITY("high_vis_vest|mechanic_shirt|workshop_trousers|steel_toe_boots",0xff7920,0x465269,0x44495a,0x694538,0xf9ed78),
    ALPINE("glacier_parka|thermal_knit|snow_pants|snow_boots",0x5596cd,0xe1eaf0,0x335577,0x456383,0xf6e6cd),
    FOREST("ranger_jacket|olive_henley|trail_trousers|hiking_boots",0x52673c,0xb5ae71,0x816641,0x704331,0xd89542),
    CLINIC("clinic_coat|scrub_top|scrub_pants|clinic_clogs",0xeeeeee,0x29979a,0x217f86,0xdceaf0,0x4acbd0),
    TAILORED("suit_jacket|shirt_and_tie|dress_slacks|oxford_shoes",0x363947,0xe5e3dc,0x353641,0x302735,0xb72341),
    TRACK("track_jacket|team_jersey|running_shorts|track_trainers",0x304fbb,0x527deb,0x233572,0x4261bd,0xf6f2de),
    COAST("sunset_overshirt|coral_tank|denim_shorts|canvas_slip_ons",0xeb839c,0xffe2cf,0x6080a7,0xe47d79,0xffdaa0),
    PUNK("studded_vest|skull_tee|ripped_jeans|platform_boots",0x322839,0x463250,0x3e3247,0x221e2b,0xcd80eb),
    RESCUE("turnout_jacket|station_tee|turnout_pants|rescue_boots",0xb18948,0x263352,0x947042,0x303138,0xeeff63),
    RANCH("ranch_duster|red_flannel|bootcut_jeans|western_boots",0x83513a,0xb23b35,0x41587c,0x8c5137,0xf3bc7e),
    ACADEMY("navy_blazer|ribbon_blouse|pleated_skirt|loafers",0x2e3862,0xfff2dd,0x364368,0x513939,0xc64552),
    STORM("rain_slicker|striped_tee|waterproof_pants|rain_boots",0xc7df39,0x77b3be,0x3e626d,0xd1c533,0x303e55),
    TACTICAL("field_vest|camo_shirt|field_pants|combat_boots",0x41433b,0x687052,0x535744,0x2a2b29,0xa49769),
    LOUNGE("plush_cardigan|star_pajama_top|pajama_pants|slippers",0xbb74b0,0xd794cc,0x7d5c9f,0xb680c6,0xf9d9f5),
    MOTO("leather_moto_jacket|charcoal_tank|leather_pants|riding_boots",0x2f2b31,0x55515c,0x35313a,0x2d2b36,0xc1c6ca),
    COURIER("courier_shell|dispatch_tee|messenger_cargos|pedal_sneakers",0xd04535,0x343e51,0x233044,0x394459,0xfde2a1),
    FLIGHT("shearling_bomber|flight_henley|pilot_trousers|aviator_boots",0x6d422f,0xb7a486,0x504c43,0x4c3327,0xf4d6ad),
    DENIM("washed_denim_jacket|cloud_tank|stonewash_jeans|ivory_plimsolls",0x658ebb,0xf4e9dd,0x52779d,0xe9deca,0xe3bf89),
    BOTANIC("garden_apron|fern_blouse|cuffed_chinos|garden_clogs",0x506d50,0xe1dab2,0x967c54,0x79553f,0xe3c078),
    MARINA("sailing_smock|breton_shirt|deck_shorts|boat_shoes",0x1d7285,0xf0e7d7,0x233b51,0x8e5c41,0x1c3951),
    METRO("herringbone_overcoat|merino_rollneck|pinstripe_trousers|chelsea_boots",0x686775,0x282631,0x383847,0x2a252b,0xc4a882),
    PATROL("patrol_vest|uniform_shirt|service_pants|patrol_boots",0x212c3d,0x4d6a91,0x283651,0x29252b,0xf5c46d),
    BALLET("wrap_cardigan|rose_camisole|studio_leggings|ballet_flats",0xcd91a1,0xf1ccc9,0x4d394b,0xe8b6ad,0xf9ddca),
    ARCADE("neon_windbreaker|pixel_heart_tee|wide_leg_jeans|neon_runners",0x57348d,0x211d35,0x33284e,0x60469c,0x56ebdb),
    FOUNDRY("welding_apron|heavy_work_shirt|reinforced_pants|metatarsal_boots",0xa06636,0x4f4f55,0x3e4248,0x563625,0xf1ae41),
    EXPEDITION("expedition_gilet|sandstone_shirt|safari_shorts|desert_boots",0x92704b,0xe7c999,0x7d6241,0xbc9160,0x563c2a),
    KITCHEN("chef_whites|kitchen_tee|check_trousers|kitchen_clogs",0xece8dc,0xa8a5a1,0x34323d,0x292632,0x3c3743),
    VELO("cycling_shell|race_jersey|cycling_shorts|clip_in_shoes",0xacc93c,0x333b4a,0x282939,0x393d49,0xd0ee5e),
    NIGHT("black_trench|onyx_turtleneck|belted_trousers|lace_up_boots",0x2d2c38,0x4e4958,0x23222d,0x252331,0xb6a38b),
    FESTIVAL("fringe_vest|sunburst_tank|patchwork_shorts|festival_boots",0x8b445e,0xf4c89b,0x637297,0x774f38,0xf7be65),
    SUMMIT("quilted_puffer|half_zip_fleece|ski_pants|insulated_boots",0xb3c7cd,0x733040,0x33404a,0x38404c,0xff7356),
    HIBISCUS("hibiscus_camp_shirt|pearl_rib_tank|frayed_cutoffs|hibiscus_espadrilles",0xd74442,0xfff0d4,0x4284a1,0xb53836,0xffde91),
    TIDAL("tide_pool_vest|rip_curl_tee|lagoon_boardshorts|reef_shoes",0x168789,0xf7deb5,0x203e50,0x1e7286,0xf5914b),
    CITRUS("lemon_bolero|daisy_cami|buttercup_skort|daisy_flats",0xf5ba3d,0xfffff0,0x568682,0xe4a337,0xfff1ba),
    DUNE("linen_field_shirt|sand_rib_tank|oasis_cargo_shorts|cork_sandals",0xc69968,0xffe4bf,0x665648,0x774c34,0xf0d595),
    SPRINT("relay_vest|pace_tank|split_shorts|dash_runners",0x20273a,0xa2e33b,0x323341,0x262839,0xadf24a),
    SORBET("sorbet_shrug|peach_jersey|rose_pleats|milk_sneakers",0xec8b99,0xfff4de,0xad445f,0xf6d7cd,0xfff0c8),
    CABANA("cabana_shirt|sky_singlet|sailor_shorts|deck_sandals",0x4daacb,0xfffff2,0x30486a,0xc99463,0xffe4bc),
    BOARDWALK("skate_gilet|graffiti_tee|skater_shorts|half_pipe_shoes",0x554176,0xe4ae52,0x302938,0x8a59b2,0xf1ac60),
    BOREAL("boreal_parka|fir_nordic_knit|pine_overpants|fur_snow_boots",0x205847,0xcb5941,0x2c3541,0x694034,0xffe4b5),
    BLIZZARD("blizzard_puffer|lake_thermal|ice_bib_pants|frost_boots",0xdeebef,0x54839a,0x395a74,0xf2e7d1,0x67cddd),
    EMBER("ember_ski_shell|firelight_fleece|lava_ski_pants|buckle_ski_boots",0xec622d,0x384357,0x263244,0x344056,0xffdf88),
    TUNDRA("tundra_duffel|heather_cable_knit|charcoal_cords|lined_lace_boots",0x48475a,0xc09371,0x393344,0x522e27,0xe0b684),
    POLAR("polar_anorak|glacier_zip_knit|avalanche_pants|glacier_boots",0x24599b,0x9bc0d4,0x192a45,0x172b45,0xf9ab37),
    MULBERRY("berry_down_coat|cranberry_knit|plum_snow_pants|mulberry_boots",0xa73362,0xf3af90,0x40273f,0x622537,0xfce3ce),
    NORTHERN("silver_shearling|porcelain_sweater|slate_wool_trousers|sheepskin_boots",0xa49185,0x6a303d,0x484654,0x795542,0xfff1db),
    NIGHTFALL("nightfall_tech_parka|carbon_thermal|storm_cargos|night_patrol_boots",0x232435,0x424456,0x333445,0x22222a,0xfa6740),
    ALLEY("alley_jacket|ash_crop_top|strap_cargos|midnight_high_tops",0x302c36,0xbdb7c4,0x37323e,0x282532,0xe9e6f4);
    public final String[] ids;
    public final int[] fabric;
    public final int accent;
    Style(String names,int coat,int shirt,int pants,int shoes,int accent){
        ids=names.split("\\|");
        fabric=new int[]{coat,shirt,pants,shoes};
        this.accent=accent;
    }
    public static Style of(net.minecraft.world.item.ItemStack stack){
        return stack.getItem() instanceof Garment g ? g.style : null;
    }
    public boolean summer(){return ordinal()>=HIBISCUS.ordinal() && ordinal()<=BOARDWALK.ordinal();}
    public boolean winter(){return ordinal()>=BOREAL.ordinal() && ordinal()<=NIGHTFALL.ordinal();}
    public boolean pleats(){return this==ACADEMY || this==SORBET || this==CITRUS;}
    public boolean cropped(){return this==CITRUS || this==SORBET;}
    public boolean quilted(){return this==BLIZZARD || this==MULBERRY;}
    public boolean closed(){return winter() && this!=NORTHERN || this==ALPINE || this==STORM || this==RESCUE || this==MARINA || this==SUMMIT || this==KITCHEN || this==VELO;}
    public boolean shortLeg(){return summer() || this==TRACK || this==COAST || this==ACADEMY || this==MARINA || this==EXPEDITION || this==VELO || this==FESTIVAL;}
    public boolean vest(){return this==SPRINT || this==TIDAL || this==BOARDWALK || this==TACTICAL || this==UTILITY || this==PUNK || this==PATROL || this==BOTANIC || this==FOUNDRY || this==EXPEDITION || this==FESTIVAL;}
    public boolean boot(){return winter() || switch(this){
        case UTILITY,ALPINE,FOREST,PUNK,RESCUE,RANCH,STORM,TACTICAL,MOTO,FLIGHT,METRO,PATROL,FOUNDRY,EXPEDITION,NIGHT,FESTIVAL,SUMMIT -> true;
        default -> false;
    };}
}
