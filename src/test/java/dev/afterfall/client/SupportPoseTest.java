package dev.afterfall.client;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SupportPoseTest {
    @Test void defaultPack() {
        String[] grips="grip_cobra grip_cqr grip_magpul_afg_2 grip_magpul_afg grip_osovets_black grip_rk0 grip_rk1_b25u grip_rk6 grip_se_5 grip_td grip_troy grip_vertical_military grip_vertical_ranger grip_vertical_talon".split(" ");
        int count=0,rails=0;
        for(String row : """
aa12 shotgun True
ai_awp sniper False
ak12 rifle True
ak47 rifle False
ak74m rifle True
aug rifle False
b93r pistol False
cz75 pistol False
db_long shotgun False
db_short shotgun False
deagle_golden pistol False
deagle pistol False
fn_evolys mg True
fn_fal rifle True
g36k rifle True
glock_17 pistol False
hcar rifle False
hk_g3 rifle True
hk_mk23 pistol False
hk_mp5a5 smg True
hk_mp7a1 smg False
hk416d rifle True
hm50b sniper False
kar98 sniper False
lonetrail pistol False
m1014 shotgun False
m107 sniper False
m16a1 rifle True
m16a4 rifle True
m1866 dmr False
m1897 shotgun False
m1911 pistol False
m249 mg True
m320 rpg False
m4a1 rifle True
m700 sniper False
m870 shotgun False
m95 sniper False
m9a4 pistol False
mcx_spear_lt rifle True
minigun mg False
mk14 dmr True
mk18 rifle True
mrad sniper False
p320 pistol False
p90 smg False
pkm mg False
qbz_191 rifle True
qbz_95 rifle True
qr_24 rifle True
rhino357 pistol False
rpg7 rpg False
rpk mg False
scar_h rifle True
scar_l rifle True
scar_mk20 dmr True
sks_tactical dmr True
spas_12 shotgun False
spr15hb dmr True
springfield1873 sniper False
svd sniper False
taurus500 pistol False
taurus943 pistol False
tec_9 pistol False
timeless50 pistol False
type_81 rifle False
ump45 smg True
urgi rifle True
uzi smg False
vector45 smg True
""".strip().split("\\R")) {
            String[] fields=row.split(" ");
            String id="tacz:"+fields[0];
            assertEquals(fields[1],SupportPose.family(id).name().toLowerCase(java.util.Locale.ROOT),id);
            var base=SupportPose.at(id,"",0);
            assertTrue(base.forward()>=0 && base.forward()<=7,id);
            assertEquals(base,SupportPose.at(id,"tacz:oem_grip_cover",0));
            assertEquals(base,SupportPose.at(id,"tacz:oem_m16a1_handguard_a2",0));
            assertEquals(base,SupportPose.at(id,"mod:unknown",0));
            count++;
            if(!Boolean.parseBoolean(fields[2])) continue;
            rails++;
            for(String grip:grips) {
                String key="tacz:"+grip;
                var mounted=SupportPose.at(id,key,0);
                assertTrue(mounted.turn()>0 && mounted.down()>0,id+" "+key);
                assertEquals(base,SupportPose.at(id,key,1));
                for(int i=0;i<=20;i++){
                    var h=SupportPose.at(id,key,i/20f);
                    assertTrue(h.down()>=0 && h.down()<=1.3f && h.turn()>=0 && h.turn()<=1);
                    assertEquals(mounted.turn()*(1-i/20f),h.turn(),1e-5f);
                    assertTrue(h.forward()-h.back()>3.9f);
                }
                assertEquals(base,SupportPose.at(id,"",0));
            }
        }
        assertEquals(70,count);
        assertEquals(27,rails);
    }
}
