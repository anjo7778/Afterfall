"""Offline checks for the stack limit observation on invented log lines. No game, Gradle or mod file is used."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import candidate_jar
import stack_limit_jar
import stack_limit_report

REPO = Path(__file__).resolve().parents[2]
SOURCE = "src/stacklimit/java/dev/afterfall/StackLimitWatch.java"
PACK = '{components:{"minecraft:custom_data":{Id:"lrtactical:blood_pack"}},count:1,id:"lrtactical:consumable"}'


def read(name):
    return (REPO / name).read_text(encoding="utf8")


def line(visit, when="opened", effective=2, own="2", reloaded=2, same="true", count=1, pos="1794,35,6991", data=PACK):
    return (f"[Server thread/INFO] [dev.afterfall.Afterfall/]: AF_STACK_LIMIT pass={visit} when={when} pos={pos} slot=4 "
            f"item=lrtactical:consumable count={count} effective={effective} component={effective} own={own} default=64 "
            f"copy={reloaded} reloaded={reloaded} same={same} data={data}")


class StackLimitTests(unittest.TestCase):
    def run_report(self, *lines):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            path = Path(folder) / "latest.log"
            path.write_text("\n".join(lines), encoding="utf8")
            code = stack_limit_report.main([str(path)])
        return code, out.getvalue()

    def test_what_the_reopen_did(self):
        for name, fresh, later, expected, absent in (
                ("only written down", {"own": "absent", "same": "false"}, {},
                 ("LIMIT SAME: 2", "Stored component changed from absent to 2", "SPLIT"), ("LIMIT CHANGED", "NOT REPRODUCED")),
                ("real change", {"effective": 64, "own": "absent", "same": "false"}, {},
                 ("LIMIT CHANGED: 64 before the save, 2 after", "SPLIT"), ("LIMIT SAME", "NOT REPRODUCED")),
                ("too many", {"effective": 64, "own": "absent", "count": 5}, {"count": 5},
                 ("OVER LIMIT: 5 items in the reopened stack",), ("in the fresh stack",)),
                ("not caused by loading", {"effective": 64, "own": "absent", "reloaded": 64}, {},
                 ("LIMIT CHANGED", "NOT REPRODUCED IN MEMORY: a reload in memory gave 64"), ("SPLIT",)),
                ("nothing", {}, {}, ("LIMIT SAME: 2",), ("Stored component changed", "SPLIT", "OVER"))):
            with self.subTest(name):
                code, out = self.run_report(line(1, **fresh), line(1, "closed", **fresh), line(2, **later), line(3, **later))
                self.assertEqual(0, code, out)
                for text in expected:
                    self.assertIn(text, out)
                for text in absent:
                    self.assertNotIn(text, out)

    def test_missing_observations_are_incomplete(self):
        other = PACK.replace("blood_pack", "other")
        for name, lines in (("empty log", ()), ("fresh only", (line(1), line(1, "closed"))), ("reopened only", (line(2), line(3))),
                            ("another item", (line(1, data=other), line(2, data=other))),
                            ("another place", (line(1), line(2, pos="1,2,3"))),
                            ("no position", (line(1, pos="unknown"), line(2, pos="unknown")))):
            with self.subTest(name):
                code, out = self.run_report(*lines)
                self.assertEqual(2, code, out)
                self.assertIn("INCOMPLETE", out)

    def test_the_observer_only_reads_and_matches_the_report(self):
        source = read(SOURCE)
        for text in ("setCount", ".set(", "setItem", "setByPlayer", ".remove(", ".shrink(", ".grow(", ".split(", "setChanged",
                     "applyComponents", "getServer", "setCanceled"):
            self.assertNotIn(text, source)
        # Every field that the report reads is logged, in the same order.
        fields = [name for name in stack_limit_report.ROW.groupindex if name != "visit"]
        places = [source.index(f"{name}={{}}") for name in ["pass", *fields]]
        self.assertEqual(sorted(places), places)
        self.assertIn('"lrtactical"', source)

    def test_the_run_stays_separate_and_hosted(self):
        script, setup = read("tools/alpha3-stack-limit.sh"), read("tools/alpha3-stack-limit.init.gradle")
        for text in ("!= github-hosted", "sha256sum -c", "sha512sum -c", "neoforge=21.1.262", "loader_check.py", "origin",
                     "-I tools/alpha3-gun.init.gradle -I tools/alpha3-stack-limit.init.gradle"):
            self.assertIn(text, script)
        for text in ("curl", "wget", "gun_city_check.py"):  # The container check keeps its own run and result.
            self.assertNotIn(text, script)
        self.assertEqual(1, setup.count("srcDir"))
        for name in ("build.gradle", "tools/alpha3-gun.init.gradle", "tools/alpha3-gun-check.sh", "tools/alpha3-candidate.init.gradle"):
            self.assertNotIn("stacklimit", read(name))
        self.assertEqual({"dev/afterfall/GunCityCheck", "dev/afterfall/StackLimitWatch"},
                         candidate_jar.sources(REPO, stack_limit_jar.FIXTURES))


if __name__ == "__main__":
    unittest.main()
