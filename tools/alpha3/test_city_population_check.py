"""Offline checks for city_population_check.py on synthetic logs. No game files are read."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest import mock

import city_population_check as city
import loot_persist_check

REPO = Path(__file__).resolve().parents[2]


def record(visit, place, clock, *, zombies=4, natural=3, tick=20_000):
    ticks = ",".join([str(tick)] * 99 + ["80000"])
    return (f"AF_ZCT_POP visit={visit} clock={clock} place={place} chunks=289 monsters=9 zombies={zombies} natural={natural} "
            f"near=1 gap=90000 ticks={ticks}")


def story(*, records=15, start=13_500, **values):
    """A correct run. The two records before each ready line belong to loading."""
    lines, clock = ["AF_ZCT_SAVE start scope=zct screen=title"], start
    for visit, places in ((1, ("spawn", "city")), (2, ("city",))):
        lines += [record(visit, places[0], clock, zombies=99, natural=99)] * 2
        lines.append(f"AF_ZCT_SAVE ready pass={visit} chunks=81")
        for place in places:
            for _ in range(records):
                clock += 100
                lines.append(record(visit, place, clock, **values))
        lines.append(f"AF_ZCT_SAVE copied pass={visit}")
    return "\n".join([*lines, "AF_ZCT_SAVE DONE passes=2"])


class CityPopulationTest(unittest.TestCase):
    def judge(self, log, *, loot=((), ()), code=0, saves=(1, 2), crash=False):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "logs").mkdir()
            (root / "logs/latest.log").write_text(log, encoding="utf8")
            for number in saves:
                (root / f"copies/{number}").mkdir(parents=True)
                (root / f"copies/{number}/level.dat").touch()
            if crash:
                (root / "crash-reports").mkdir()
                (root / "crash-reports/crash.txt").touch()
            with (redirect_stdout(StringIO()) as out,
                  mock.patch.object(loot_persist_check, "check", return_value=tuple(map(list, loot)))):
                found = city.main(["judge", str(root), "--exit", str(code)])
            return found, out.getvalue()

    def assert_result(self, expected, text, log, **options):
        code, out = self.judge(log, **options)
        self.assertEqual(expected, code, out)
        self.assertIn(text, out)
        self.assertIn("The numbers have no target", out)
        return out

    def test_complete_record_prints_numbers_without_judging_them(self):
        out = self.assert_result(0, "CITY RECORD: complete", story(), loot=((), sorted(city.KNOWN)))
        for text in ("Visit 1, spawn: 12 records", "Visit 1, city: 12 records", "Visit 2, city: 12 records",
                     "of these zombies: mean 4.0, highest 4", "monster limit of the game: 70 with 289 spawn chunks",
                     "mean 20.6, p50 20.0, p95 20.0, p99 20.0, longest 80.0, over 50 ms 12 of 1200",
                     "longest time from one tick to the next: 90.0 ms", "NOT COVERED No opened container kept its items"):
            self.assertIn(text, out)
        self.assertNotIn("99", out.split("tick time")[0])  # Records from loading are left out.
        self.assert_result(0, "over 50 ms 1200 of 1200", story(tick=400_000))

    def test_missing_evidence_is_incomplete(self):
        for text, log in (("INCOMPLETE Visit 1, city: 11 usable records", story(records=14)),
                          ("INCOMPLETE Visit 2, city: not all records are from the night", story(start=19_500)),
                          ("INCOMPLETE No zombie spawned naturally anywhere", story(natural=0)),
                          ("INCOMPLETE Visit 1, spawn: a record has no spawn chunks", story().replace("chunks=289", "chunks=0")),
                          ("INCOMPLETE Visit 2, city: 0 usable records", story().replace("POP visit=2", "POP visit=3"))):
            with self.subTest(text):
                self.assert_result(2, text, log)

    def test_empty_city_is_an_observation(self):
        log = "\n".join(line.replace("zombies=4 natural=3", "zombies=0 natural=0") if "place=city" in line else line
                        for line in story().splitlines())
        self.assert_result(0, "of these zombies: mean 0.0, highest 0", log)

    def test_loot_crash_and_missing_save_fail(self):
        self.assert_result(1, "FAIL Visit 2, loading: lost", story(), loot=(("Visit 2, loading: lost",), ()))
        self.assert_result(2, "INCOMPLETE No container with items was emptied", story(),
                           loot=((), ("No container with items was emptied, so ...",)))
        self.assert_result(1, "FAIL The client exited with 1", story(), code=1)
        self.assert_result(1, "FAIL There is a crash report", story(), crash=True)
        self.assert_result(1, "FAIL Not both saves exist", story(), saves=(1,))


class CityPopulationFilesTest(unittest.TestCase):
    def test_session_changes_only_what_is_listed(self):
        frozen = (REPO / city.FROZEN).read_text(encoding="utf8")
        derived = city.derive(frozen)
        self.assertEqual(7, len(set(frozen.splitlines()) - set(derived.splitlines())))
        self.assertEqual(derived.count("{"), derived.count("}"))
        self.assertEqual(1, derived.count("teleportTo("))
        self.assertIn("MENU_LIMIT = 60_000_000_000L;", derived)
        with self.assertRaises(ValueError):
            city.derive(derived)

    def test_watch_only_reads_and_matches_the_judge(self):
        source = (REPO / "src/citypopulation/java/dev/afterfall/CityPopulationWatch.java").read_text(encoding="utf8")
        for text in ("addFreshEntity", "teleportTo", "setBlock", "discard()", "addRegionTicket", "setDayTime", "getChunk("):
            self.assertNotIn(text, source)
        names = [part.split("=")[0] for part in record(1, "city", 1).split()[1:]]
        self.assertIn("AF_ZCT_POP " + " ".join(f"{name}={{}}" for name in names), source)
        self.assertIn("new ChunkPos(201, -122)", source)

    def test_known_gaps_are_messages_of_the_loot_check(self):
        source = (REPO / "tools/alpha3/loot_persist_check.py").read_text(encoding="utf8")
        for text in city.KNOWN:
            self.assertIn(text.removesuffix("office"), source)

    def test_run_is_hosted_and_separate(self):
        script, setup, original = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in (
            "alpha3-city-population.sh", "alpha3-city-population.init.gradle", "alpha3-loot.init.gradle"))
        order = [script.index(text) for text in (
            "!= github-hosted", "city_population_check.py prepare", "--download --zct-only", "gradlew",
            "city_population_check.py judge", 'exit "$result"')]
        self.assertEqual(sorted(order), order)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")] for text in (setup, original)]
        self.assertEqual(*options)
        self.assertNotIn("citypopulation", (REPO / "build.gradle").read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
