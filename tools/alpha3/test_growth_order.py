"""Offline checks for growth_order.py on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import growth_check
import growth_order
import test_growth_control as control
from test_growth_check import log

REPO = Path(__file__).resolve().parents[2]
SENSOR, CATALYST = control.SENSOR, control.CATALYST
OLD, NEW, OTHER, THIRD = control.OLD_PLACE, control.NEW_PLACE, (3244, -44, -1915), (3246, 70, -1915)  # Chunks 199 and 202.
GROWN = {OLD: SENSOR, NEW: CATALYST}


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GrowthOrderTest(unittest.TestCase):
    def build(self, whole, staged, grown, mode="batch"):
        builder = control.GrowthControlTest()
        builder.setUp()
        self.addCleanup(builder.doCleanups)
        self.root, self.mode = builder.root, mode
        unfinished = {(201, z): "minecraft:initialize_light" for z in range(-126, -117)}
        unfinished |= {(202, z): "minecraft:carvers" for z in range(-126, -117)}
        first = {**dict.fromkeys(growth_check.OLD, control.FULL), **unfinished}
        self.statuses = {key: first.get(key, "missing") for key in sorted(growth_check.SITE)}
        for part, chunks in ((1, 36), (2, 81), (3, 81), (4, 36)):
            self.write_log(part, log(part, chunks))
        site = dict.fromkeys(growth_check.SITE, control.FULL)
        builder.world("copies/1", first, 1, {pos: kind for pos, kind in grown.items() if pos[0] // 16 <= growth_check.BORDER})
        for played, (name, blocks) in enumerate((("grown", grown), ("whole", whole), ("staged", staged)), 2):
            builder.world(f"saves/zct-{name}", site, played, blocks)

    def write_log(self, part, text):
        text += f"\nAF_ZCT_GROWTH order part={part} serial={str(self.mode == 'serial').lower()}"
        if part == 4:
            text += "\nAF_ZCT_GROWTH ready part=4 chunks=81\nAF_ZCT_GROWTH boundary part=4 statuses=" + " ".join(
                f"{x},{z}={status}" for (x, z), status in self.statuses.items())
        (self.root / f"logs/part{part}.log").write_text(text, encoding="utf8")

    def assert_result(self, expected, *texts, exits=("0", "0", "0", "0")):
        with redirect_stdout(StringIO()) as out:
            found = growth_order.main(["judge", str(self.root), "--exits", *exits, "--mode", self.mode,
                                       "--list", str(self.root / "blocks.tsv")])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "there is no waiver for sculk"):
            self.assertIn(text, out.getvalue())

    def rows(self):
        lines = [line.split("\t") for line in (self.root / "blocks.tsv").read_text(encoding="utf8").splitlines()]
        self.assertEqual(list(growth_order.COLUMNS), lines[0])
        return {tuple(map(int, line[:3])): line[3:] for line in lines[1:]}

    def test_staged_world_without_a_restart_can_explain_everything(self):
        self.build({}, GROWN, GROWN)
        self.assert_result(0, "THE STAGED ORDER IS ENOUGH", "staged against grown: 0 block entities",
                           "ENTITY whole against staged: Block entity at (3240, -44, -1915)",
                           "SIDE east, completed after it: whole and grown differ at 1 places, staged has the block of grown at 1")
        self.assertEqual({OLD: growth_order.SAME, NEW: growth_order.SAME}, {pos: row[0] for pos, row in self.rows().items()})

    def test_every_other_difference_is_kept_with_its_reason(self):
        self.build({THIRD: "minecraft:tuff"}, {**GROWN, THIRD: "minecraft:granite"}, {**GROWN, OTHER: SENSOR})
        self.assert_result(3, "differences between staged and grown",
                           "ENTITY staged against grown: Block entity at (3244, -44, -1915): nothing in the first world",
                           "All places by reason", "total 4", "Staged and grown differ at 2")
        rows = self.rows()
        self.assertEqual([growth_order.OPEN, "minecraft:stone", "minecraft:stone", SENSOR, "minecraft:stone", "minecraft:carvers"],
                         rows[OTHER])
        self.assertEqual([growth_order.ALL, "minecraft:tuff", "minecraft:granite", "minecraft:stone"], rows[THIRD][:4])
        self.build(GROWN, {**GROWN, OTHER: SENSOR}, GROWN)
        self.assert_result(3)
        self.assertEqual({OTHER: growth_order.STAGED}, {pos: row[0] for pos, row in self.rows().items()})

    def test_fixed_order_passes_only_if_all_three_worlds_are_equal(self):
        self.build(GROWN, GROWN, GROWN, "serial")
        self.assert_result(0, "NO DIVERGENCE")
        self.build({}, GROWN, GROWN, "serial")
        self.assert_result(3, "differences remain with a fixed order")
        self.build(GROWN, GROWN, GROWN)  # Equal worlds say nothing about the old order.
        self.assert_result(2, "INCOMPLETE All three worlds are equal this time")

    def test_other_status_at_the_boundary_is_no_matched_control(self):
        self.build({}, GROWN, GROWN)
        self.statuses[202, -120] = "minecraft:initialize_light"
        self.write_log(4, log(4, 36))
        self.assert_result(2, "INCOMPLETE 1 chunks had another status at the boundary, first (202, -120): saved minecraft:carvers")

    def test_failed_or_mixed_runs_are_no_answer(self):
        self.build({}, GROWN, GROWN)
        self.assert_result(1, "FAIL Process 4: The client exited with 1", exits=("0", "0", "0", "1"))
        self.assert_result(1, "FAIL Process 2 exited with 1", exits=("0", "1", "0", "0"))
        self.mode = "serial"
        self.assert_result(1, "FAIL Process 1: the log does not show mode serial once")
        self.mode = "batch"
        self.write_log(4, log(4, 36, started=3))
        self.assert_result(1, "FAIL The logs do not show process 4 as a later process")
        (self.root / "saves/zct-staged/level.dat").unlink()
        self.assert_result(1, "FAIL Not all four saves exist")


class GrowthOrderFilesTest(unittest.TestCase):
    def test_derived_fixture_keeps_seed_order_and_waiting_times(self):
        frozen = (REPO / growth_order.FROZEN).read_text(encoding="utf8")
        derived = growth_order.derive(frozen)
        for text in ("SEED = 3770L;", "HOLD_TICKS = 40;", "RADIUS = 4;", "BORDER = 200;",
                     "result.add(new ChunkPos(x, z));", "chunks.removeRegionTicket(TICKET, pos, 0, pos);"):
            self.assertEqual((1, 1), (frozen.count(text), derived.count(text)), text)
        self.assertEqual(1, derived.count("chunks.addRegionTicket(TICKET, pos, 0, pos);"))
        self.assertEqual(derived.count("{"), derived.count("}"))
        with self.assertRaises(ValueError):
            growth_order.derive(derived)

    def test_run_matches_the_growth_check_and_keeps_its_verdict(self):
        script, setup, original = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in (
            "alpha3-growth-order.sh", "alpha3-growth-order.init.gradle", "alpha3-growth.init.gradle"))
        order = [script.index(text) for text in (
            "!= github-hosted", "growth_order.py prepare", "--download --zct-only", "gradlew", "growth_check.py \"$root\"",
            "growth_order.py judge", 'if [[ $strict != 0 ]]; then exit "$strict"; fi\nexit "$result"')]
        self.assertEqual(sorted(order), order)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")] for text in (setup, original)]
        self.assertEqual(*options)
        for text in (setup, original):
            self.assertIn("Duration.ofMinutes(15)", text)
            self.assertIn("from 'tools/alpha3/no-tacz'", text)


if __name__ == "__main__":
    unittest.main()
