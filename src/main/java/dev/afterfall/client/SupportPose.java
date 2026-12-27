package dev.afterfall.client;

/** Support-hand targets in model pixels. Only the actual grip slot changes the wrist.
 * Native aim, stock, optic and muzzle transforms remain under the weapon renderer. */
final class SupportPose {
    private SupportPose() {}
    enum Family {PISTOL, SMG, RIFLE, SHOTGUN, DMR, SNIPER, MG, RPG, UNKNOWN}
    static Family family(String id) {
        return switch (id) {
            case "tacz:aa12", "tacz:db_long", "tacz:db_short", "tacz:m1014", "tacz:m1897", "tacz:m870", "tacz:spas_12" -> Family.SHOTGUN;
            case "tacz:ai_awp", "tacz:hm50b", "tacz:kar98", "tacz:m107", "tacz:m700", "tacz:m95", "tacz:mrad", "tacz:springfield1873", "tacz:svd" -> Family.SNIPER;
            case "tacz:ak12", "tacz:ak47", "tacz:ak74m", "tacz:aug", "tacz:fn_fal", "tacz:g36k", "tacz:hcar", "tacz:hk_g3", "tacz:hk416d", "tacz:m16a1", "tacz:m16a4", "tacz:m4a1", "tacz:mcx_spear_lt", "tacz:mk18", "tacz:qbz_191", "tacz:qbz_95", "tacz:qr_24", "tacz:scar_h", "tacz:scar_l", "tacz:type_81", "tacz:urgi" -> Family.RIFLE;
            case "tacz:b93r", "tacz:cz75", "tacz:deagle_golden", "tacz:deagle", "tacz:glock_17", "tacz:hk_mk23", "tacz:lonetrail", "tacz:m1911", "tacz:m9a4", "tacz:p320", "tacz:rhino357", "tacz:taurus500", "tacz:taurus943", "tacz:tec_9", "tacz:timeless50" -> Family.PISTOL;
            case "tacz:fn_evolys", "tacz:m249", "tacz:minigun", "tacz:pkm", "tacz:rpk" -> Family.MG;
            case "tacz:hk_mp5a5", "tacz:hk_mp7a1", "tacz:p90", "tacz:ump45", "tacz:uzi", "tacz:vector45" -> Family.SMG;
            case "tacz:m1866", "tacz:mk14", "tacz:scar_mk20", "tacz:sks_tactical", "tacz:spr15hb" -> Family.DMR;
            case "tacz:m320", "tacz:rpg7" -> Family.RPG;
            default -> Family.UNKNOWN;
        };
    }
    enum Shape {
        BARE(0,0,0,0), STOP(.22f,.18f,.12f,0), ANGLED(.53f,.38f,.39f,0),
        VERTICAL(1.24f,.12f,.93f,0), OFFSET(1.04f,.25f,.82f,.34f), LOOP(.86f,.39f,.66f,0);
        final float down, back, turn, side;
        Shape(float down,float back,float turn,float side) {
            this.down=down; this.back=back; this.turn=turn; this.side=side;
        }
    }
    static Shape shape(String grip) {
        return switch (grip) {
            case "tacz:grip_magpul_afg","tacz:grip_magpul_afg_2","tacz:grip_se_5","tacz:grip_cobra" -> Shape.ANGLED;
            case "tacz:grip_vertical_military","tacz:grip_vertical_ranger","tacz:grip_vertical_talon",
                    "tacz:grip_rk0","tacz:grip_td","tacz:grip_troy","tacz:grip_osovets_black" -> Shape.VERTICAL;
            case "tacz:grip_rk1_b25u" -> Shape.OFFSET;
            case "tacz:grip_cqr" -> Shape.LOOP;
            case "tacz:grip_rk6" -> Shape.STOP;
            default -> Shape.BARE;
        };
    }
    record Hold(float forward,float down,float back,float turn,float side) {}
    static Hold at(String gun,String grip,float reload) {
        Family f=family(gun);
        Shape g=f==Family.PISTOL?Shape.BARE:shape(grip);
        float reach=switch(gun) {
            case "tacz:db_short","tacz:m320" -> 4.7f;
            case "tacz:minigun" -> 5.85f;
            case "tacz:aa12" -> 6.65f;
            default -> switch(f) {
                case SMG -> 5.3f;
                case SHOTGUN -> 6.9f;
                case DMR -> 6.65f;
                case SNIPER -> 6.95f;
                case MG -> 6.55f;
                case RPG -> 6.05f;
                case PISTOL -> 0;
                default -> 6.3f;
            };
        };
        float weight=1-Math.max(0,Math.min(1,reload));
        return new Hold(reach,g.down*weight,g.back*weight,g.turn*weight,g.side*weight);
    }
}
