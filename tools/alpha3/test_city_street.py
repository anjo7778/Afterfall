"""Offline checks for structure_trace.py and city_street_check.py on synthetic blocks, saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import city_night_check
import city_street_check
import explore_check
import structure_trace
from test_city_night import night
from test_explore_change_check import KEY, raw

REPO = Path(__file__).resolve().parents[2]
AIR, STONE, PLANKS, LOG, CHAIN, LAVA = (f"minecraft:{name}" for name in ("air", "stone", "oak_planks", "oak_log", "chain", "lava[level=8]"))
SHAFT = "minecraft:mineshaft"
CORRIDOR = SHAFT, structure_trace.CORRIDOR, (0, 10, 0, 2, 12, 14)  # Three wide, 15 long, floor at 9.


def quiet(call, *args):
    with redirect_stdout(StringIO()) as out:
        return call(*args), out.getvalue()


class TraceTest(unittest.TestCase):
    def test_effect_counts_by_the_block_before(self):
        fence = "minecraft:oak_fence[east={},north=false,south=false,waterlogged=false,west=false]".format
        for before, after, wanted in ((PLANKS, AIR, "LOST"), ("zct:road", STONE, "LOST"), (fence("true"), fence("false"), "SIDES"),
                                      ("zct:lamp[lit=true]", "zct:lamp[lit=false]", "ALTERED"), (AIR, LAVA, "FILLED"),
                                      ("minecraft:lava[level=1]", "minecraft:cobblestone", "FILLED"), ("minecraft:gravel", AIR, "LAND")):
            with self.subTest((before, after)):
                self.assertEqual(wanted, structure_trace.effect(before, after))

    def test_two_causes_of_the_first_night(self):
        ore, azalea = "minecraft:redstone_ore[lit={}]".format, "minecraft:flowering_azalea"
        step, water = "RedStoneOreBlock.interact>RedStoneOreBlock.stepOn", "minecraft:water[level=1]"
        for before, after, chain, wanted in (
                (ore("false"), ore("true"), [(ore("true"), step)], "ore lit by a step"), (ore("false"), ore("true"), [], None),
                (ore("false"), ore("true"), [(ore("true"), "Other.code")], None), (ore("false"), AIR, [(AIR, step)], None),
                (azalea, water, [(water, "FlowingFluid.spreadTo")], "plant washed away"),
                (PLANKS, water, [(water, "FlowingFluid.spreadTo")], None)):
            with self.subTest((before, after, chain)):
                self.assertEqual(wanted, structure_trace.cause(before, after, chain)[0])
        self.assertIsNone(structure_trace.explore_places.step_rule(ore("false"), ore("true"), step))  # The submitted rules stay.

    def test_a_mine_owns_only_what_its_code_places(self):
        for pos, block, wanted in (
                ((1, 9, 5), PLANKS, SHAFT), ((1, 8, 5), PLANKS, None), ((3, 9, 5), PLANKS, None), ((1, 11, 5), "minecraft:bricks", None),
                ((1, 9, 5), "minecraft:dark_oak_planks", None), ((0, 8, 2), LOG, SHAFT), ((2, -11, 12), LOG, SHAFT), ((0, -12, 2), LOG, None),
                ((1, 5, 2), LOG, None), ((0, 5, 6), LOG, None), ((0, 9, 2), LOG, None), ((0, 59, 2), CHAIN, SHAFT), ((0, 60, 2), CHAIN, None),
                ((1, 11, 5), "zct:shelf", "zct")):
            with self.subTest((pos, block)):
                self.assertEqual(wanted, structure_trace.owner(pos, block, [CORRIDOR]))
        tower = "zct:tower", "zct:piece", (-9, -9, -9, 20, 20, 20)
        self.assertEqual("zct:tower", structure_trace.owner((1, 9, 5), PLANKS, [CORRIDOR, tower]))  # A mod in doubt.

    def test_filled_places(self):
        def judge(blocks, pieces, pos=(0, 6, 3), rest=STONE):
            found = {(0, 6, z): rest for z in (0, 6)} | {(x, 6, 3): rest for x in (-3, 3)} | {(0, y, 3): rest for y in (3, 12)} | blocks
            return structure_trace.judge_filled(pos, lambda at: found.get(at, AIR), pieces)[0]

        both = {(0, 9, 3): PLANKS, (0, 6, 2): LOG}  # A mine's floor above and its pillar beside, as at (3270, -1, -1963).
        for blocks, pieces, rest, wanted in (
                (both, [CORRIDOR], STONE, "STRUCTURE"), (both, [], STONE, "BETWEEN"), ({(0, 9, 3): PLANKS, (0, 3, 3): PLANKS}, [], STONE, "INSIDE"),
                ({(0, 9, 3): PLANKS, (0, 3, 3): "zct:floor"}, [CORRIDOR], STONE, "BETWEEN"),
                ({}, [], "zct:wall", "INSIDE"), ({}, [], STONE, "LAND"), ({}, [], AIR, "LAND"), ({(0, 6, 0): "no section"}, [], STONE, "UNKNOWN")):
            with self.subTest((blocks, pieces, rest)):
                self.assertEqual(wanted, judge(blocks, pieces, rest=rest))

    def test_kept_log(self):
        def log(before=AIR, room="up minecraft:oak_planks, down minecraft:oak_log, north no end, south no end, west no end, east no end"):
            time = "job\tstep\t2026-12-29T10:00:00.0000000Z "
            ore = "minecraft:redstone_ore[lit={}]".format
            lines = []
            for step in structure_trace.STEPS:
                lines.append(f"--- Places, copy {step[0]} to {step[1]}, the site")
                if step == (1, 2):
                    lines.append(f"  BUILDING (3270, -1, -1963): {before} to {LAVA}; flowing. Near: {PLANKS}; history {LAVA} by FlowingFluid.spreadTo")
                if step == (2, 3):
                    lines += ["PLACES: 5 changed, 4 natural, 1 at building material, 0 unresolved. 1 may be damage",
                              f"    INSIDE (3270, -1, -1963): {AIR} to {LAVA}; {room}; in no structure"]
                if step == (3, 4):
                    lines += [f"  UNRESOLVED (3289, -7, -1991): {ore('false')} to {ore('true')}; no rule; history {ore('true')} by RedStoneOreBlock.interact",
                              "PLACES: 3 changed, 2 natural, 0 at building material, 1 unresolved. 0 may be damage"]
            return "\n".join(time + line for line in lines)

        for text, wanted, code in (
                (log(), "ROOMS INSIDE, MINE WOOD: 1", 2), (log(room=log.__defaults__[1].replace("oak_log", "bricks")), "OTHER MATERIAL", 2),
                (log(room=", ".join(f"{side} no end" for side in structure_trace.SIDES)), "NO MATERIAL", 0),
                (log(before=PLANKS), "1 lost, 0 altered", 1), (log().replace("1 at building", "2 at building"), "MISSING The log lists", 2), ("", "MISSING", 2)):
            with self.subTest(wanted):
                result, out = quiet(structure_trace.judge_log, text)
                self.assertEqual(code, result, out)
                self.assertIn(wanted, out)
                self.assertIn("RELEASE: BLOCKED", out)
        self.assertIn("ore lit by a step", quiet(structure_trace.judge_log, log())[1])

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic chunks")
    def test_saves_name_lost_blocks_and_missing_starts(self):
        from nbtlib import Compound, Int, IntArray, List, LongArray, String

        self.assertEqual((-5, -122), structure_trace.position((-122 << 32) | (-5 & 0xFFFFFFFF)))
        start = Compound({"id": String(SHAFT), "Children": List[Compound]([Compound({
            "id": String(structure_trace.CORRIDOR), "BB": IntArray([0, 10, 0, 2, 12, 14]), "O": Int(0)})])})
        far = (7 << 32) | 9
        saved = {KEY: raw(structures=Compound({"starts": Compound({SHAFT: start}), "References": Compound({
            SHAFT: LongArray([(KEY[1] << 32) | (KEY[0] & 0xFFFFFFFF), far])})}))}
        with mock.patch("save_check.records", return_value=list(saved.items())):
            self.assertEqual(([CORRIDOR], [(SHAFT, (9, 7))]), structure_trace.read_pieces(Path("world"), {KEY}))

        def judge(after):
            with TemporaryDirectory() as folder:
                root = Path(folder)
                for number in (1, 2):
                    (root / f"copies/{number}").mkdir(parents=True)
                    (root / f"copies/{number}/level.dat").touch()
                (root / "live").mkdir()
                (root / "live/trace-part2.tsv").write_text("closed\t2\t0\tfalse\n", encoding="utf8")
                place = 16 * KEY[0], 96, 16 * KEY[1]
                with (mock.patch("save_check.full_chunks", side_effect=lambda world: {KEY: raw(PLANKS if world.name == "1" else after)}),
                      mock.patch("save_check.records", return_value=[]), mock.patch.object(explore_check, "area", return_value={KEY}),
                      mock.patch.object(structure_trace.explore_places, "changed",
                                        return_value=[] if after == PLANKS else [(place, PLANKS, after, [])])):
                    return quiet(structure_trace.judge_saves, root)

        code, out = judge(PLANKS)
        self.assertEqual(0, code, out)
        self.assertIn("4096 before {'minecraft': 4096}, 0 lost", out)
        code, out = judge(AIR)
        self.assertEqual(1, code, out)
        self.assertIn("1 lost", out)
        self.assertIn("owner unknown", out)


def streets(*, missing=0, zombie="1f2e3d4c:10:0:5:true:true:NATURAL", stops=city_street_check.STOPS, second=3250):
    """The night log of test_city_night.py on two streets, with the lines of StreetWatch."""
    lines = [f"AF_ZCT_NIGHT select stops={len(stops)} places=9 farthest=70 kinds={{STREET=9, UNEVEN=20727}}"]
    for line in night(stops=stops).replace("pass=4", "pass=2").replace("stop=street2 x=3186", f"stop=street2 x={second}").splitlines():
        lines.append(line)
        if "AF_ZCT_NIGHT stop=" in line:
            lines.append(f"AF_ZCT_STREET count x=3186 y=69 z=-1934 missing={missing} street=100,20,30,40,10 indoors=50,5,5,40,0 "
                         "below=900,0,800,10,90 above=60,0,60,0,0 refused=zct:road*30")
        elif "AF_ZCT_POP" in line:
            lines.append(f"AF_ZCT_STREET see clock=13300 list={zombie}")
    return "\n".join(lines)


class StreetTest(unittest.TestCase):
    def judge(self, log, *, codes=(0, 0), found=((), ())):
        first = "AF_ZCT_SAVE start scope=zct screen=title\nAF_ZCT_SAVE ready pass=1 chunks=81\nAF_ZCT_SAVE copied pass=1\nAF_ZCT_SAVE DONE pass=1"
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            for number, text in ((1, first), (2, log)):
                (root / f"logs/part{number}.log").write_text(text, encoding="utf8")
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            with mock.patch.object(city_night_check, "compare", return_value=tuple(map(list, found))):
                return quiet(city_street_check.main, ["judge", str(root), "--exits", *map(str, codes)])

    def test_streets_are_told_apart_from_roofs_and_depth(self):
        code, out = self.judge(streets(zombie="1f2e3d4c:10:0:5:true:true:NATURAL;2f2e3d4c:40:1:0:true:false:NATURAL;"
                                              "3f2e3d4c:5:0:5:false:false:NATURAL;4f2e3d4c:5:-9:5:false:false:NATURAL"))
        self.assertEqual(0, code, out)
        for text in ("on the street: mean 2.0, highest 2, 2 different ones", "within 35 blocks: 1 different ones, in clear view 1",
                     "under a roof at street height: mean 1.0", "5 to 16 blocks: mean 1.0", "open for zombies 10, 10.0% of all open ones",
                     "open for zombies 90, 90.0%", "zct:road*30", "RELEASE: BLOCKED"):
            self.assertIn(text, out)
        code, out = self.judge(streets(zombie="-"))  # An empty street is a result, not a failure.
        self.assertEqual(0, code, out)
        self.assertIn("on the street: mean 0.0, highest 0, 0 different ones", out)
        self.assertEqual((3, 4), (city_night_check.PART - 1, city_night_check.PART))  # The submitted check stays as it is.

    def test_inadequate_selection_is_incomplete_and_explained(self):
        for stops in ((), ("street1",)):
            with self.subTest(stops):
                code, out = self.judge(streets(stops=stops))
                self.assertEqual(2, code, out)
                self.assertIn(f"SELECTION select stops={len(stops)} places=9 farthest=70", out)
                self.assertIn(f"found {stops}. The selection above says why", out)
                self.assertNotIn("FAIL ", out)
        code, out = self.judge(streets(second=3249))  # 63 blocks from the first one.
        self.assertEqual(2, code, out)
        self.assertIn("only 63 blocks apart, needs 64", out)

    def test_missing_evidence_and_failures(self):
        log = streets()
        for expected, text, log, options in (
                (2, "no complete count", streets(missing=5), {}), (2, "no complete count", log.replace("STREET count", "STREET x"), {}),
                (2, "0 usable street records", log.replace("STREET see", "STREET x"), {}), (1, "exited with 1", log, {"codes": (1, 0)}),
                (1, "FAIL Night: container lost", log, {"found": (("Night: container lost",), ())}), (2, "INCOMPLETE Blocks", log, {"found": ((), ("Blocks",))})):
            with self.subTest(text):
                code, out = self.judge(log, **options)
                self.assertEqual(expected, code, out)
                self.assertIn(text, out)


class StreetFilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_derived_fixture_and_recorder_change_nothing(self):
        source, watch = city_street_check.derive(self.read(city_street_check.FROZEN)), self.read("src/citystreet/java/dev/afterfall/StreetWatch.java")
        for text in ("PART = 2;", "copies/1/level.dat", "streets(level);", 'new Stop("street1", first)', 'new Stop("street2"'):
            self.assertEqual(1, source.count(text), text)
        self.assertNotIn("copies/3", source)
        selection = city_street_check.METHODS
        for text in ("require(", "throw", "level.getChunk(", "getHeightmapPos", "setBlock"):  # Neither a crash nor new land.
            self.assertNotIn(text, selection)
        self.assertLess(source.index("streets(level);"), source.index("if (STOPS.isEmpty()) {"))
        self.assertLess(source.index("if (STOPS.isEmpty()) {"), source.index("go(player, level);"))
        for text in (f"APART = {city_street_check.APART};", "LONG = 24;", "DEEP = 6;", "import java.util.TreeMap;", "end stops=0"):
            self.assertEqual(1, source.count(text), text)
        for text in ("addFreshEntity", "setBlock", "discard(", "teleportTo", "level.getChunk(", "RegionTicket", "setDayTime"):
            self.assertNotIn(text, watch)
        self.assertIn("RANGE = 48", watch)
        self.assertIn(f"int STREET = {city_street_check.LEVEL};", watch)
        with self.assertRaises(ValueError):
            city_street_check.derive("")
        self.assertNotIn("citystreet", self.read("build.gradle"))

    def test_script(self):
        script = self.read("tools/alpha3-city-street.sh")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "explore_places.py prepare", "sha256sum", "sha512sum",
                                                 "alpha3ExplorePart=1", "play 2 ", "city_street_check.py judge", "structure_trace.py saves")]
        self.assertEqual(sorted(order), order)
        kept = self.read("tools/alpha3-explore-places.sh")
        for line in (line for line in kept.splitlines() if "https://cdn" in line or "sum -c" in line):
            self.assertIn(line, script)  # The same pinned files.
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
