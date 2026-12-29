"""Offline checks for explore_rooms.py and city_night_check.py on synthetic blocks, logs and results. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import city_night_check
import explore_check
import explore_places
import explore_rooms
from test_city_population_check import record
from test_explore_change_check import KEY, raw

REPO = Path(__file__).resolve().parents[2]
AIR, STONE, PLANKS, BRICKS = (f"minecraft:{name}" for name in ("air", "stone", "oak_planks", "bricks"))
SHAFT = "minecraft:mineshaft", (-3, -3, -3, 3, 3, 3)
PANE = "minecraft:glass_pane[east=false,north=true,south=true,waterlogged=false,west={}]".format


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


class RoomsTest(unittest.TestCase):
    def fluid(self, blocks, structures=(), rest=STONE):
        """The place is (0, 0, 0). blocks names what stands two blocks away in each direction."""
        found = {tuple(2 * step for step in explore_rooms.SIDES[side]): blocks.get(side, rest) for side in explore_rooms.SIDES}
        return explore_rooms.judge_fluid((0, 0, 0), lambda pos: found.get(pos, AIR), structures)

    def test_material_of_a_minecraft_structure_is_no_room(self):
        both = {"up": PLANKS, "down": PLANKS}
        for blocks, structures, wanted in (
                ({}, (), "CAVE"), (both, (), "INSIDE"), (both, [SHAFT], "STRUCTURE"), ({"up": PLANKS}, (), "BETWEEN"),
                ({}, [SHAFT], "STRUCTURE"), ({"up": "zct:shelf", "down": "zct:shelf"}, [SHAFT], "INSIDE"),
                (both, [("minecraft:mineshaft", (0, 2, 0, 0, 9, 0))], "BETWEEN"),  # Only the ceiling belongs to it.
                (both, [("minecraft:mineshaft", (0, -9, 0, 0, 9, 0))], "STRUCTURE"),
                ({}, [("zct:tower", (-1, -1, -1, 1, 1, 1))], "BETWEEN"), (both, [("zct:tower", (-3, -3, -3, 3, 3, 3))], "INSIDE"),
                (dict.fromkeys(("north", "south", "east", "west"), BRICKS), (), "INSIDE"), ({"up": AIR}, (), "BETWEEN")):
            with self.subTest((blocks, structures)):
                self.assertEqual(wanted, self.fluid(blocks, structures)[0])

    def test_pane_at_unfinished_land(self):
        pos, west = (3120, 69, -1893), (194, -119)
        own = {explore_rooms.chunk(pos): b"", (195, -120): b"", (195, -118): b""}

        def judge(before, after, old, new, *full):
            looks = [lambda at, block=block: block if at == (3119, 69, -1893) else AIR for block in (old, new)]
            return explore_rooms.judge_connection(pos, PANE(before), PANE(after), looks, [own | dict.fromkeys(keys, b"") for keys in full],
                                                  lambda key: "unfinished, minecraft:features")

        nothing = explore_rooms.NOTHING
        verdict, text = judge("false", "true", nothing, BRICKS, (), (west,))
        self.assertEqual("ADAPTED", verdict)
        self.assertIn("chunk (194, -119) was unfinished, minecraft:features, now minecraft:bricks", text)
        self.assertEqual("ADAPTED", judge("true", "false", nothing, AIR, (), (west,))[0])
        self.assertEqual("OPEN", judge("false", "true", nothing, AIR, (), (west,))[0])  # It points at nothing.
        self.assertEqual("OPEN", judge("false", "true", nothing, nothing, (), ())[0])  # The flaw of the first version.
        self.assertEqual("LOOK", judge("true", "false", BRICKS, AIR, (west,), (west,))[0])
        self.assertEqual("ADAPTED", judge("false", "true", BRICKS, BRICKS, (west,), (west,))[0])

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic chunks")
    def test_saves_are_read_and_pools_printed(self):
        lava = "minecraft:lava[level=1]"

        def full(world):
            return {KEY: raw(AIR if world.name == "1" else lava)}

        place = 16 * KEY[0], 96, 16 * KEY[1]
        with TemporaryDirectory() as folder:
            root = Path(folder)
            for number in (1, 2):
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            with (mock.patch("save_check.full_chunks", side_effect=full), mock.patch("save_check.records", return_value=[]),
                  mock.patch.object(explore_places, "changed", return_value=[(place, AIR, lava, [])]),
                  mock.patch.object(explore_places, "judge_place", return_value=("BUILDING", "flowing"))):
                code, out = quiet(explore_rooms.judge, root)
        self.assertEqual(2, code, out)
        for text in ("POOL of 1", "1 BETWEEN; other material: none", "up no end", "MISSING Copy 2 to 3", "release stays blocked"):
            self.assertIn(text, out)


def night(*, stops=city_night_check.STOPS, records=16, start=13_200, **values):
    lines, clock = ["AF_ZCT_SAVE start scope=zct screen=title", record(1, "city", start, zombies=99, natural=99),
                    "AF_ZCT_SAVE ready pass=4 chunks=81"], start
    for stop in stops:
        lines.append(f"AF_ZCT_NIGHT stop={stop} x=3186 y=69 z=-1934 on=Block{{minecraft:barrel}}")
        for _ in range(records):
            clock += 100
            lines.append(record(1, "city", clock, **values))
    return "\n".join([*lines, "AF_ZCT_NIGHT end stops=3", record(1, "city", clock, zombies=99, natural=99),
                      "AF_ZCT_SAVE copied pass=4", "AF_ZCT_SAVE DONE pass=4"])


class NightTest(unittest.TestCase):
    def judge(self, log, *, found=((), ()), code=0, saves=(3, 4)):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            (root / "logs/part4.log").write_text(log, encoding="utf8")
            for number in saves:
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            with mock.patch.object(city_night_check, "compare", return_value=tuple(map(list, found))):
                return quiet(city_night_check.main, [str(root), "--exit", str(code)])

    def test_numbers_are_recorded_for_each_stop_and_not_judged(self):
        for zombies in (0, 40):
            log = night(zombies=zombies)
            code, out = self.judge(log)
            self.assertEqual(0, code, out)
            for stop in city_night_check.STOPS:
                self.assertIn(f"Visit 4, {stop}: 13 records", out)
            self.assertIn(f"of these zombies: mean {zombies}.0", out)
            self.assertNotIn("highest 99", out)  # Records before the first and after the last stop are left out.

    def test_missing_evidence_and_failures(self):
        for expected, text, log, options in (
                (2, "Expected the stops", night(stops=("shop", "land")), {}), (2, "11 usable records", night(records=14), {}),
                (2, "not all records are from the night", night(start=19_000), {}), (2, "No zombie spawned naturally", night(natural=0), {}),
                (2, "INCOMPLETE Blocks", night(), {"found": ((), ("Blocks changed",))}),
                (1, "FAIL Night: container", night(), {"found": (("Night: container lost",), ())}),
                (1, "FAIL The client exited with 1", night(), {"code": 1}), (1, "do not both exist", night(), {"saves": (3,)})):
            with self.subTest(text):
                code, out = self.judge(log, **options)
                self.assertEqual(expected, code, out)
                self.assertIn(text, out)
                self.assertIn("RELEASE: BLOCKED", out)

    def test_night_uses_the_strict_rules_on_copies_three_and_four(self):
        root, calls = Path("nowhere"), {}

        def places(_):
            calls["steps"] = explore_places.STEPS
            return 1

        with (mock.patch("same_save_guns.check_profile", return_value=["profile"]), mock.patch("save_check.check", return_value=["room"]) as rooms,
              mock.patch("loot_persist_check.live", return_value=({(1, 2, 3): {}}, None)),
              mock.patch("loot_persist_check.disk", side_effect=lambda world, _: ({}, [world.name])),
              mock.patch("loot_persist_check.same", side_effect=lambda label, a, b: [f"{label} {a[1]} {b[1]}"]),
              mock.patch.object(explore_check, "check_entities", return_value=(["entity"], ["open"], ["gone"])) as entities,
              mock.patch.object(explore_places, "judge", side_effect=places)):
            (failures, review), out = quiet(city_night_check.compare, root, "")
        self.assertEqual(["profile", "room", "Night ['3'] ['4']", "entity"], failures)
        self.assertEqual(["3", "4"], [world.name for world in rooms.call_args.args[:2]])
        self.assertEqual(explore_check.BOXES, rooms.call_args.args[2])
        self.assertEqual(3, entities.call_args.args[0])
        self.assertEqual(((3, 4),), calls["steps"])
        self.assertIn("open", review)
        self.assertTrue(any("not proven natural" in text for text in review))
        self.assertIn("EXPLAINED one by one above: gone", out)


class NightFilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_fixture_starts_a_night_and_touches_nothing_else(self):
        source, setup = self.read("src/citynight/java/dev/afterfall/CityNight.java"), self.read("tools/alpha3-city-night.init.gradle")
        for text in ("addFreshEntity", "setBlock", "useItemOn", "discard(", "RegionTicket", "setItem", "createFreshLevel", "hurt("):
            self.assertNotIn(text, source)
        for text in ("RULE_DOMOBSPAWNING", "Difficulty.NORMAL", "setDayTime("):
            self.assertEqual(1, source.count(text), text)
        (x0, y0, z0, x1, y1, z1), (x, z) = explore_check.BOXES[0], explore_check.CENTER
        for text in (f"SHOP_LOW = new BlockPos({x0}, {y0}, {z0})", f"SHOP_HIGH = new BlockPos({x1}, {y1}, {z1})", f"SEED = {explore_check.SEED}L",
                     f"CENTER = new ChunkPos({x}, {z})", 'WORLD = "zct-guns"'):
            self.assertIn(text, source)
        self.assertNotIn("bloodpack", setup)
        self.assertNotIn("citynight", self.read("build.gradle"))

    def test_run_judges_the_saves_before_the_night(self):
        script = self.read("tools/alpha3-city-night.sh")
        order = [script.index(text) for text in ("!= github-hosted", "bash tools/alpha3-explore-places.sh", "explore_rooms.py", "neo_version=21.1.262",
                                                 "gradlew", "city_night_check.py \"$root\"", 'exit "$explored"')]
        self.assertEqual(sorted(order), order)
        for text in ("curl", "rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
