"""Offline checks for land_check.py on synthetic records and logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import re
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import explore_check
import explore_far_check
import land_check
import loot_limit_trial

REPO = Path(__file__).resolve().parents[2]
BOX = (3350, 70, -1940)
HELD = {"land": "9", "item": "uuid-item", "stand": "uuid-stand", "boxes": [BOX]}


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


def item(name, slot=0, count=3):
    return {"Slot": slot, "id": f"minecraft:{name}", "count": count}


def box(*items):
    return {BOX: {"id": "minecraft:barrel", "Items": list(items)}}


def dropped(count=3):
    return {"id": "minecraft:item", "Pos": [1.0, 2.0, 3.0], "Age": 50, "Item": {"id": "minecraft:coal", "count": count}}


def stand(*armor):
    return {"id": "minecraft:armor_stand", "Pos": [3.0, 2.0, 3.0], "ArmorItems": [{}, {}, {}, *armor], "HandItems": [{}, {}],
            "attributes": [{"id": "minecraft:generic.max_health", "base": 20.0}]}


HELMET = {"id": "minecraft:iron_helmet", "count": 1, "components": {"minecraft:damage": 7}}


def run(records=None, things=None, saves=None, repeated=None):
    """Judge a good run, with some records replaced."""
    # The player brings bread and coal, stores the bread, takes the apple and drops the coal.
    start = [item("bread"), item("coal", 1)]
    rest = box(item("bone"), item("bread", 1)), [item("apple")]
    end = box(), [item("apple"), item("coal", 1), item("bone", 2), item("bread", 3), {"Slot": -106, **HELMET}]
    record = {"2-fresh": ({BOX: {"id": "minecraft:barrel", "LootTable": "zct_cities:chests/office"}}, start),
              "2-opened": (box(item("bone"), item("apple", 1)), None), "3-taken": end,
              **{moment: rest for moment in ("2-left", "2-back", "2-returned", "3-loaded")}} | (records or {})
    disk = {"1": ({}, start), "2": rest, "3": end} | (saves or {})
    both = {"item": dropped(), "stand": stand(HELMET)}
    held = {moment: both for moment in (*land_check.KEPT, "1", "2")} | {"3": {"stand": stand({})}} | (things or {})
    with (mock.patch.object(land_check, "live", side_effect=lambda root, moment: record[moment]),
          mock.patch.object(land_check, "disk", side_effect=lambda world, places: disk[world.name]),
          mock.patch.object(land_check, "live_things", side_effect=lambda root, moment: held[moment]),
          mock.patch.object(land_check, "saved_things", side_effect=lambda world, _: (held[world.name], (repeated or {}).get(world.name, [])))):
        return quiet(land_check.check_items, Path("nowhere"), HELD)[0]


class ItemsTest(unittest.TestCase):
    def test_everything_survives(self):
        self.assertEqual(([], []), run())

    def test_changes_in_the_containers_and_the_inventory_fail(self):
        rest = box(item("bone"), item("bread", 1)), [item("apple")]
        table = {BOX: {"id": "minecraft:barrel", "LootTable": "zct_cities:chests/office"}}
        for options, wanted in (
                ({"records": {"2-back": (box(item("bone")), rest[1])}}, "Leaving until"),
                ({"records": {"2-back": (table, rest[1])}}, "Return: container"),
                ({"records": {"2-returned": ({}, rest[1])}}, "is missing"),
                ({"records": {"3-loaded": (rest[0], [])}}, "Second restart"),
                ({"records": {"2-left": (rest[0], [item("apple", count=4)])}}, "Trading in the new land: items not conserved"),
                ({"saves": {"1": ({}, [])}}, "First restart"),
                ({"saves": {"3": (box(), [])}}, "Third save"),
                ({"records": {"3-taken": (box(item("bone")), [])}}, "Taking everything back: items not conserved"),
                ({"records": {"3-taken": (box(item("bone")), [])}}, "not empty")):
            with self.subTest(wanted):
                failures, _ = run(**options)
                self.assertTrue(any(wanted in failure for failure in failures), failures)

    def test_a_lost_changed_or_doubled_entity_fails(self):
        good = {"item": dropped(), "stand": stand(HELMET)}
        for options, wanted in (
                ({"things": {"2-back": {"stand": good["stand"]}}}, "2-back: the item is gone"),
                ({"things": {"2": {"item": good["item"]}}}, "copy 2: the stand is gone"),
                ({"things": {"3-loaded": good | {"item": dropped(2)}}}, "3-loaded: the item changed"),
                ({"things": {"2-back": good | {"stand": stand({})}}}, "2-back: the stand changed"),
                ({"things": {"3-loaded": good | {"stand": stand({**HELMET, "components": {}})}}}, "3-loaded: the stand changed"),
                ({"things": {"3": good}}, "only the empty stand"), ({"things": {"3": {}}}, "only the empty stand"),
                ({"repeated": {"2": ["minecraft:item in chunk (209, -122)"]}}, "Copy 2: entity saved twice")):
            with self.subTest(wanted):
                failures, _ = run(**options)
                self.assertTrue(any(wanted in failure for failure in failures), failures)

    def test_missing_evidence_never_passes(self):
        good = run()
        self.assertEqual([], good[1])
        gone = {moment: {"stand": stand(HELMET)} for moment in (*land_check.KEPT, "2")}
        self.assertIn("The item was not recorded when the player left", run(things=gone)[1])
        self.assertTrue(any("not recorded as unopened" in text for text in run(records={"2-fresh": (box(), [])})[1]))
        # Nothing was moved in the container.
        self.assertTrue(any("Not both ways" in text for text in run(records={"2-opened": (box(item("bone"), item("bread", 1)), None)})[1]))


class VerdictTest(unittest.TestCase):
    def run_judge(self, *, codes=(0, 0, 0), away="chunks=81 land=0 unloaded=81", held=True, items=((), ()), saves=((), ())):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            for name in ("live", "logs"):
                (root / name).mkdir()
            for number in (1, 2, 3):
                lines = ["start scope=zct screen=title", f"ready pass={number} chunks=81", f"copied pass={number}", f"DONE pass={number}"]
                text = "\n".join(f"AF_ZCT_SAVE {line}" for line in lines)
                text += f"\nAF_ZCT_LAND {f'away {away}' if held else 'inadequate east=-9'}" if number == 2 else ""
                (root / f"logs/part{number}.log").write_text(text, encoding="utf8")
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            if held:
                lines = "land 9", "item uuid-item", "stand uuid-stand", "box " + " ".join(map(str, BOX))
                (root / "live/held.txt").write_text("\n".join(lines) + "\n", encoding="utf8")
                self.assertEqual(HELD, land_check.read_held(root))
            with (mock.patch.object(land_check, "check_items", return_value=tuple(map(list, items))),
                  mock.patch.object(land_check, "check_saves", return_value=tuple(map(list, saves)))):
                return quiet(land_check.main, ["judge", str(root), "--exits", *map(str, codes)])

    def test_exits(self):
        for expected, options in (
                (0, {}), (1, {"items": (("lost",), ())}), (1, {"saves": (("lost",), ())}), (1, {"codes": (0, 0, 1)}),
                (2, {"items": ((), ("open",))}), (2, {"away": "chunks=81 land=3 unloaded=78"}),
                (2, {"held": False, "codes": (0, 0, 1)}), (1, {"held": False, "codes": (0, 1, 1)})):
            with self.subTest(options):
                code, out = self.run_judge(**options)
                self.assertEqual(expected, code, out)
                self.assertIn("RELEASE: BLOCKED", out)

    def test_old_land_and_other_containers(self):
        chunk, held = (BOX[0] // 16, BOX[2] // 16), HELD
        for first, second, problems, expected in (
                (set(), {chunk}, [], (0, 0)), ({chunk}, {chunk}, [], (0, 1)), (set(), set(), [], (1, 0)), (set(), {chunk}, ["Loot at"], (2, 0))):
            with (self.subTest((first, second, problems)), mock.patch.object(land_check.same_save_guns, "check_profile", return_value=[]),
                  mock.patch.object(land_check.save_check, "full_chunks", side_effect=[dict.fromkeys(first), dict.fromkeys(second)]),
                  mock.patch.object(land_check.save_check, "check", return_value=problems) as check):
                failures, review = quiet(land_check.check_saves, Path("nowhere"), held)[0]
                self.assertEqual(expected, (len(failures), len(review)))
                self.assertEqual([BOX], check.call_args.args[3])  # Only the opened ones may differ.


class FilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_fixture(self):
        text, (x, z) = self.read("src/cityland/java/dev/afterfall/LandCheck.java"), explore_check.CENTER
        for part in (f"SEED = {explore_check.SEED}L;", f"CENTER = new ChunkPos({x}, {z});", f"FAR = {explore_far_check.FAR};",
                     f"RADIUS = {explore_check.RADIUS};"):
            self.assertEqual(1, text.count(part), part)
        plans = [re.findall(r'"(\w+)"', plan) for plan in re.findall(r"\? List\.of\((.+?)\)\n\s+: List\.of\((.+?)\);", text)[0]]
        hands = re.findall(r'"(\w+)"', re.search(r"HANDS = Set\.of\((.+?)\);", text)[1])
        moments = [f"{part}-{name}" for part, plan in zip((2, 3), plans) for name in plan if name not in (*hands, "away")]
        self.assertEqual(["2-fresh", *land_check.KEPT, "3-taken"], moments)
        for part in ("setBlock", "RegionTicket", "level.getChunk(", "setItem(", "addFreshEntity", ".discard("):
            self.assertNotIn(part, text)
        self.assertNotIn("cityland", self.read("build.gradle"))

    def test_trial_fix_covers_the_three_known_items(self):
        text = land_check.derive(self.read(loot_limit_trial.FROZEN))
        for kind in ("blood_pack", "rgn", "molotov"):
            self.assertEqual(1, text.count(f'"lrtactical:{kind}"'), kind)
        self.assertIn("kind.subList(1, kind.size()).contains(data.getString(kind.get(0)))", text)
        with self.assertRaises(ValueError):
            land_check.derive(text)

    def test_script(self):
        script = self.read("tools/alpha3-city-land.sh")
        order = [script.index(text) for text in (
            "!= github-hosted", "neo_version=21.1.262", "explore_places.py prepare", "land_check.py prepare", "sha256sum", "sha512sum",
            "alpha3ExplorePart=1", "alpha3LandPart=2", "alpha3LandPart=3", "land_check.py judge")]
        self.assertEqual(sorted(order), order)
        for line in self.read("tools/alpha3-explore-places.sh").splitlines():
            if "https://cdn" in line or "sum -c" in line:
                self.assertIn(line, script)  # The same pinned files.
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
