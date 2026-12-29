"""Offline checks for tile_owner.py on synthetic views, logs and pieces. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import unittest
from unittest import mock

import structure_trace
import tile_owner

TILE, SHAFT = "zct_cities:city_tile", "minecraft:mineshaft"
AIR, STONE, PLANKS, FENCE, LAVA = (f"minecraft:{name}" for name in ("air", "stone", "oak_planks", "oak_fence", "lava[level=8]"))
FULL = TILE, "zct_cities:tile", (-64, -64, -64, 64, 319, 64)
CORRIDOR = SHAFT, structure_trace.CORRIDOR, (0, 10, 0, 2, 12, 14)


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


def view(**blocks):
    """What the strict report prints: each building block belongs to the full-height tile."""
    return ", ".join(f"{side} {blocks[side]} of {TILE}" if side in blocks else f"{side} {STONE}" for side in tile_owner.SIDES)


def log(*rows, high=319, lost=0, open_causes=0, **counts):
    """rows are (verdict, view or cause, boxes, before, after, history)."""
    lines = ["Structure pieces in the save {}", f"  {TILE}: y -64 to {high}"]
    total = {"LOST": lost, "cause open": open_causes}
    for number, (verdict, text, boxes, before, after, history) in enumerate(rows):
        total[verdict] = total.get(verdict, 0) + 1
        lines.append(f"  {verdict} (3270, {-number}, -1963): {before} to {after}; {text}{f'; in {boxes}' if boxes else ''}; history {history}")
    lines += [f"Places by verdict {total | counts}", f"BUILDING BLOCKS in 81 finished chunks of the site, copy 1 to 2: 47292 before {{}}, {lost} lost, "
              "0 altered, 2 changed only their sides. 1 places may be a flooded room"]
    return "\n".join("job\tstep\t2026-12-29T10:00:00.0000000Z " + line for line in lines)


def filled(verdict, boxes=f"{SHAFT}, {TILE}", **blocks):
    return verdict, "flowing; " + view(**blocks), boxes, "minecraft:cave_air", LAVA, f"{LAVA} by FlowingFluid.spreadTo"


class TileTest(unittest.TestCase):
    def test_classes(self):
        wood = {"up": PLANKS, "down": "minecraft:rail", "east": FENCE, "west": "minecraft:chain"}  # As seen at (3270, -1, -1963).
        for blocks, boxes, wanted in (
                (wood, {TILE, SHAFT}, "IN MINE"), (wood, {TILE}, "MINE WOOD"), ({}, {TILE}, "LAND"), ({}, {TILE, SHAFT}, "IN MINE"),
                (wood | {"up": "zct_cities:panel"}, {TILE, SHAFT}, "CITY"), (wood | {"up": "minecraft:bricks"}, {TILE, SHAFT}, "OTHER"),
                ({"up": "minecraft:dark_oak_planks"}, {TILE, SHAFT}, "OTHER"), ({"up": "minecraft:cobblestone"}, {TILE}, "OTHER"),
                ({}, {TILE, "zct_cities:bunker"}, "OTHER"), (wood, {TILE, "minecraft:stronghold"}, "OTHER")):
            with self.subTest((blocks, boxes)):
                self.assertEqual(wanted, tile_owner.classify(view(**blocks), boxes, {TILE})[0])
        self.assertEqual("GAP", tile_owner.classify(view().replace(f"up {STONE}", "up no section"), {TILE}, {TILE})[0])
        self.assertEqual("NOT READ", tile_owner.classify("north no end", {TILE}, {TILE})[0])
        self.assertEqual("OTHER", tile_owner.classify(view(), {TILE}, set())[0])  # A box of normal height still counts.

    def test_kept_log(self):
        mine = filled("INSIDE", up=PLANKS, down="minecraft:rail")
        grass = "LAND", "cause open, nothing recorded", "", "minecraft:grass_block[snowy=false]", "minecraft:dirt", "none"
        vine = ("BETWEEN", f"cause open, no rule; {view()}", TILE, "minecraft:cave_vines_plant[berries=false]", "minecraft:cave_vines[age=3,berries=false]",
                "minecraft:cave_vines[age=3,berries=false] by silent after FlowingFluid.spreadTo")
        gone = "LOST", "flowing; owner unknown", "", PLANKS, LAVA, "none"
        for text, wanted, code in (
                (log(mine, filled("BETWEEN", TILE)), "IN MINE, INSIDE in the strict report: 1", 0),
                (log(filled("INSIDE", TILE, up=PLANKS, down=PLANKS)), "MINE WOOD, INSIDE", 2),
                (log(filled("INSIDE", up="zct_cities:panel", down=PLANKS)), "CITY, INSIDE", 1),
                (log(filled("BETWEEN", up="zct_cities:panel")), "CITY, BETWEEN", 2), (log(mine, high=80), "OTHER, INSIDE", 1),
                (log(mine, vine, open_causes=1), "plant adapted to its other part", 0),
                (log(mine, grass, open_causes=1), "building block before: no; open, nothing recorded. Fits: a sheep", 2),
                (log(gone, lost=0), "Building blocks lost 0", 1), (log(mine, BETWEEN=4), "MISSING The report lists", 2),
                (log(mine, open_causes=3), "MISSING The report lists 0 open causes", 2), ("", "MISSING Expected one report", 2)):
            with self.subTest(wanted):
                result, out = quiet(tile_owner.judge_log, text)
                self.assertEqual(code, result, out)
                self.assertIn(wanted, out)
                self.assertIn("RELEASE: BLOCKED", out)

    def test_only_a_recorded_act_is_a_cause(self):
        stem, tip = "minecraft:cave_vines_plant[berries=true]", "minecraft:cave_vines[age=1,berries=true]"
        self.assertEqual("plant adapted to its other part", tile_owner.cause(stem, tip, f"{tip} by silent after Block.updateOrDestroy")[0])
        for before, after, history in ((stem, tip, "none"), (stem, tip, f"{tip} by Other.code"), (PLANKS, AIR, f"{AIR} by silent after Other.code")):
            self.assertIsNone(tile_owner.cause(before, after, history)[0])
        self.assertIn("fox", tile_owner.fits(stem, stem.replace("true", "false")))
        self.assertEqual("none known", tile_owner.fits(PLANKS, AIR))
        self.assertIsNone(structure_trace.cause(stem, tip, [(tip, "silent after Block.updateOrDestroy")])[0])  # The submitted rules stay.

    def test_saves_drop_only_full_height_boxes_and_name_the_piece(self):
        low = TILE, "zct_cities:tile", (-64, 0, -64, 64, 80, 64)
        blocks = {(1, 9, 5): PLANKS, (1, 13, 5): STONE} | {(1, 11, z): STONE for z in (0, 9)} | {(x, 11, 5): STONE for x in (-3, 5)}
        seen = {}

        def judge(root):
            seen["pieces"] = structure_trace.read_pieces(root, set())[0]
            seen["filled"] = structure_trace.judge_filled((1, 11, 5), lambda at: blocks.get(at, AIR), seen["pieces"])
            return 0

        for found, wanted in (([CORRIDOR, FULL], "STRUCTURE"), ([CORRIDOR, FULL, low], "BETWEEN"), ([FULL], "BETWEEN")):
            with (self.subTest(found), mock.patch.object(tile_owner, "KNOWN_PIECES", return_value=(found, [])),
                  mock.patch.object(structure_trace, "judge_saves", side_effect=judge)):
                code, out = quiet(tile_owner.judge_saves, Path("nowhere"))
                self.assertEqual(0, code)
                self.assertNotIn(FULL, seen["pieces"])
                self.assertIn("Left out 1 pieces", out)
                self.assertEqual(wanted, seen["filled"][0])
        # The strict tool is restored, and still gives the planks to the tile.
        self.assertIs(tile_owner.KNOWN_FILLED, structure_trace.judge_filled)
        self.assertEqual(TILE, structure_trace.owner((1, 9, 5), PLANKS, [CORRIDOR, FULL]))
        text = tile_owner.judge_filled((1, 11, 5), lambda at: blocks.get(at, AIR), [CORRIDOR])[1]
        self.assertIn(f"{PLANKS} at (1, 9, 5) belongs to {structure_trace.CORRIDOR} (0, 10, 0, 2, 12, 14)", text)


if __name__ == "__main__":
    unittest.main()
