"""Offline checks for death_check.py on synthetic records and logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import death_check
import explore_check

REPO = Path(__file__).resolve().parents[2]
LINES = {"place": "x=3200 y=77 z=-1960 distance=25", "fight": "ticks=100 distance=20 health=20.0",
         "died": "own=true bleeding=48 infection=3590 cause=mob", "dropped": "entities=2 x=3182 y=77 z=-1944",
         "respawned": "alive=true health=20.0 bleeding=0 infection=0 mode=survival distance=3700"}


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


def item(name, count, slot=0):
    return {"Slot": slot, "id": f"minecraft:{name}", "count": count}


def ground(**counts):
    """Dropped stacks by a made-up UUID."""
    return {name: {"id": "minecraft:item", "Age": 60, "Item": {"id": f"minecraft:{name.rstrip('_')}", "count": count}}
            for name, count in counts.items()}


def run(records=None, drops=None, saves=None, repeated=None):
    """Judge a good run, with some records replaced. The two stacks of bread merge before the save."""
    start, end = [item("bread", 2), item("bread", 3, 1), item("coal", 4, 2)], [item("bread", 5), item("coal", 4, 1)]
    record = {"2-fresh": ({}, start), "2-respawned": ({}, []), "3-loaded": ({}, []), "3-taken": ({}, end)} | (records or {})
    disk = {"1": ({}, start), "2": ({}, []), "3": ({}, end)} | (saves or {})
    merged = ground(bread=5, coal=4)
    found = {"2-dropped": ground(bread=2, bread_=3, coal=4), "3-found": merged, "1": {}, "2": merged, "3": {}} | (drops or {})
    with (mock.patch.object(death_check, "live", side_effect=lambda root, moment: record[moment]),
          mock.patch.object(death_check, "disk", side_effect=lambda world, places: disk[world.name]),
          mock.patch.object(death_check, "live_drops", side_effect=lambda root, moment: found[moment]),
          mock.patch.object(death_check, "saved_drops", side_effect=lambda world, _: (found[world.name], (repeated or {}).get(world.name, [])))):
        return quiet(death_check.check_items, Path("nowhere"), ["bread", "bread_", "coal"])[0]


class ItemsTest(unittest.TestCase):
    def test_everything_comes_back(self):
        self.assertEqual(([], []), run())

    def test_lost_doubled_or_changed_items_fail(self):
        less, end = ground(bread=5), [item("bread", 5), item("coal", 4, 1)]
        for options, wanted in (
                ({"saves": {"1": ({}, [])}}, "First restart"), ({"drops": {"2-dropped": less}}, "Death: lost [('minecraft:coal', 4)]"),
                ({"drops": {"2": less}}, "Save after the respawn: lost"), ({"drops": {"3-found": less}}, "Return after the restart: lost"),
                ({"drops": {"3-found": ground(bread=6, coal=4)}}, "gained [('minecraft:bread', 1)]"),
                ({"records": {"2-respawned": ({}, end)}}, "Respawn: the player still carries"),
                ({"saves": {"2": ({}, end)}}, "Save after the respawn: the player still carries"),
                ({"records": {"3-loaded": ({}, None)}}, "Second restart: no player inventory"),
                ({"records": {"3-taken": ({}, end[:1])}}, "Picking everything up: lost"), ({"saves": {"3": ({}, end[:1])}}, "Third save"),
                ({"drops": {"3": ground(coal=4)}}, "Copy 3 still holds 1"), ({"repeated": {"2": ["minecraft:item"]}}, "Copy 2: entity saved twice")):
            with self.subTest(wanted):
                failures, _ = run(**options)
                self.assertTrue(any(wanted in failure for failure in failures), failures)

    def test_an_empty_inventory_proves_nothing(self):
        none = {}, []
        failures, review = run(records={"2-fresh": none, "3-taken": none}, saves={"1": none, "3": none},
                               drops={"2-dropped": {}, "2": {}, "3-found": {}})
        self.assertEqual([], failures)
        self.assertIn("carried nothing", review[0])


class VerdictTest(unittest.TestCase):
    def run_judge(self, *, codes=(0, 0, 0), died=True, items=((), ()), saves=(), **lines):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            for name in ("live", "logs"):
                (root / name).mkdir()
            for number in (1, 2, 3):
                marks = ["start scope=zct screen=title", f"ready pass={number} chunks=81", f"copied pass={number}", f"DONE pass={number}"]
                text = [f"AF_ZCT_SAVE {line}" for line in marks]
                if number == 2:
                    text += [f"AF_ZCT_DEATH {kind} {line}" for kind, line in (LINES | lines if died else lines).items()]
                (root / f"logs/part{number}.log").write_text("\n".join(text), encoding="utf8")
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            if died:
                (root / "live/dropped.txt").write_text("a\nb\n", encoding="utf8")
            with (mock.patch.object(death_check, "check_items", return_value=tuple(map(list, items))),
                  mock.patch.object(death_check, "check_saves", return_value=list(saves))):
                return quiet(death_check.main, [str(root), "--exits", *map(str, codes)])

    def test_exits(self):
        back = LINES["respawned"]
        for expected, wanted, options in (
                (0, "PASSED", {}), (1, "FAIL lost", {"items": (("lost",), ())}), (1, "FAIL Loot at", {"saves": ("Loot at",)}),
                (1, "exited with 1", {"codes": (0, 0, 1)}),
                (1, "30 seconds of bleeding", {"respawned": back.replace("bleeding=0", "bleeding=30")}),
                (1, "seconds of infection", {"respawned": back.replace("infection=0", "infection=3000")}),
                (1, "did not come back alive", {"respawned": back.replace("alive=true", "alive=false")}),
                (2, "No death", {"died": False, "codes": (0, 0, 1), "stop": "reason=survived health=9.0"}),
                (1, "exited with 1", {"died": False, "codes": (0, 1, 1), "stop": "reason=survived health=9.0"})):
            with self.subTest(options):
                code, out = self.run_judge(**options)
                self.assertEqual(expected, code, out)
                self.assertIn(wanted, out)
                self.assertIn("RELEASE: BLOCKED", out)

    def test_an_unproven_death_is_incomplete(self):
        def events(**changed):
            log = "\n".join(f"AF_ZCT_DEATH {kind} {line}" for kind, line in (LINES | changed).items() if line)
            return quiet(death_check.check_events, death_check.read(log))[0]

        self.assertEqual(([], []), events())
        for wanted, changed in (("did not kill", {"died": "own=false bleeding=48 infection=0 cause=fall"}),
                                ("without an open wound", {"died": "own=true bleeding=0 infection=0 cause=mob"}), ("no complete record", {"respawned": ""})):
            with self.subTest(wanted):
                failures, review = events(**changed)
                self.assertEqual(([], 1), (failures, len(review)))
                self.assertIn(wanted, review[0])


class FilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_fixture_sets_no_result(self):
        text = self.read("src/citydeath/java/dev/afterfall/DeathCheck.java")
        for part in ("setBlock", "setTarget", ".hurt(", ".kill(", "injure(", "expose(", "setHealth", "setItem(", "RegionTicket", ".discard(", "getNavigation().moveTo"):
            self.assertNotIn(part, text)
        self.assertEqual(1, text.count("addFreshEntity("))
        self.assertIn(f"SEED = {explore_check.SEED}L;", text)
        street = "STREET = new BlockPos(3182, 77, -1944);"
        for source in (text, self.read("src/cityencounter/java/dev/afterfall/CityEncounter.java")):
            self.assertIn(street, source)
        self.assertNotIn("citydeath", self.read("build.gradle"))

    def test_script(self):
        script = self.read("tools/alpha3-city-death.sh")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "explore_places.py prepare", "sha256sum", "sha512sum",
                                                 "alpha3ExplorePart=1", "alpha3DeathPart=2", "alpha3DeathPart=3", 'death_check.py "$root"')]
        self.assertEqual(sorted(order), order)
        for line in self.read("tools/alpha3-explore-places.sh").splitlines():
            if "https://cdn" in line or "sum -c" in line:
                self.assertIn(line, script)  # The same pinned files.
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
