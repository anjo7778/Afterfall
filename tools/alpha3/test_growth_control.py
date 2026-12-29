"""Offline checks for the growth control on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zlib

import growth_check
import growth_control
from test_growth_check import log

REPO = Path(__file__).resolve().parents[2]
SENSOR, CATALYST, CHEST = "minecraft:sculk_sensor", "minecraft:sculk_catalyst", "minecraft:chest"
OLD_PLACE, NEW_PLACE, SHARED = (3190, -40, -1940), (3240, -44, -1915), (3200, -40, -1940)  # Chunks 199, 202 and 200.
FULL = "minecraft:full"


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GrowthControlTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        (self.root / "logs").mkdir()
        for part, chunks in ((1, 36), (2, 81), (3, 81)):
            text = f"{log(part, chunks)}\n{growth_control.MARKER}"
            (self.root / f"logs/part{part}.log").write_text(text, encoding="utf8")

    def world(self, place, statuses, played, entities, *, mods=("minecraft", "neoforge", "afterfall"), seed=3770):
        """Two sections in each chunk, Y -48 to -33 and 64 to 79. Each entity is also a block of the same name."""
        from nbtlib import Compound, File, Int, List, Long, LongArray, String

        world = self.root / place
        (world / "region").mkdir(parents=True)
        File({"Data": Compound({
            "WorldGenSettings": Compound({"seed": Long(seed)}), "LastPlayed": Long(played),
            "DataPacks": Compound({"Enabled": List[String]([String("vanilla")])}),
            "Player": Compound({"Inventory": List[Compound]([])})}),
            "fml": Compound({"LoadingModList": List[Compound](
                [Compound({"ModId": String(mod), "ModVersion": String("1")}) for mod in mods])})},
            gzipped=True).save(world / "level.dat")
        header, body = bytearray(8192), b""
        for (x, z), status in statuses.items():
            here = {pos: kind for pos, kind in entities.items() if (pos[0] // 16, pos[2] // 16) == (x, z)}
            sections = []
            for y in (-3, 4):
                inside = {pos: kind for pos, kind in here.items() if pos[1] // 16 == y}
                names = ["minecraft:stone", *sorted(set(inside.values()))]
                states = {"palette": List[Compound]([Compound({"Name": String(name)}) for name in names])}
                if inside:
                    longs = [0] * 256  # Four bits for each block.
                    for pos, kind in inside.items():
                        i = pos[1] % 16 * 256 + pos[2] % 16 * 16 + pos[0] % 16
                        longs[i // 16] |= names.index(kind) << i % 16 * 4
                    states["data"] = LongArray(longs)
                sections.append(Compound({"Y": Int(y), "block_states": Compound(states)}))
            rows = [Compound({"id": String(kind), **{k: Int(v) for k, v in zip("xyz", pos)}}) for pos, kind in here.items()]
            out = BytesIO()
            File({"Status": String(status), "xPos": Int(x), "zPos": Int(z), "sections": List[Compound](sections),
                  "block_entities": List[Compound](rows)}).write(out)
            packed = zlib.compress(out.getvalue())
            record = (len(packed) + 1).to_bytes(4, "big") + b"\x02" + packed
            record += bytes(-len(record) % 4096)
            slot = 4 * (x % 32 + 32 * (z % 32))
            header[slot:slot + 4] = (2 + len(body) // 4096).to_bytes(3, "big") + bytes([len(record) // 4096])
            body += record
        (world / "region/r.6.-4.mca").write_bytes(bytes(header) + body)

    def worlds(self, whole, grown, *, first=None, **options):
        """first holds what stood in the old chunks before the restart, by default the same as afterwards."""
        old = {pos: kind for pos, kind in grown.items() if pos[0] // 16 <= growth_check.BORDER}
        site = dict.fromkeys(growth_check.SITE, FULL)
        before = {**dict.fromkeys(growth_check.OLD, FULL), **dict.fromkeys(growth_check.NEW, "minecraft:biomes")}
        self.world("copies/1", before, 1, old if first is None else first, **options)
        self.world("saves/zct-grown", site, 2, grown, **options)
        self.world("saves/zct-whole", site, 3, whole, **options)

    def assert_result(self, code, *texts, exits=("0", "0", "0")):
        with redirect_stdout(StringIO()) as out:
            found = growth_control.main(["judge", str(self.root), "--exits", *exits])
        self.assertEqual(code, found, out.getvalue())
        for text in (*texts, "NO WAIVER: "):
            self.assertIn(text, out.getvalue())

    def test_variation_without_zct_is_shown_with_every_place(self):
        self.worlds({SHARED: SENSOR, OLD_PLACE: SENSOR}, {SHARED: SENSOR, NEW_PLACE: CATALYST})
        self.assert_result(
            0, "CONTROL: SCULK VARIES WITHOUT ZCT, 2 places", "Old chunks compared 36  changed blocks 0",
            f"SCULK {OLD_PLACE} chunk (199, -122): {SENSOR} in the whole world, nothing in the grown one, first visit",
            f"SCULK {NEW_PLACE} chunk (202, -120): nothing in the whole world, {CATALYST} in the grown one, generated after",
            "Different blocks in the 25 chunks: 0 from Y 48 to 159, 2 at other heights")

    def test_equal_sculk_blames_nobody(self):
        # A chest that differs is listed, but it is not sculk. Neither is a sensor near the surface.
        self.worlds({SHARED: SENSOR, OLD_PLACE: CHEST, (3190, 70, -1940): SENSOR}, {SHARED: SENSOR})
        self.assert_result(3, "CONTROL: NOT SEEN", f"DIFFERENT Block entity at {OLD_PLACE}: {CHEST} in the first world")

    def test_place_without_sculk_is_no_control(self):
        self.worlds({}, {})
        self.assert_result(2, "INCOMPLETE No underground sculk here without ZCT")

    def test_changed_old_sculk_is_a_failure_and_no_variation(self):
        self.worlds({SHARED: SENSOR}, {}, first={SHARED: SENSOR})
        self.assert_result(1, "FAIL 1 blocks changed in old chunks", "CONTROL: FAILED")

    def test_wrong_profile_or_seed_fails(self):
        for name, options, text in (("zct", {"mods": ("minecraft", "zct_cities")}, "was not made without ZCT"),
                                    ("seed", {"seed": 7211}, "has another seed: 7211")):
            with self.subTest(name):
                home, self.root = self.root, self.root / name
                (self.root / "logs").mkdir(parents=True)
                for path in (home / "logs").iterdir():
                    (self.root / "logs" / path.name).write_bytes(path.read_bytes())
                self.worlds({SHARED: SENSOR}, {}, **options)
                self.assert_result(1, text)
                self.root = home

    def test_missing_save_crash_and_original_fixture_fail(self):
        self.assert_result(1, "FAIL Not all three saves exist")
        self.worlds({SHARED: SENSOR}, {})
        self.assert_result(1, "FAIL Process 3: The client exited with 1", exits=("0", "0", "1"))
        (self.root / "logs/part2.log").write_text(log(2, 81), encoding="utf8")
        self.assert_result(1, "FAIL Process 2: the log does not show the control fixture once")


class GrowthControlFilesTest(unittest.TestCase):
    def test_only_the_two_profile_conditions_change(self):
        frozen = (REPO / growth_control.FROZEN).read_text(encoding="utf8")
        derived = growth_control.derive(frozen)
        lines = frozen.splitlines(), derived.splitlines()
        self.assertEqual(2, len(set(lines[0]) - set(lines[1])))
        self.assertEqual(3, len(set(lines[1]) - set(lines[0])))
        self.assertEqual(len(lines[0]) + 1, len(lines[1]))
        with self.assertRaises(ValueError):
            growth_control.derive(derived)

    def test_run_matches_the_original_and_needs_no_mod_file(self):
        scripts = [(REPO / f"tools/{name}").read_text(encoding="utf8")
                   for name in ("alpha3-growth-control.sh", "alpha3-growth-control.init.gradle", "alpha3-growth.init.gradle")]
        self.assertLess(scripts[0].index("github-hosted ]]"), scripts[0].index("gradlew"))
        for word in ("vehicle_profile", "curl", "--download", "build-inputs"):
            self.assertNotIn(word, scripts[0])
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")] for text in scripts[1:]]
        self.assertEqual(*options)
        for text in scripts[1:]:
            self.assertIn("Duration.ofMinutes(15)", text)


if __name__ == "__main__":
    unittest.main()
