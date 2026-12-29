"""Offline checks for explore_limit_trial.py on the synthetic saves of the loot limit tests. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest
from unittest import mock

import explore_change_check
import explore_limit_trial
import loot_limit_trial
import test_loot_limit_trial as first

REPO = Path(__file__).resolve().parents[2]
GOOD = first.row(first.GRENADE, 3)


def seen(count=1, effective=3, own=3, reloaded=3, same="true", kind=explore_limit_trial.KIND, slot=first.GRENADE):
    return (f"[Server thread/INFO] [dev.afterfall.Afterfall/]: AF_STACK_LIMIT pass=1 when=opened pos={first.PLACE} slot={slot} "
            f"item=lrtactical:throwable count={count} effective={effective} component={own} own={own} default=64 copy={effective} "
            f'reloaded={reloaded} same={same} data={{components:{{"minecraft:custom_data":{{ThrowableId:"{kind}"}}}},count:{count}}}')


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class ExploreLimitTest(unittest.TestCase):
    def judge(self, rows=(GOOD,), watched=([seen()], [seen()], [seen()]), limit=3, strict=2):
        builder = first.LootLimitTest()
        self.addCleanup(builder.doCleanups)
        builder.build(rows, ((2, limit), (2, 3), (2, 3)), grenade=explore_limit_trial.KIND)
        for part, lines in enumerate(watched, 1):
            with (builder.root / f"logs/part{part}.log").open("a", encoding="utf8") as log:
                log.write("\n" + "\n".join(lines))
        with redirect_stdout(StringIO()) as out, mock.patch.object(explore_change_check, "main", return_value=strict):
            code = explore_limit_trial.main(["judge", str(builder.root), "--exits", "0", "0", "0"])
        return code, out.getvalue()

    def assert_result(self, expected, text, **options):
        code, out = self.judge(**options)
        self.assertEqual(expected, code, out)
        for part in (text, "RELEASE: BLOCKED"):
            self.assertIn(part, out)

    def test_a_passed_trial_never_improves_the_strict_verdict(self):
        for strict in (0, 1, 2, 3):
            with self.subTest(strict):
                self.assert_result(strict, "TRIAL VERDICT: PASSED", strict=strict)
                self.assert_result(strict, f"STRICT VERDICT, rules unchanged: exit {strict}", strict=strict)

    def test_changed_limit_or_count_fails(self):
        for bad in (seen(effective=64), seen(own="absent"), seen(reloaded=4), seen(count=2), seen(kind="lrtactical:rgn")):
            for part in (0, 2):
                with self.subTest((bad, part)):
                    watched = [[seen()], [seen()], [seen()]]
                    watched[part] = [bad]
                    self.assert_result(1, f"TRIAL FAIL Process {part + 1}: the converted stack", watched=watched, strict=0)

    def test_wrong_acts_and_other_changing_items_fail(self):
        self.assert_result(1, "left unchanged, refused_limit", rows=(first.row(first.GRENADE, 64, result="refused_limit"),), strict=0)
        self.assert_result(1, "limit None, expected 3", rows=(), limit=None, strict=0)
        other = seen(own="absent", same="false", kind="lrtactical:other", slot=9)
        self.assert_result(1, "still changes when it is reloaded", watched=([seen(), other], [seen()], [seen()]), strict=0)

    def test_missing_evidence_is_incomplete(self):
        self.assert_result(2, "No fresh lrtactical:molotov was converted", rows=(), strict=0)
        self.assert_result(2, "Process 3: the converted stack at", watched=([seen()], [seen()], []), strict=0)


class ExploreLimitFilesTest(unittest.TestCase):
    def test_fix_handles_only_the_molotov_with_the_accepted_proof(self):
        frozen = (REPO / loot_limit_trial.FROZEN).read_text(encoding="utf8")
        accepted, derived = loot_limit_trial.derive(frozen), explore_limit_trial.derive(frozen)
        self.assertEqual(1, derived.count('Map.of(\n            "lrtactical:throwable", List.of("ThrowableId", "lrtactical:molotov"));'))
        for text in ("blood_pack", "lrtactical:rgn", "lrtactical:consumable"):
            self.assertNotIn(text, derived)
        start = "    private BloodPackReload() {}"  # From here on it is the code that passed.
        self.assertEqual(accepted[accepted.index(start):], derived[derived.index(start):])

    def test_fixtures_land_in_the_folder_of_the_exploration_check(self):
        self.assertEqual("build/alpha3-explore/java/dev/afterfall/BloodPackReload.java", explore_limit_trial.DERIVED)
        setup = (REPO / "tools/alpha3-explore-limit.init.gradle").read_text(encoding="utf8")
        self.assertEqual(1, setup.count("srcDir"))
        for text in ("src/stacklimit/java", "BloodPackReload", "StackLimitWatch"):
            self.assertIn(text, setup)

    def test_run_is_the_evidence_run_plus_the_trial(self):
        old, new = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in ("alpha3-explore-change.sh", "alpha3-explore-limit.sh"))
        both = "-I tools/alpha3-explore-change.init.gradle"
        old = (old.replace("explore_change_check.py", "explore_limit_trial.py").replace("out=build/alpha3-explore-change", "out=build/alpha3-explore-limit")
               .replace(both, f"{both} -I tools/alpha3-explore-limit.init.gradle")
               .replace("AF_ZCT_(SAVE|GUNS|TRIP|PROGRESS|BLOCKS)", "AF_(ZCT_(SAVE|GUNS|TRIP|PROGRESS|BLOCKS)|BLOOD_PACK|STACK_LIMIT)"))
        self.assertEqual(*[[row for row in text.splitlines() if not row.startswith("#")] for text in (old, new)])


if __name__ == "__main__":
    unittest.main()
