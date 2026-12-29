"""Offline checks for mob_cause.py on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
import unittest

import explore_places
import mob_cause
import structure_trace
import tile_owner
from test_tile_owner import filled, log

DIRT, AIR, WATER = "minecraft:dirt", "minecraft:air", "minecraft:water[level=0]"
GRASS = "minecraft:grass_block[snowy=false]"
TAKEN = f"{AIR} by {mob_cause.TAKE}>WrappedGoal.tick>GoalSelector.tick"


def land(before=DIRT, after=AIR, history=TAKEN, verdict="LAND"):
    return verdict, "cause open, no rule", "", before, after, history


def quiet(text):
    with redirect_stdout(StringIO()) as out:
        return mob_cause.judge(text), out.getvalue()


class MobCauseTest(unittest.TestCase):
    def test_only_the_exact_act_is_explained(self):
        for before, after, history, wanted in (
                (DIRT, AIR, TAKEN, mob_cause.RULE), (GRASS, AIR, TAKEN, mob_cause.RULE),
                # No history, another cause, the act of putting down, and code that only led to the act.
                (DIRT, AIR, "none", None), (DIRT, AIR, f"{AIR} by Explosion.finalizeExplosion", None),
                (AIR, DIRT, f"{DIRT} by EnderMan$EndermanLeaveBlockGoal.tick", None), (DIRT, AIR, f"{AIR} by Other.code>{mob_cause.TAKE}", None),
                # Blocks that endermen cannot take, or that could belong to a building.
                ("minecraft:oak_planks", AIR, TAKEN, None), ("zct_cities:road", AIR, TAKEN, None), ("minecraft:pumpkin", AIR, TAKEN, None),
                # The history must fit both copies.
                (DIRT, "minecraft:stone", TAKEN, None), (DIRT, WATER, f"{WATER} by {mob_cause.TAKE}", None),
                (DIRT, AIR, f"minecraft:stone by Other.code | {TAKEN}", None), (DIRT, DIRT, TAKEN, None)):
            with self.subTest((before, after, history)):
                self.assertEqual(wanted, mob_cause.explain(before, after, history)[0])

    def test_kept_log(self):
        other = filled("BETWEEN", up="minecraft:cobblestone")
        for text, code, wanted in (
                (log(other, land(), open_causes=1), 0, "MOB CAUSES: 1 explained, 0 still open. Not judged here: LOST 0, BETWEEN 1, LAND 1"),
                (log(land(), land(history="none"), open_causes=2), 2, "1 explained, 1 still open"),
                (log(land("minecraft:oak_planks", verdict="LOST"), lost=1, open_causes=1), 2, "0 explained, 1 still open"),
                (log(land(), open_causes=2), 2, "MISSING The report lists 1 open causes, but its sum says 2"),
                ("", 2, "MISSING Expected one report"), ("\n".join([log(land(), open_causes=1)] * 2), 2, "found 2")):
            with self.subTest(wanted):
                result, out = quiet(text)
                self.assertEqual(code, result, out)
                self.assertIn(wanted, out)
                self.assertIn("no waiver. The strict exits stay. RELEASE: BLOCKED", out)

    def test_submitted_rules_stay(self):
        before = structure_trace.step_rule, explore_places.step_rule
        self.assertTrue(mob_cause.explain(DIRT, AIR, TAKEN)[0])
        self.assertEqual(before, (structure_trace.step_rule, explore_places.step_rule))
        self.assertIsNone(tile_owner.cause(DIRT, AIR, TAKEN)[0])
        self.assertIsNone(structure_trace.cause(DIRT, AIR, [(AIR, mob_cause.TAKE)])[0])


if __name__ == "__main__":
    unittest.main()
