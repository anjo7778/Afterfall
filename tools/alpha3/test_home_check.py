"""Offline checks for home_check.py on synthetic records, logs and rows. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import re
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import explore_check
import explore_far_check
import explore_places
import home_check
import structure_trace

REPO = Path(__file__).resolve().parents[2]
MARKER, CHEST, OFFICE = (3180, 77, -1946), (3183, 77, -1946), (3185, 69, -1935)
AIR, GRASS = "minecraft:air", "minecraft:grass_block[snowy=false]"


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


def item(slot, count=3):
    return {"Slot": slot, "id": "minecraft:bread", "count": count}


def box(*items):
    return {"id": "minecraft:chest", "Items": list(items)}


def visits(**changed):
    """Every record and save of a good run as (containers, inventory). Names in changed use _ for -."""
    city = {OFFICE: {"id": "minecraft:barrel", "LootTable": "zct_cities:chests/office", "LootTableSeed": 5}}
    carried, stored, taken = (city, [item(0)]), (city | {CHEST: box(item(0))}, []), (city | {CHEST: box()}, [item(4)])
    found = {"1-fresh": (city, []), "1-left": carried, "disk-1": carried, "2-loaded": carried, "2-stored": stored, "2-back": stored,
             "2-returned": stored, "disk-2": stored, "3-loaded": stored, "3-taken": taken, "disk-3": taken}
    return found | {name.lstrip("v").replace("_", "-"): value for name, value in changed.items()}


class ItemsTest(unittest.TestCase):
    def judge(self, **changed):
        found = visits(**changed)
        with (mock.patch.object(home_check, "live", side_effect=lambda root, name: found[name]),
              mock.patch.object(home_check, "disk", side_effect=lambda world, places: found[f"disk-{world.name}"])):
            return quiet(home_check.check_items, Path("nowhere"), CHEST)[0]

    def test_all_items_come_back(self):
        self.assertEqual(([], []), self.judge())

    def test_lost_doubled_or_changed_items_fail(self):
        good = visits()
        city, full = good["1-fresh"][0], good["2-stored"]
        for changed, wanted in (
                ({"v2_back": (city | {CHEST: box()}, [])}, "Leaving until"), ({"v2_back": (city, [])}, "is missing"),
                ({"v3_loaded": (city | {CHEST: box(item(0, 2))}, [])}, "Second restart"),
                ({"v2_stored": (city | {CHEST: box(item(0, 4))}, [])}, "Storing: items not conserved"),
                ({"v3_taken": (full[0], [item(4)])}, "Taking back: items not conserved"),
                ({"v3_taken": (full[0], [])}, "missing or not empty"),
                ({"v2_loaded": (city, [])}, "First restart"), ({"disk_3": good["2-stored"]}, "Third save"),
                ({"v3_loaded": (full[0] | {OFFICE: box(item(1))}, [])}, "Second restart")):
            with self.subTest(wanted):
                failures, _ = self.judge(**changed)
                self.assertTrue(any(wanted in failure for failure in failures), failures)

    def test_an_empty_chest_proves_nothing(self):
        city, carried = visits()["1-fresh"][0], [item(0)]
        empty = city | {CHEST: box()}, carried
        failures, review = self.judge(**{name: empty for name in (
            "v2_stored", "v2_back", "v2_returned", "disk_2", "v3_loaded", "v3_taken", "disk_3")})
        self.assertEqual([], failures)
        self.assertIn("never held an item", review[0])


class BlocksTest(unittest.TestCase):
    def test_marker_chest_and_ground(self):
        def judge(**changed):
            chest = f"{home_check.CHEST}[facing=north,type=single,waterlogged=false]"
            states = {MARKER: [AIR, home_check.MARKER, home_check.MARKER], CHEST: [AIR, chest, chest]}
            states |= {(x, y - 1, z): ["zct_cities:road"] * 3 for x, y, z in states} | changed.get("states", {})
            with mock.patch.object(home_check.explore_change_check, "block_at", side_effect=lambda side, pos: states[pos][side]):
                return quiet(home_check.check_home_blocks, (0, 1, 2), MARKER, CHEST)[0]

        self.assertEqual([], judge())
        for pos, states in ((MARKER, [AIR, home_check.MARKER, AIR]), (MARKER, ["zct_cities:lamp", home_check.MARKER, home_check.MARKER]),
                            (CHEST, [AIR, AIR, AIR]), ((3180, 76, -1946), ["zct_cities:road", AIR, AIR]), ((3183, 76, -1946), ["unknown"] * 3)):
            with self.subTest((pos, states)):
                self.assertEqual(1, len(judge(states={pos: states})))

    def saves(self, *rows, problems=None, code=0):
        """check_saves with the reports of the earlier checks given. rows are the changed blocks of one step."""
        problems = problems or ([f"New container {home_check.CHEST} at {CHEST}"], [f"Contents at {CHEST} changed"])

        def judge(root):
            list(explore_places.changed({}, {}, set()))
            return code

        with (mock.patch.object(home_check.save_check, "full_chunks"), mock.patch.object(home_check, "check_home_blocks", return_value=[]),
              mock.patch.object(home_check.same_save_guns, "check_profile", return_value=[]),
              mock.patch.object(home_check.save_check, "check", side_effect=[list(part) for part in problems]),
              mock.patch.object(home_check.entity_life, "read_life", return_value=([], [])),
              mock.patch.object(explore_check, "check_entities", return_value=([], [], [])),
              mock.patch.object(home_check, "KNOWN_CHANGED", return_value=rows), mock.patch.object(explore_places, "judge", side_effect=judge)):
            return quiet(home_check.check_saves, Path("nowhere"), (MARKER, CHEST), ["", "", ""])[0]

    def test_only_the_two_placed_blocks_are_expected(self):
        placed = (MARKER, AIR, home_check.MARKER, []), (CHEST, AIR, f"{home_check.CHEST}[facing=north]", [])
        self.assertEqual(([], [], []), self.saves(*placed))
        for row, sculk in (((MARKER, "zct_cities:lamp", home_check.MARKER, []), 0), ((MARKER, home_check.MARKER, AIR, []), 0),
                           (((1, 2, 3), AIR, home_check.MARKER, []), 0), (((1, -40, 3), "minecraft:sculk", AIR, []), 1)):
            with self.subTest(row):
                failures, broken, review = self.saves(*placed, row)
                self.assertEqual(([], [], 1), (failures, broken, len(review)))
                self.assertIn(f"1 other blocks changed, {sculk} of them sculk, first at {row[0]}", review[0])
        self.assertIn("may be damage", self.saves(code=1)[1][0])
        self.assertIn("without a proven cause", self.saves(code=2)[2][0])

    def test_other_changed_containers_fail_and_the_acts_must_show(self):
        new, emptied = f"New container {home_check.CHEST} at {CHEST}", f"Contents at {CHEST} changed"
        for problems, wanted in ((([new, "Loot at (1, 2, 3) changed"], [emptied]), "Loot at"), (([], [emptied]), "does not show"),
                                 (([new], []), "does not show"), (([new], [emptied, new]), "Copy 2 to 3: New container")):
            with self.subTest(problems):
                failures, *_ = self.saves(problems=problems)
                self.assertEqual(1, len(failures))
                self.assertIn(wanted, failures[0])

    def test_eaten_grass_is_a_cause_only_where_it_was_recorded(self):
        found = {}

        def judge(root, step):
            chain = explore_places.read_trace(root, step[1])[0].get((3240, 87, -1900), [])
            found[step] = [structure_trace.cause(before, "minecraft:dirt", chain)[0] for before in (GRASS, "zct_cities:road")]
            return 2 if step == (1, 2) else 0

        with TemporaryDirectory() as folder, mock.patch.object(structure_trace, "judge_saves", side_effect=judge):
            root = Path(folder)
            for name in ("live", "logs"):
                (root / name).mkdir()
            for part in (2, 3):
                (root / f"live/trace-part{part}.tsv").write_text(f"closed\t{part}\t0\tfalse\n", encoding="utf8")
            (root / "logs/part2.log").write_text("AF_ZCT_GRASS eaten x=3240 y=87 z=-1900\n", encoding="utf8")
            self.assertEqual(2, quiet(home_check.tiles, root)[0])
        self.assertEqual({(1, 2): ["a sheep ate the grass", None], (2, 3): [None, None]}, found)
        self.assertIsNone(explore_places.step_rule(GRASS, "minecraft:dirt", home_check.EATEN[1]))  # The strict rules stay.
        self.assertIs(home_check.KNOWN_CHANGED, explore_places.changed)


class VerdictTest(unittest.TestCase):
    def run_judge(self, *, codes=(0, 0, 0), away="chunks=81 site=0 unloaded=81", home=True, items=((), ()), saves=((), (), ())):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            for name in ("live", "logs"):
                (root / name).mkdir()
            for number in (1, 2, 3):
                lines = ["start scope=zct screen=title", f"ready pass={number} chunks=81", f"copied pass={number}", f"DONE pass={number}"]
                text = "\n".join(f"AF_ZCT_SAVE {line}" for line in lines)
                text += f"\nAF_ZCT_HOME {f'away {away}' if home else 'inadequate places=[]'}" if number == 2 else ""
                (root / f"logs/part{number}.log").write_text(text, encoding="utf8")
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            if home:
                (root / "live/home.txt").write_text(" ".join(map(str, MARKER + CHEST)), encoding="utf8")
            with (mock.patch.object(home_check, "check_items", return_value=tuple(map(list, items))),
                  mock.patch.object(home_check, "check_saves", return_value=tuple(map(list, saves)))):
                return quiet(home_check.main, ["judge", str(root), "--exits", *map(str, codes)])

    def test_two_verdicts(self):
        for expected, home, city, options in (
                (0, "PASSED", "PASSED", {}), (1, "PASSED", "FAILED", {"saves": ((), ("damage",), ())}),
                (2, "PASSED", "INCOMPLETE", {"saves": ((), (), ("7 other blocks changed",))}), (1, "FAILED", "PASSED", {"items": (("lost",), ())}),
                (2, "INCOMPLETE", "PASSED", {"away": "chunks=81 site=3 unloaded=78"}), (1, "FAILED", "PASSED", {"codes": (0, 0, 1)}),
                (2, "INCOMPLETE", "INCOMPLETE", {"home": False, "codes": (0, 0, 1)}), (1, "FAILED", "INCOMPLETE", {"home": False, "codes": (0, 1, 1)})):
            with self.subTest(options):
                code, out = self.run_judge(**options)
                self.assertEqual(expected, code, out)
                for text in (f"HOME VERDICT: {home}", f"CITY VERDICT: {city}", "RELEASE: BLOCKED"):
                    self.assertIn(text, out)
        self.assertIn("inadequate places=[]", self.run_judge(home=False, codes=(0, 0, 1))[1])


class FilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_fixtures(self):
        player, grass = (self.read(f"src/cityhome/java/dev/afterfall/{name}.java") for name in ("HomeCheck", "GrassWatch"))
        x, z = explore_check.CENTER
        for text in (f"SEED = {explore_check.SEED}L;", f"CENTER = new ChunkPos({x}, {z});", f"FAR = new ChunkPos({x} + {explore_far_check.FAR}, {z});",
                     "MARKER = Blocks.GOLD_BLOCK;", "place(player, level, Blocks.CHEST, chest);"):
            self.assertEqual(1, player.count(text), text)
        plans = [re.findall(r'"(\w+)"', plan) for plan in re.findall(r"\? List\.of\((.+?)\)\n\s+: List\.of\((.+?)\);", player)[0]]
        moments = [f"{part}-{name}" for part, plan in zip((2, 3), plans) for name in plan if name not in ("build", "away", "open", "take")]
        self.assertEqual(list(home_check.MOMENTS), moments)
        self.assertEqual("back", plans[0][plans[0].index("away") + 1])  # The street must be loaded before the player goes there.
        for text in ("setBlock", "RegionTicket", "level.getChunk(", "setItem("):
            self.assertNotIn(text, player)
        for text in ("setBlock", "setCanGrief", "setCanceled", "level.getChunk("):
            self.assertNotIn(text, grass)
        self.assertNotIn("cityhome", self.read("build.gradle"))

    def test_script(self):
        script = self.read("tools/alpha3-city-home.sh")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "explore_places.py prepare", "sha256sum", "sha512sum",
                                                 "alpha3ExplorePart=1", "alpha3HomePart=2", "alpha3HomePart=3", "home_check.py judge", "home_check.py tiles")]
        self.assertEqual(sorted(order), order)
        for line in self.read("tools/alpha3-explore-places.sh").splitlines():
            if "https://cdn" in line or "sum -c" in line:
                self.assertIn(line, script)  # The same pinned files.
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
