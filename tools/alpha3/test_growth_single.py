"""Offline checks for growth_single.py. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import growth_order
import growth_seam
import growth_single

REPO = Path(__file__).resolve().parents[2]


class GrowthSingleTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def run_tool(self, *args):
        with redirect_stdout(StringIO()) as out:
            code = growth_single.main([*map(str, args)])
        return code, out.getvalue()

    def test_every_process_must_show_one_worker(self):
        (self.root / "logs").mkdir()
        for part in (1, 2, 3, 4):
            (self.root / f"logs/part{part}.log").write_text(
                f"AF_ZCT_GROWTH workers part={part} count=1\nAF_ZCT_GROWTH time part={part} chunks=81 ms=61500", encoding="utf8")
        code, out = self.run_tool("workers", self.root)
        self.assertEqual(0, code, out)
        self.assertIn("Process 4: 81 chunks complete 61.5 s", out)
        for text in ("AF_ZCT_GROWTH workers part=3 count=3", "", "AF_ZCT_GROWTH workers part=2 count=1"):
            (self.root / "logs/part3.log").write_text(text, encoding="utf8")
            code, out = self.run_tool("workers", self.root)
            self.assertEqual(1, code, out)
            self.assertIn("FAIL Process 3: expected one background worker", out)

    def test_kinds_are_counted_for_each_chunk_and_reason(self):
        coal = growth_order.OPEN, "minecraft:stone", "minecraft:stone", "minecraft:coal_ore", "minecraft:air", "minecraft:biomes"
        vine = growth_order.SAME, "minecraft:air", "minecraft:vine[up=true]", "minecraft:vine[up=true]", "nothing", "missing"
        with redirect_stdout(StringIO()):
            growth_order.write_list(self.root / "blocks.tsv", {(3280, 5, -2016): coal, (3281, 5, -2016): coal, (3152, 70, -1968): vine})
        code, out = self.run_tool("kinds", self.root / "blocks.tsv")
        self.assertEqual(0, code)
        self.assertIn(f"KINDS (205, -126) {growth_order.OPEN}: 2 places, 1 kinds, first 1: 2x stone > stone > coal_ore", out)
        self.assertIn(f"KINDS (197, -123) {growth_order.SAME}: 1 places, 1 kinds, first 1: 1x air > vine > vine", out)

    def test_fixture_only_adds_lines_to_the_seam_trial(self):
        frozen = (REPO / growth_order.FROZEN).read_text(encoding="utf8")
        seam, derived = growth_seam.derive(frozen), growth_single.derive(frozen)
        self.assertEqual(set(), set(seam.splitlines()) - set(derived.splitlines()))
        self.assertEqual(len(seam.splitlines()) + 6, len(derived.splitlines()))
        self.assertEqual(derived.count("{"), derived.count("}"))

    def test_one_worker_stays_inside_this_trial_and_strict_wins(self):
        script = (REPO / "tools/alpha3-growth-single.sh").read_text(encoding="utf8")
        order = [script.index(text) for text in (
            "!= github-hosted", "growth_single.py prepare", "--download --zct-only", "gradlew", "growth_seam.py strict",
            "growth_single.py workers", "growth_seam.py judge", 'exit "$strict"', 'exit "$workers"', 'exit "$result"')]
        self.assertEqual(sorted(order), order)
        files = [REPO / "build.gradle", REPO / "gradle.properties", *(REPO / "tools").glob("*.gradle"), *(REPO / "tools").glob("*.sh")]
        users = [path.name for path in files if "max.bg.threads" in path.read_text(encoding="utf8", errors="replace")]
        self.assertEqual(["alpha3-growth-single.init.gradle"], users)


if __name__ == "__main__":
    unittest.main()
