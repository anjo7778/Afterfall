"""Offline checks for land_owners.py on synthetic places and exits. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import explore_check
import explore_places
import land_owners
import structure_trace
import tile_owner

REPO = Path(__file__).resolve().parents[2]
SHAFT = "minecraft:mineshaft"
CORRIDOR = SHAFT, structure_trace.CORRIDOR, (0, 10, 0, 2, 12, 14)
STONE, FENCE = "minecraft:stone", "minecraft:oak_fence"


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


class LandTest(unittest.TestCase):
    def test_a_block_without_an_owner_is_named_with_its_place(self):
        def judge(blocks, pieces):
            found = {(1, 11, 0): STONE, (1, 11, 20): STONE, (-3, 11, 5): STONE, (9, 11, 5): STONE, (1, 9, 5): STONE, (1, 14, 5): STONE} | blocks
            return land_owners.judge_filled((1, 11, 5), lambda at: found.get(at, "minecraft:air"), pieces)

        result, text = judge({(5, 11, 5): FENCE}, [CORRIDOR])
        self.assertEqual("BETWEEN", result)
        self.assertIn(f"{FENCE} at (5, 11, 5) has no owner, nearest mine piece {structure_trace.CORRIDOR} {CORRIDOR[2]} is 3 blocks away", text)
        self.assertIn("the save holds no mine", judge({(5, 11, 5): FENCE}, [])[1])
        result, text = judge({(2, 11, 5): FENCE}, [CORRIDOR])  # Inside the piece, where a mine puts it.
        self.assertEqual("STRUCTURE", result)
        self.assertNotIn("has no owner", text)

    def test_the_land_is_judged_with_the_same_rules(self):
        site, near, far = (201, -122), (208, -120), (228, -122)
        seen = []

        def saves(root, step):
            seen.append((step, explore_check.area(0), structure_trace.judge_filled is land_owners.judge_filled))
            return len(seen)  # 1 for the site, 2 for the land.

        before, area = {site: b"", near: b""}, explore_check.area
        with (mock.patch.object(land_owners.save_check, "full_chunks", side_effect=lambda world: before | ({far: b""} if world.name == "2" else {})),
              mock.patch.object(land_owners, "KNOWN_SAVES", side_effect=saves)):
            self.assertEqual([1, 2], quiet(land_owners.owners, Path("nowhere"))[0])
        self.assertEqual([((1, 2), area(0), True), ((1, 2), {near}, True)], seen)  # Land that was new in the second copy is left out.
        self.assertIs(area, explore_check.area)
        self.assertIs(land_owners.KNOWN_FILLED, tile_owner.judge_filled)
        self.assertIs(land_owners.KNOWN_SAVES, structure_trace.judge_saves)
        with (mock.patch.object(land_owners.save_check, "full_chunks", return_value={site: b""}),
              mock.patch.object(land_owners, "KNOWN_SAVES", return_value=0)):
            codes, out = quiet(land_owners.owners, Path("nowhere"))
        self.assertEqual([0, 2], codes)
        self.assertIn("MISSING No explored land", out)

    def test_strict_report_and_exits_stay_separate(self):
        def run(*, codes=(0, 0), strict=0, found=(0, 0), copies=(1, 2)):
            def places(root):
                self.assertEqual(((1, 2),), explore_places.STEPS)
                return strict

            with TemporaryDirectory() as folder:
                root = Path(folder)
                (root / "logs").mkdir()
                for number in (1, 2):
                    rows = "start scope=zct screen=title", f"ready pass={number} chunks=81", f"copied pass={number}", f"DONE pass={number}"
                    (root / f"logs/part{number}.log").write_text("\n".join(f"AF_ZCT_SAVE {row}" for row in rows), encoding="utf8")
                for number in copies:
                    (root / f"copies/{number}").mkdir(parents=True)
                    (root / f"copies/{number}/level.dat").touch()
                with mock.patch.object(explore_places, "judge", side_effect=places), mock.patch.object(land_owners, "owners", return_value=list(found)):
                    return quiet(land_owners.main, ["judge", folder, "--exits", *map(str, codes)])

        for wanted, text, options in ((0, "strict 0, site owners 0, land owners 0", {}), (1, "strict 1, site owners 0, land owners 2", {"strict": 1, "found": (0, 2)}),
                                      (2, "land owners 2", {"found": (0, 2)}), (1, "FAIL Process 2: The client exited with 1", {"codes": (0, 1)}),
                                      (1, "Not both saves exist", {"copies": (1,)})):
            with self.subTest(text):
                code, out = run(**options)
                self.assertEqual(wanted, code, out)
                self.assertIn(text, out)
                self.assertIn("RELEASE: BLOCKED", out)
        self.assertEqual(2, len(explore_places.STEPS))

    def test_script_runs_the_two_submitted_processes(self):
        script, kept = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in ("alpha3-land-owners.sh", "alpha3-city-home.sh"))
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "explore_places.py prepare", "sha256sum", "sha512sum",
                                                 "alpha3ExplorePart=1", "alpha3HomePart=2", "land_owners.py judge")]
        self.assertEqual(sorted(order), order)
        for line in kept.splitlines():
            if "https://cdn" in line or "sum -c" in line or "init.gradle" in line and "HomePart=3" not in line:
                self.assertIn(line, script)  # The same pinned files and the same game processes.
        for text in ("rm -", "upload-artifact", "HomePart=3"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
