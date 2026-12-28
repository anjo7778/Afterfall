"""Offline checks for the blood pack trial on invented log lines. No game, Gradle or mod file is used."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import blood_pack_check
import blood_pack_jar
import candidate_jar
from test_stack_limit_report import PACK, line, read

SOURCE = "src/bloodpack/java/dev/afterfall/BloodPackReload.java"


def converted(visit=1, pos="1794,35,6991", count=1, now=1, before="false", after="true", others="true", result="converted"):
    return (f"[Server thread/INFO] [dev.afterfall.Afterfall/]: AF_BLOOD_PACK pass={visit} pos={pos} slot=4 count={count} "
            f"now={now} limit=2 before={before} after={after} others={others} result={result}")


GOOD = [converted(), line(1), line(1, "closed"), line(2), line(3)]


class BloodPackTests(unittest.TestCase):
    def run_check(self, *lines):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            path = Path(folder) / "latest.log"
            path.write_text("\n".join(lines), encoding="utf8")
            code = blood_pack_check.main([str(path)])
        return code, out.getvalue()

    def test_exact_conversion_passes(self):
        code, out = self.run_check(*GOOD)
        self.assertEqual(0, code, out)
        self.assertIn("PASS", out)

    def test_faults_fail(self):
        fresh = {"own": "absent", "same": "false"}
        for name, lines in (
                ("refused", [converted(result="refused_data"), *GOOD[1:]]),
                ("count", [converted(now=2), *GOOD[1:]]),
                ("result", [converted(after="false"), *GOOD[1:]]),
                ("another slot", [converted(others="false"), *GOOD[1:]]),
                ("again after a reopen", [*GOOD, converted(2)]),
                ("still split", [converted(), line(1, **fresh), line(2), line(3)]),
                ("another pack was missed", [*GOOD, line(1, pos="1,2,3", **fresh)]),
                ("data changed", [*GOOD[:-1], line(3, data=PACK.replace("Id:", 'New:1,Id:'))]),
                ("later count", [*GOOD[:-1], line(3, count=2)]),
                ("later limit", [*GOOD[:-1], line(3, effective=64, own="64")])):
            with self.subTest(name):
                code, out = self.run_check(*lines)
                self.assertEqual(1, code, out)

    def test_missing_evidence_is_incomplete(self):
        for name, lines in (("empty", []), ("trial not active", GOOD[1:]), ("no last visit", GOOD[:-1]),
                            ("no observer", [converted()]), ("nothing to solve", [converted(before="true"), *GOOD[1:]]),
                            ("double chest", [*GOOD, converted(pos="unknown")])):
            with self.subTest(name):
                code, out = self.run_check(*lines)
                self.assertEqual(2, code, out)
                self.assertNotIn("PASS", out)

    def test_source_replaces_only_a_proven_equal_stack(self):
        source = read(SOURCE)
        fields = [source.index(f"{name}={{}}") for name in ["pass", *list(blood_pack_check.ROW.groupindex)[1:]]]
        self.assertEqual(sorted(fields), fields)
        self.assertEqual(1, source.count("slot.set(reloaded)"))
        self.assertLess(source.index("if (problem == null) {"), source.index("slot.set(reloaded)"))
        for text in ("ItemStack.parse(", ".save(", "refused_data", "refused_limit", "refused_count", "HIGHEST"):
            self.assertIn(text, source)
        # The component comes from the mod's own reading code. Counts, loot tables and blocks are never written.
        for text in ("setCount", "stack.set(", "reloaded.set(", "applyComponents", "setBlock", "LootTable", "new ItemStack",
                     ".shrink(", ".grow(", ".split("):
            self.assertNotIn(text, source)

    def test_trial_is_opt_in_and_the_strict_check_stays(self):
        script, setup = read("tools/alpha3-blood-pack.sh"), read("tools/alpha3-blood-pack.init.gradle")
        for text in ("!= github-hosted", "sha256sum -c", "sha512sum -c", "neoforge=21.1.262", "origin", "loader_check.py",
                     'gun_city_check.py "$root" --exit "$client"', "exit 3"):
            self.assertIn(text, script)
        for text in ("curl", "wget"):
            self.assertNotIn(text, script)
        self.assertEqual(1, setup.count("srcDir"))
        for name in ("build.gradle", "tools/alpha3-gun.init.gradle", "tools/alpha3-candidate.init.gradle",
                     "tools/alpha3-stack-limit.init.gradle", "tools/alpha3/gun_city_check.py"):
            self.assertNotIn("bloodpack", read(name).lower().replace("_", ""))
        self.assertEqual({f"dev/afterfall/{name}" for name in ("GunCityCheck", "StackLimitWatch", "BloodPackReload")},
                         candidate_jar.sources(candidate_jar.REPO, blood_pack_jar.FIXTURES))
        self.assertNotIn("src/bloodpack/java", candidate_jar.PRODUCTION)


if __name__ == "__main__":
    unittest.main()
