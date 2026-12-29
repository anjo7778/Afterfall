"""Offline checks for city_encounter_check.py on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import city_encounter_check
import explore_check

REPO = Path(__file__).resolve().parents[2]


def process(number, *lines):
    return "\n".join([f"AF_ZCT_SAVE start scope=zct screen=title", f"AF_ZCT_SAVE ready pass={number} chunks=81",
                      *(f"AF_ZCT_ENCOUNTER {line}" for line in lines),
                      f"AF_ZCT_SAVE copied pass={number}", f"AF_ZCT_SAVE DONE pass={number}"])


def first(*, own="true", damage="3.0", bleeding=60, distance=25, left=58, infection=0, alive="true"):
    return process(1, f"place x=3200 y=77 z=-1960 distance={distance} steps=27 places=90 seen=40",
                   "chase ticks=20 distance=24 target=true x=3199 y=77 z=-1959",
                   f"hit ticks=400 damage={damage} own={own} health=17.0 bleeding={bleeding} infection={infection}",
                   f"left time=5000 alive={alive} health=18.0 bleeding={left} infection={infection}")


def second(*, loaded=58, infection=0, closed=6260, end=0, later=0, alive="true"):
    """Loaded at 5100. A wound of 58 seconds closes 1160 ticks later."""
    return process(2, f"loaded time=5100 alive=true health=18.0 bleeding={loaded} infection={infection}", f"closed time={closed}",
                   f"end time=6260 alive={alive} health=20.0 bleeding={end} infection={later}")


class EncounterTest(unittest.TestCase):
    def judge(self, one, two="", *, codes=(0, 0), saved=((57, 0), (0, 0)), crash=False):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            for number, text in ((1, one), (2, two)):
                (root / f"logs/part{number}.log").write_text(text, encoding="utf8")
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            if crash:
                (root / "crash-reports").mkdir()
                (root / "crash-reports/crash.txt").touch()
            disks = [{"bleeding": bleeding, "infection": infection} for bleeding, infection in saved]
            with (mock.patch("same_save_guns.check_profile", return_value=[]), mock.patch.object(city_encounter_check, "disk", side_effect=disks),
                  redirect_stdout(StringIO()) as out):
                code = city_encounter_check.main([str(root), "--exits", *map(str, codes)])
        return code, out.getvalue()

    def test_pass_with_and_without_infection(self):
        code, out = self.judge(first(), second(loaded=57, closed=6240))
        self.assertEqual(0, code, out)
        for text in ("placed 25 blocks away", "after 1 s: 24 blocks away", "Hit after 20 s with 3.0", "left to chance", "CITY ENCOUNTER: PASSED", "RELEASE: BLOCKED"):
            self.assertIn(text, out)
        code, out = self.judge(first(infection=3598), second(loaded=57, closed=6240, infection=3597, later=3539), saved=((57, 3597), (0, 3539)))
        self.assertEqual(0, code, out)

    def test_no_encounter_is_incomplete_and_not_a_failure(self):
        stopped = process(1, "place x=1 y=77 z=1 distance=25 steps=27 places=90 seen=40", "chase ticks=20 distance=24 target=false x=1 y=77 z=1",
                          "stop reason=no_hit")
        for text, one in (("has no target", stopped), ("no_place", process(1, "stop reason=no_place places=4 seen=0")), ("no complete record", process(1))):
            with self.subTest(text):
                code, out = self.judge(one, codes=(0, 1))
                self.assertEqual(2, code, out)
                self.assertIn(text, out)
                self.assertIn("The second process was not judged", out)
        for text, one in (("Something else", first(own="false")), ("opens no wound", first(damage="1.5", bleeding=0)), ("only 12 blocks", first(distance=12))):
            with self.subTest(text):
                code, out = self.judge(one, second(loaded=57, closed=6240))
                self.assertEqual(2, code, out)
                self.assertIn(text, out)

    def test_failures(self):
        good = second(loaded=57, closed=6240)
        for text, one, two, options in (
                ("left 0 seconds of bleeding", first(bleeding=0), good, {}), ("died after one hit", first(alive="false"), good, {}),
                ("Full restart: bleeding went from 57 to 0", first(), second(loaded=0, closed=5100), {}),
                ("Full restart: bleeding went from 57 to 60", first(), second(loaded=60), {}),
                ("Saving: bleeding went from 58 to 0", first(), good, {"saved": ((0, 0), (0, 0))}),
                ("Full restart: infection went from 3597 to 0", first(infection=3598), good, {"saved": ((57, 3597), (0, 0))}),
                ("did not close", first(), second(loaded=57, closed=-1, end=20), {}), ("closed after 10 s", first(), second(loaded=57, closed=5300), {}),
                ("died of one wound", first(), second(loaded=57, closed=6240, alive="false"), {}), ("exited with 1", first(), good, {"codes": (0, 1)}),
                ("exited with 1", first(), good, {"codes": (1, 0)}), ("crash report", first(), good, {"crash": True})):
            with self.subTest(text):
                code, out = self.judge(one, two, **options)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)


class EncounterFilesTest(unittest.TestCase):
    def read(self, name):
        return (REPO / name).read_text(encoding="utf8")

    def test_fixture_sets_no_result(self):
        source = self.read("src/cityencounter/java/dev/afterfall/CityEncounter.java")
        for text in ("setBlock", "setTarget", ".hurt(", "injure(", "expose(", "putInt(", "Infection.grab", "useItem", "setHealth", "getNavigation().moveTo"):
            self.assertNotIn(text, source)
        for text in ("addFreshEntity(", "player.teleportTo(", "RULE_DOMOBSPAWNING).set(false", "Difficulty.NORMAL"):
            self.assertEqual(1, source.count(text), text)
        x, z = explore_check.CENTER
        for text in (f"SEED = {explore_check.SEED}L", f"CENTER = new ChunkPos({x}, {z})", f"CLOSE = {city_encounter_check.CLOSE};"):
            self.assertIn(text, source)
        self.assertIn(f"DURATION = {city_encounter_check.DURATION};", self.read("src/main/java/dev/afterfall/Wounds.java"))
        self.assertNotIn("cityencounter", self.read("build.gradle"))

    def test_script(self):
        script, kept = self.read("tools/alpha3-city-encounter.sh"), self.read("tools/alpha3-gun-state.sh")
        order = [script.index(text) for text in ("!= github-hosted", "neo_version=21.1.262", "vehicle_profile.py", "sha256sum", "sha512sum", "play 1 ||",
                                                 "play 2 ||", "city_encounter_check.py \"$root\"")]
        self.assertEqual(sorted(order), order)
        pinned = [line for line in kept.splitlines() if "https://cdn" in line or "sum -c" in line]
        self.assertEqual(4, len(pinned))
        for line in pinned:
            self.assertIn(line, script)
        for text in ("rm -", "upload-artifact"):
            self.assertNotIn(text, script)


if __name__ == "__main__":
    unittest.main()
