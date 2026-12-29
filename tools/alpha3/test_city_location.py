"""Offline checks for city_location_check.py on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import city_location_check
import compare
import explore_check

REPO = Path(__file__).resolve().parents[2]


def lane(x, **changed):
    row = {"y": 68, "z": -1856, "block": "minecraft:light_gray_concrete", "sky": "true", "light": 0, "zombies": "true",
           "distance": f"{((3186 - x) ** 2 + 16) ** 0.5:.1f}", "reach": "true", "steps": 35} | changed
    return f"floor name=lane x={x} " + " ".join(f"{key}={value}" for key, value in row.items())


def record(*, start=68, city="true", barrel="zct:tier/common/shop", street=76, lanes=lane):
    """The log lines of one good look at the place."""
    lines = [f"control barrel={barrel} street_top={street} street_block=minecraft:black_concrete", "world spawn_radius=10 spawn_distance=3700",
             f"column name=start x=3186 z=-1860 top=75 block=minecraft:bricks city={city}",
             f"floor name=start x=3186 y={start} z=-1860 block=minecraft:oak_planks sky=false light=0 zombies=true distance=0.0 reach=false steps=0"]
    for x in range(3153, 3161):
        lines += [f"column name=lane x={x} z=-1856 top=68 block=minecraft:light_gray_concrete city={city}", lanes(x)]
    return lines + ["arrival radius=10 same=200 above=241 below=0", "ring floors=900 lit=100 open=800 blocks=minecraft:light_gray_concrete*500"]


class LocationTest(unittest.TestCase):
    def judge(self, lines, *, code=0, saved=True):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            marks = ["start scope=zct screen=title", "ready pass=1 chunks=81", "copied pass=1", "DONE pass=1"]
            text = [f"AF_ZCT_SAVE {line}" for line in marks] + [f"AF_ZCT_LOCATION {line}" for line in lines]
            (root / "logs/part1.log").write_text("\n".join(text), encoding="utf8")
            if saved:
                (root / "saves/zct-location").mkdir(parents=True)
                (root / "saves/zct-location/level.dat").touch()
            with mock.patch("same_save_guns.check_profile", return_value=[]), redirect_stdout(StringIO()) as out:
                found = city_location_check.main([str(root), "--exit", str(code)])
        return found, out.getvalue()

    def test_a_good_place_fits(self):
        code, out = self.judge(record())
        self.assertEqual(0, code, out)
        # The last two columns of the proposal are closer than its own 28 blocks.
        for text in ("6 of 8 columns fit: [3153, 3154, 3155, 3156, 3157, 3158]", "27.3 blocks away", "241 higher, such as roofs", "RELEASE: BLOCKED"):
            self.assertIn(text, out)

    def test_a_wrong_place_does_not_fit(self):
        for wanted, options in (
                ("Nobody can stand at (3186, 68, -1860). Floors in this column: [76]", {"start": 76}), ("lies in no ZCT city tile", {"city": "false"}),
                ("under a roof", {"lanes": lambda x: lane(x, sky="false")}), ("lit, 9", {"lanes": lambda x: lane(x, light=9)}),
                ("not paved, minecraft:grass_block", {"lanes": lambda x: lane(x, block="minecraft:grass_block")}),
                ("no way to the start", {"lanes": lambda x: lane(x, reach="false")}), ("no floor", {"lanes": lambda x: "other"}),
                ("no zombies in this land", {"lanes": lambda x: lane(x, zombies="false")})):
            with self.subTest(wanted):
                code, out = self.judge(record(**options))
                self.assertEqual(3, code, out)
                self.assertIn(wanted, out)
                self.assertIn("CITY LOCATION: DOES NOT FIT", out)

    def test_another_town_or_a_failed_run_is_no_verdict_on_the_place(self):
        for expected, lines, options in ((1, record(barrel="none"), {}), (1, record(street=75), {}), (1, record(), {"code": 1}),
                                         (1, record(), {"saved": False}), (2, record()[:-1], {}), (2, record()[4:], {}), (2, [], {})):
            with self.subTest((expected, options, len(lines))):
                code, out = self.judge(lines, **options)
                self.assertEqual(expected, code, out)
                self.assertNotIn("CITY LOCATION: DOES NOT FIT", out)


class LocationFilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_fixture_only_reads(self):
        text = self.read("src/citylocation/java/dev/afterfall/CityLocation.java")
        for part in ("setBlock", "addFreshEntity", "teleportTo", "setDefaultSpawnPos", "setRespawnPosition", "moveTo(", "setGameMode", "setDayTime"):
            self.assertNotIn(part, text)
        start, (x, z) = city_location_check.START, explore_check.CENTER
        for part in (f"SEED = {explore_check.SEED}L;", "START = new BlockPos({}, {}, {});".format(*start), f"LANE_FROM = {city_location_check.LANE[0]};",
                     f"LANE_TO = {city_location_check.LANE[-1]};", f"LANE_Z = {city_location_check.LANE_Z};", f"INNER = {city_location_check.INNER};",
                     f"OUTER = {city_location_check.OUTER};", f'WORLD = "{city_location_check.WORLD}";'):
            self.assertIn(part, text)
        # The place lies south of the 81 chunks that earlier runs compared. The known barrel lies in both areas.
        self.assertEqual((x - 2, z + 5), (start[0] // 16, start[2] // 16))
        self.assertLessEqual(abs(-1934 // 16 - start[2] // 16), 4)
        self.assertIn(f'"shop": ((3186, 68, -1934), "{city_location_check.BARREL}"', Path(compare.__file__).read_text(encoding="utf8"))
        self.assertNotIn("citylocation", self.read("build.gradle"))

    def test_script(self):
        script = self.read("tools/alpha3-city-location.sh")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "vehicle_profile.py", "sha256sum", "sha512sum", "runClient",
                                                 'city_location_check.py "$root"')]
        self.assertEqual(sorted(order), order)
        pinned = [line for line in self.read("tools/alpha3-city-encounter.sh").splitlines() if "https://cdn" in line or "sum -c" in line]
        self.assertEqual(4, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
