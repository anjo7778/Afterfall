"""Offline checks for growth_cause.py on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import growth_cause
import growth_check
import growth_control
import growth_order
import growth_single
import test_growth_control as control
import test_growth_seam as seam

REPO = Path(__file__).resolve().parents[2]
MOSS = "minecraft:moss_block"
LATER = (3300, 70, -1980)  # Chunk (206, -124), the first column after the site.
SCULK = {control.NEW_PLACE: control.SENSOR}


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GrowthCauseTest(unittest.TestCase):
    def build(self, mode, whole, staged, grown, workers=1):
        """Worlds and logs of the seam tests, in the layout of this mode."""
        builder = seam.GrowthSeamTest()
        self.addCleanup(builder.doCleanups)
        with redirect_stdout(StringIO()), growth_cause.layout(mode):
            builder.build(whole, staged, grown, growth_check.BORDER)
            amount = len(growth_check.SITE)
        self.root, self.mode = builder.root, mode
        for part in (1, 2, 3, 4):
            path = self.root / f"logs/part{part}.log"
            text = path.read_text(encoding="utf8")
            if part in (2, 3):
                text = text.replace(f"ready part={part} chunks=81", f"ready part={part} chunks={amount}")
            text = text.replace("chunks=81\nAF_ZCT_GROWTH boundary", f"chunks={amount}\nAF_ZCT_GROWTH boundary")
            text += f"\nAF_ZCT_GROWTH workers part={part} count={workers}"
            path.write_text(text + (f"\n{growth_control.MARKER}" if mode == "plain" else ""), encoding="utf8")

    def assert_result(self, expected, *texts, command="judge"):
        lists = ["--list", str(self.root / "blocks.tsv"), "--core", str(self.root / "core.tsv")] if command == "judge" else []
        with redirect_stdout(StringIO()) as out:
            found = growth_cause.main([command, str(self.root), "--mode", self.mode,
                                       "--exits", *("0000" if lists else "000"), *lists])
        self.assertEqual(expected, found, out.getvalue())
        for text in texts:
            self.assertIn(text, out.getvalue())
        self.assertEqual((200, 36, 81), (growth_check.BORDER, len(growth_check.OLD), len(growth_check.SITE)))

    def test_finished_site_and_later_land_are_equal(self):
        same = {seam.INSIDE: seam.COAL, LATER: seam.COAL}
        self.build("site", same, same, same)
        self.assert_result(0, "Mode site: 81 chunks complete before the pause, 108 in the end", "everything is equal",
                           "FINISHED CHUNKS: 0 blocks and 0 block entities differ")

    def test_difference_only_outside_the_finished_site_is_no_pass(self):
        self.build("site", {}, {}, {LATER: seam.COAL})
        self.assert_result(4, "FINISHED CHUNKS: 0 blocks and 0 block entities differ between the worlds, 1 blocks differ in later chunks",
                           "THE FINISHED SITE IS EQUAL, but chunks outside it differ", "there is no waiver")

    def test_difference_inside_the_finished_site_stays_a_difference(self):
        for place in (seam.INSIDE, seam.CORNER):
            with self.subTest(place):
                self.build("site", {place: seam.COAL}, {}, {LATER: seam.COAL})
                self.assert_result(3, "FINISHED CHUNKS: 1 blocks and 1 block entities differ", "differences remain")

    def test_control_needs_a_lush_cave_and_keeps_differences(self):
        self.build("plain", {**SCULK, seam.INSIDE: MOSS}, {**SCULK, seam.INSIDE: MOSS}, {**SCULK, seam.INSIDE: MOSS})
        self.assert_result(0, "Chunks with moss without ZCT: 1")
        self.assert_result(0, "CONTROL: NOT SEEN", command="strict")
        self.build("plain", {seam.INSIDE: MOSS}, {seam.INSIDE: MOSS}, {seam.INSIDE: MOSS, seam.MOVED: MOSS})
        self.assert_result(3, "differences remain")
        self.assert_result(2, "INCOMPLETE No underground sculk here without ZCT", command="strict")
        self.build("plain", {}, {}, {})
        self.assert_result(2, "INCOMPLETE No lush cave here without ZCT")

    def test_other_number_of_workers_fails(self):
        self.build("site", {}, {}, {}, workers=3)
        self.assert_result(1, "FAIL Process 1: expected one background worker")


class GrowthCauseFilesTest(unittest.TestCase):
    def test_each_mode_changes_three_statements_at_most(self):
        frozen = (REPO / growth_order.FROZEN).read_text(encoding="utf8")
        base = set(growth_single.derive(frozen).splitlines())
        for mode, lost in (("site", 3), ("plain", 2)):
            derived = growth_cause.derive(frozen, mode)
            self.assertEqual(lost, len(base - set(derived.splitlines())), mode)
            self.assertEqual(derived.count("{"), derived.count("}"))
            for text in ("SEED = 3770L;", "HOLD_TICKS = 40;", "RADIUS = 4;", "chunks.addRegionTicket(TICKET, pos, 0, pos);"):
                self.assertEqual(1, derived.count(text), text)
        self.assertNotIn(growth_control.MARKER, growth_cause.derive(frozen, "site"))

    def test_run_keeps_the_strict_verdict_and_the_settings(self):
        script, setup, original = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in (
            "alpha3-growth-cause.sh", "alpha3-growth-cause.init.gradle", "alpha3-growth.init.gradle"))
        order = [script.index(text) for text in (
            "!= github-hosted", "growth_cause.py prepare", "--download --zct-only", "gradlew", "alpha3-growth-single.init.gradle",
            "growth_cause.py strict", "growth_cause.py judge", 'exit "$strict"', 'exit "$result"')]
        self.assertEqual(sorted(order), order)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")] for text in (setup, original)]
        self.assertEqual(*options)
        self.assertIn("mode == 'site' ? '205' : '201'", setup)


if __name__ == "__main__":
    unittest.main()
