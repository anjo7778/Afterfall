"""Offline checks for loot_limit_trial.py on the small synthetic saves of the gun restart tests. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest
from unittest import mock

import gun_restart_check
import loot_limit_trial
import test_gun_restart_check as restart
import test_loot_persist_check as loot
import test_save_check

REPO = Path(__file__).resolve().parents[2]
PLACE = ",".join(map(str, loot.KEPT))
PACK, GRENADE = 4, 5  # Slots.


def row(slot, limit, visit=1, count=1, now=1, before="false", after="true", others="true", result="converted"):
    return (f"[Server thread/INFO] [dev.afterfall.Afterfall/]: AF_BLOOD_PACK pass={visit} pos={PLACE} slot={slot} count={count} "
            f"now={now} limit={limit} before={before} after={after} others={others} result={result}")


GOOD = row(PACK, 2), row(GRENADE, 6)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class LootLimitTest(unittest.TestCase):
    """The container that is only looked into holds ammunition, a blood pack and an RGN grenade."""

    def build(self, rows=GOOD, limits=((2, 6), (2, 6), (2, 6)), later=(), grenade="lrtactical:rgn"):
        from nbtlib import Byte, Compound, Int, List, String

        def stack(slot, item, field, kind, limit=None):
            parts = {"minecraft:custom_data": Compound({field: String(kind)})}
            if limit is not None:
                parts[loot_limit_trial.FIELD] = Int(limit)
            return Compound({"Slot": Byte(slot), "id": String(item), "count": Int(1), "components": Compound(parts)})

        def change(story):
            for moment, (containers, _) in story.items():
                if moment != "1-fresh":
                    pack, other = limits[int(str(moment)[0]) - 1]
                    containers[loot.KEPT] = {"Items": List[Compound]([
                        stack(0, "tacz:ammo", "AmmoId", "tacz:762x39"),
                        stack(PACK, "lrtactical:consumable", "ConsumableId", "lrtactical:blood_pack", pack),
                        stack(GRENADE, "lrtactical:throwable", "ThrowableId", grenade, other)])}
                for pos in containers.keys() - {loot.KEPT}:  # The builder of the loot tests leaves out the slots.
                    for number, held in enumerate(containers[pos].get("Items", [])):
                        held["Slot"] = Byte(number)

        builder = restart.GunRestartTest()
        self.addCleanup(builder.doCleanups)
        builder.build(change=change)
        self.root = builder.root
        for part, lines in ((1, rows), (2, later)):
            with (self.root / f"logs/part{part}.log").open("a", encoding="utf8") as log:
                log.write("\n" + "\n".join(lines))

    def assert_result(self, expected, *texts):
        with (redirect_stdout(StringIO()) as out,
              mock.patch.multiple(gun_restart_check, SITE={}, BOXES=[test_save_check.BOX])):
            found = loot_limit_trial.main(["judge", str(self.root), "--exits", "0", "0", "0"])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "RELEASE: BLOCKED", "not adopted"):
            self.assertIn(text, out.getvalue())

    def test_both_kinds_exact_from_the_first_save_on(self):
        self.build()
        self.assert_result(0, "STRICT RESULT, unchanged rules: PASSED", "LOOT LIMIT TRIAL: PASSED",
                           "lrtactical:blood_pack at", "lrtactical:rgn at")

    def test_the_failure_of_the_real_run_still_fails(self):
        for limits, text in ((((None, None), (2, 6), (2, 6)), "STRICT RESULT, unchanged rules: FAILED"),
                             (((None, 6), (2, 6), (2, 6)), "limit None, expected 2"),
                             (((2, None), (2, 6), (2, 6)), "limit None, expected 6")):
            with self.subTest(limits):
                self.build((), limits)
                self.assert_result(1, "LOOT LIMIT TRIAL: FAILED", text)

    def test_wrong_acts_of_the_trial_fail(self):
        for rows, options, text in (
                ((GOOD[0], row(GRENADE, 64, result="refused_limit")), {}, "left unchanged, refused_limit"),
                ((GOOD[0], row(GRENADE, 6, now=2)), {}, "the count, the result or another slot is wrong"),
                ((GOOD[0], row(GRENADE, 6, others="false")), {}, "the count, the result or another slot is wrong"),
                ((GOOD[0], row(0, 6)), {}, "does not show this item, count and limit"),
                (GOOD, {"later": [row(PACK, 2, visit=2)]}, "must never touch a saved item"),
                (GOOD, {"limits": ((2, 5),) * 3}, "limit Int(5), expected 6")):
            with self.subTest(text):
                self.build(rows, **options)
                self.assert_result(1, text)

    def test_missing_evidence_is_incomplete(self):
        self.build(GOOD[:1])
        self.assert_result(2, "No fresh lrtactical:rgn was converted")
        self.build(GOOD[:1], ((2, None),) * 3, grenade="lrtactical:other")  # Another throwable is none of our business.
        self.assert_result(2, "STRICT RESULT, unchanged rules: PASSED", "No fresh lrtactical:rgn was converted")
        self.build((GOOD[0], row(GRENADE, 6, before="true")))
        self.assert_result(2, "had nothing to solve")


class LootLimitFilesTest(unittest.TestCase):
    def test_fix_is_limited_to_two_kinds_and_fresh_loot(self):
        frozen = (REPO / loot_limit_trial.FROZEN).read_text(encoding="utf8")
        derived = loot_limit_trial.derive(frozen)
        for pair in ("{}", "()"):
            self.assertEqual(derived.count(pair[0]), derived.count(pair[1]))
        for text in ('"lrtactical:consumable", List.of("ConsumableId", "lrtactical:blood_pack")',
                     '"lrtactical:throwable", List.of("ThrowableId", "lrtactical:rgn")', 'contains("LootTable")',
                     "getBlockPos().equals(rolling)", "names(saved, kind)", "slot.set(reloaded)"):
            self.assertEqual(1, derived.count(text), text)
        # The proof before a stack is replaced stays as it was, and no limit, count or block is written by our code.
        proof = [text[text.index("    private static void reload("):text.index("    private static List<Tag> others(")]
                 for text in (frozen, derived)]
        self.assertEqual(*proof)
        for text in ("setCount", "stack.set(", "reloaded.set(", "applyComponents", "setBlock", "setLootTable", "new ItemStack", "pass++"):
            self.assertNotIn(text, derived)
        with self.assertRaisesRegex(ValueError, "exactly once"):
            loot_limit_trial.derive(derived)

    def test_run_equals_the_restart_check_except_for_the_trial(self):
        def read(name):
            return (REPO / f"tools/{name}").read_text(encoding="utf8")

        script, accepted = read("alpha3-loot-limit.sh"), read("alpha3-gun-restart.sh")
        for kind in ("sha256sum", "sha512sum", "neo_version=21.1.262", "cdn.modrinth.com", "--zct-only", "GITHUB_ACTIONS"):
            lines = [[line for line in text.splitlines() if kind in line and not line.startswith("#")] for text in (script, accepted)]
            self.assertTrue(lines[0])
            self.assertEqual(*lines)
        setup = [read(f"alpha3-{name}.init.gradle") for name in ("loot-limit", "gun-restart")]
        self.assertEqual(*(text[text.index("onboardAccessibility"):text.rindex("'''")] for text in setup))
        for name in ("build.gradle", "tools/alpha3-gun-restart.init.gradle", "tools/alpha3-candidate.init.gradle"):
            self.assertNotIn("loot-limit", (REPO / name).read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()
