"""Offline checks for city_reconcile.py on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
import unittest

import city_reconcile
import explore_check

AIR, LAVA, PLANKS, WATER = "minecraft:air", "minecraft:lava[level=8]", "minecraft:oak_planks", "minecraft:water[level=0]"
BUBBLE, GRASS, DIRT = "minecraft:bubble_column[drag=true]", "minecraft:grass_block[snowy=false]", "minecraft:dirt"
STEM, TIP = "minecraft:cave_vines_plant[berries=false]", "minecraft:cave_vines[age=1,berries=false]"
FENCE = "minecraft:oak_fence[east={},north=false,south=false,waterlogged=false,west=false]".format
POOL, MAGMA, FAR = (3200, 20, -1940), (3210, 10, -1940), (3336, 20, -1940)  # The last one is outside the site.
FLOW = f"{LAVA} by FlowingFluid.spreadTo"
VIEW = ("flowing; north minecraft:stone, south minecraft:stone, west minecraft:stone, east minecraft:stone, up {}, "
        "down minecraft:stone; in no structure").format
SITE = ((POOL, "BUILDING", AIR, LAVA, "flowing. Near: minecraft:cobblestone", FLOW), (MAGMA, "UNRESOLVED", WATER, BUBBLE, "no rule", f"{BUBBLE} by X.y"))
BETWEEN = (POOL, "BETWEEN", AIR, LAVA, VIEW("minecraft:cobblestone of unknown"), FLOW),
TOTAL = {"BETWEEN": 1, "LAND": 1, "FILLED, natural and far from any building": 5, "cause open": 0}


def lines(rows):
    return [f"  {verdict} {pos}: {before} to {after}; {note}; history {history}" for pos, verdict, before, after, note, history in rows]


def log(*, site=SITE, land=(), owner=BETWEEN, total=TOTAL, extra=(), lost=0):
    """The second step has no changes at all."""
    text = [*extra]
    for step, places in (("1 to 2", (site, land)), ("2 to 3", ((), ()))):
        for area, rows in zip(("the site", "the explored land around it"), places):
            count = [sum(row[1] == verdict for row in rows) for verdict in ("BUILDING", "UNRESOLVED")]
            text += [f"--- Places, copy {step}, {area}", f"  NATURAL {5 if rows is site and rows else 0}  BUILDING {count[0]}  UNRESOLVED {count[1]}", *lines(rows)]
    count = [sum(row[1] == verdict for row in (*site, *land)) for verdict in ("BUILDING", "UNRESOLVED")]
    text.append(f"PLACES: 9 changed, 5 natural, {count[0]} at building material, {count[1]} unresolved. 1 may be damage")
    text += ["CITY FAIL Changed blocks may be damage, see BUILDING and UNRESOLVED above", "CITY INCOMPLETE 7 other blocks changed, 0 of them sculk, first at x"]
    for step, rows, sums in (("1 to 2", owner, total), ("2 to 3", (), {})):
        text += [f"=== OWNERS, copy {step}", *lines(rows), f"Places by verdict {sums}",
                 f"BUILDING BLOCKS in 81 finished chunks of the site, copy {step}: 9 before {{}}, {lost} lost, 0 altered, 0 changed only their sides."]
    return "\n".join("job\tstep\t2026-12-29T10:00:00.0000000Z " + line for line in text)


def judge(text):
    with redirect_stdout(StringIO()) as out:
        return city_reconcile.judge(text), out.getvalue()


class ReconcileTest(unittest.TestCase):
    def test_site_sums_agree_and_between_is_explained(self):
        code, out = judge(log())
        self.assertEqual(2, code, out)
        for text in ("the site: strict 5 natural, 1 BUILDING, 1 UNRESOLVED", "All sums agree", f"BETWEEN {POOL}: {AIR} to {LAVA}",
                     "up minecraft:cobblestone (unknown); 48 blocks below", "Only blocks of Minecraft itself", "0 places may be damage, 1 open, 0 other reasons, 0 gaps",
                     "stays FAILED. RELEASE: BLOCKED"):
            self.assertIn(text, out)
        self.assertIn("A person should look here", judge(log(owner=((*BETWEEN[0][:4], VIEW("zct_cities:panel of zct_cities"), FLOW),)))[1])
        boxed = VIEW("minecraft:stone").replace("no structure", "zct_cities:bunker")
        self.assertIn("structure around it: zct_cities:bunker", judge(log(owner=((*BETWEEN[0][:4], boxed, FLOW),)))[1])
        inside = (POOL, "STRUCTURE", *BETWEEN[0][2:]),
        self.assertEqual(0, judge(log(owner=inside, total={"STRUCTURE": 1} | {key: count for key, count in TOTAL.items() if key != "BETWEEN"}))[0])

    def test_nothing_is_trusted_if_the_reports_differ(self):
        for text, wanted in ((log(total=TOTAL | {"LAND": 2}), "has 2 not natural places, the owner report 3"),
                             (log(total=TOTAL | {"FILLED, natural and far from any building": 4}), "has 5 natural places, the owner report 4"),
                             (log(owner=((FAR, *BETWEEN[0][1:]),)), "lists 1 places that the strict one does not"),
                             (log().replace("1 at building", "2 at building"), "but its sum says"), (log().split("=== OWNERS")[0], "complete owner report"),
                             (log() + "\n" + log(), "twice"), ("", "strict report of both steps"),
                             (log(extra=("CITY FAIL Copy 1 to 2: entity with loot lost",)), "OTHER REASON IN THE STRICT VERDICT: CITY FAIL Copy 1 to 2")):
            with self.subTest(wanted):
                code, out = judge(text)
                self.assertEqual(2, code, out)
                self.assertIn(wanted, out)
        self.assertEqual(1, judge(log(lost=1))[0])

    def test_land_that_the_owner_report_never_saw(self):
        flow, quiet = "flowing. Near: {}".format, "adapted to a neighbour. Near: minecraft:oak_fence"
        side = f"{FENCE('false')} by silent after Block.updateOrDestroy"
        for wanted, verdict, before, after, note, history in (
                ("LOST", "BUILDING", PLANKS, AIR, flow(PLANKS), "none"), ("ALTERED", "BUILDING", "zct:lamp[lit=true]", "zct:lamp[lit=false]", "", "none"),
                ("MAGMA?", "UNRESOLVED", WATER, BUBBLE, "no rule", f"{BUBBLE} by X.y"), ("CAUSE OPEN", "UNRESOLVED", GRASS, DIRT, "nothing recorded", "none"),
                ("LAND", "UNRESOLVED", STEM, TIP, "no rule", f"{TIP} by silent after Block.updateOrDestroy"),
                ("NO MATERIAL", "BUILDING", AIR, LAVA, flow("minecraft:sculk_sensor"), FLOW), ("MINE WOOD?", "BUILDING", AIR, LAVA, flow(PLANKS), FLOW),
                ("MATERIAL?", "BUILDING", AIR, LAVA, flow("minecraft:cobblestone"), FLOW),
                ("MATERIAL?", "BUILDING", AIR, LAVA, flow(", ".join([PLANKS, *(f"minecraft:l{i}_ore" for i in range(5))])), FLOW),
                ("SIDES", "BUILDING", FENCE("true"), FENCE("false"), f"{quiet}; marked for finishing", side),
                ("SIDES?", "BUILDING", FENCE("true"), FENCE("false"), quiet, side)):
            with self.subTest((wanted, before)):
                code, out = judge(log(site=(), owner=(), total={}, land=((FAR, verdict, before, after, note, history),)))
                self.assertIn(f"  {wanted}: 1, before", out)
                self.assertEqual(1 if wanted == "LOST" else 0 if wanted in city_reconcile.SETTLED else 2, code, out)
        self.assertNotIn((FAR[0] // 16, FAR[2] // 16), explore_check.area(0))

    def test_only_recorded_sheep_explain_grass(self):
        grass = (FAR, "UNRESOLVED", GRASS, DIRT, "nothing recorded", "none"),
        for x, code in ((FAR[0], 0), (FAR[0] + 1, 2)):
            text = log(site=(), owner=(), total={}, land=grass, extra=(f"[Server thread/INFO] AF_ZCT_GRASS eaten x={x} y={FAR[1]} z={FAR[2]}",))
            self.assertEqual(code, judge(text)[0])


if __name__ == "__main__":
    unittest.main()
