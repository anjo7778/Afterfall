"""Offline checks for growth_pairs.py on invented blocks and small synthetic saves. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import fresh_pair_check
import growth_pairs
import test_growth_check

REPO = Path(__file__).resolve().parents[2]
SECTION = (199, 5, -122)  # Y 80 to 95, above the shop.
COMMON = ("granite", "diorite", "andesite", "tuff", "dirt", "gravel", "coal_ore", "iron_ore", "copper_ore", "clay",
          "moss_block", "sand")
RARE = ("stone_bricks", "calcite", "vine", "fern", "snow")


def place(i, y=80):
    return 3184 + i % 16, y + i // 256, -1952 + i // 16 % 16


def listed(found, **options):
    with redirect_stdout(StringIO()) as out:
        result = growth_pairs.describe(found, **options)
    return result, out.getvalue()


class PairTests(unittest.TestCase):
    def test_the_five_blocks_behind_the_first_twelve_pairs_are_listed(self):
        """The numbers of run 52312536147: 265 blocks elsewhere, 260 of them in the 12 printed pairs."""
        after = [f"minecraft:{name}" for i, name in enumerate(COMMON) for _ in range(22 if i < 8 else 21)]
        after += [f"minecraft:{name}" for name in RARE]
        before = ["minecraft:stone"] * len(after)
        with redirect_stdout(StringIO()) as out:
            _, review = fresh_pair_check.check_blocks({SECTION: before}, {SECTION: after}, ())
        printed = out.getvalue()
        self.assertIn("elsewhere 265", printed)
        for name in RARE:
            self.assertNotIn(f"minecraft:{name}'", printed)
        self.assertEqual(1, len(review))  # The strict check still names a block that is not natural.
        self.assertIn("minecraft:stone_bricks", review[0])

        (strict, person, missing), text = listed([(place(i), *pair) for i, pair in enumerate(zip(before, after))])
        self.assertEqual(((0, 265), True, []), (strict, person, missing))
        for i, name in enumerate(RARE):
            self.assertIn(f"PAIR 1x minecraft:stone to minecraft:{name}, Y 48 to 159, ", text)
            self.assertIn(str(place(260 + i)), text)
        self.assertTrue(text.startswith("PAIR 1x minecraft:stone to minecraft:stone_bricks, Y 48 to 159, NEEDS A PERSON"))
        self.assertIn("Pairs 17, blocks 265, listed pairs 17, listed blocks 265", text)
        self.assertEqual([], growth_pairs.check_totals(printed, strict))

    def test_only_natural_blocks_outside_the_rooms_pass(self):
        stone, sculk = "minecraft:stone", "minecraft:sculk"
        for name, pos, pair, person in (
                ("ore", place(0), (stone, "minecraft:coal_ore"), False),
                ("sculk deep down", place(0, -40), (stone, sculk), False),
                ("sculk near the surface", place(0, 50), (stone, sculk), True),
                ("bricks deep down", place(0, -40), (stone, "minecraft:deepslate_bricks"), True),
                ("turned stairs", place(0), ("minecraft:oak_stairs[facing=north]", "minecraft:oak_stairs[facing=south]"), True),
                ("stone in the shop", (3185, 69, -1930), (stone, "minecraft:air"), True)):
            with self.subTest(name):
                (strict, found, missing), text = listed([(pos, *pair)])
                self.assertEqual((person, []), (found, missing), text)
                self.assertEqual(int(48 <= pos[1] <= 159), sum(strict))
        self.assertIn("(3185, 69, -1930) minecraft:stone to minecraft:air", text)

    def test_a_full_list_is_incomplete_and_drops_common_natural_pairs_first(self):
        found = [(place(i), "minecraft:stone", "minecraft:tuff") for i in range(20)]
        found += [(place(20), "minecraft:stone", "minecraft:clay"), (place(21), "minecraft:stone", "minecraft:bricks")]
        (_, person, missing), text = listed(found, limit=2)
        self.assertTrue(person)
        self.assertEqual(["1 pairs with 20 blocks did not fit into the list"], missing)
        self.assertIn("minecraft:bricks", text)
        self.assertIn("minecraft:clay", text)
        self.assertNotIn("minecraft:tuff", text)

    def test_script_keeps_the_strict_exit(self):
        script = (REPO / "tools/alpha3-growth-complete.sh").read_text(encoding="utf8")
        self.assertLess(script.index("github-hosted ]]"), script.index("alpha3-growth-check.sh \"$@\""))
        self.assertLess(script.index('exit "$game"'), script.index("exit 2; fi"))
        self.assertNotIn("|| true", script)
        for name in ("growth_check.py", "fresh_pair_check.py"):
            self.assertNotIn("growth_pairs", (REPO / "tools/alpha3" / name).read_text(encoding="utf8"))


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class SavedPairTests(unittest.TestCase):
    def test_list_agrees_with_the_strict_report_on_saves(self):
        builder = test_growth_check.GrowthCheckTest()
        builder.setUp()
        self.addCleanup(builder.doCleanups)
        # Section 9 is Y 144 to 159, the highest that the strict check reads.
        builder.worlds(grown={"blocks": {((201, -122), 5): "minecraft:bricks", ((203, -120), 9): "minecraft:tuff"}})
        code, text = builder.run_check()
        self.assertEqual(2, code, text)
        report = builder.root / "report.txt"

        def run():
            with redirect_stdout(StringIO()) as out:
                return growth_pairs.main([str(builder.root), str(report)]), out.getvalue()

        self.assertEqual(2, run()[0])  # No report yet.
        report.write_text(text, encoding="utf8")
        code, out = run()
        self.assertEqual(1, code, out)
        self.assertIn("PAIR 4096x minecraft:stone to minecraft:bricks, Y 48 to 159, NEEDS A PERSON, 100 of 4096", out)
        self.assertIn("PAIR 4096x minecraft:stone to minecraft:tuff, Y 48 to 159, natural, 3 of 4096", out)
        self.assertIn("BLOCK PAIRS: ALL LISTED, some need a person", out)
        report.write_text(text.replace("elsewhere 8192", "elsewhere 8191"), encoding="utf8")
        code, out = run()
        self.assertEqual(2, code, out)
        self.assertIn("INCOMPLETE The strict report counted [(0, 8191)]", out)


if __name__ == "__main__":
    unittest.main()
