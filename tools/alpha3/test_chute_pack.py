"""Offline checks for the packaged chute guard trial on invented JARs and logs. No game, Gradle, download or real JAR is used."""
from contextlib import redirect_stdout
from io import StringIO
import unittest
from zipfile import ZipFile

import candidate_jar
import chute_pack_check as check
import chute_pack_jar as pack
import test_candidate_jar

PLACED = "AF_CHUTE_PACK placed pos=120,-58,8"
DROPPED = "AF_CHUTE_GUARD dropped pos=120,-58,8"
AWAY = "AF_CHUTE_PACK away dimension=minecraft:the_nether old_chute=false"
END = ["AF_CHUTE_PACK server same=true", "AF_CHUTE_PACK DONE attempts=4"]
FAULT = ("Invalid block entity create:smart_chute // some.SmartChuteBlockEntity state at BlockPos{x=120, y=-58, z=8}, "
         "got Block{minecraft:void_air}")
GUARD = pack.GUARD_CLASS + ".class"


def before(number, state=check.OVERLAP):
    return f"AF_CHUTE_PACK before attempt={number} {state}"


def after(number, old="false", same="true"):
    return f"AF_CHUTE_PACK after attempt={number} old_chute={old} new_same={same}"


def later(number, reach="true", same="true", ticks=20):
    return f"AF_CHUTE_PACK later attempt={number} reach={reach} new_same={same} table_ticks={ticks}"


# Between two attempts the distance is lowered again, so the guard drops the last chute once more, outside a counted tick.
LOG = [PLACED, *(line for i in (1, 2, 3) for line in (before(i), DROPPED, after(i), later(i), DROPPED)),
       AWAY, before(4, check.RETURNED), after(4), later(4), *END]


def swap(old, new):
    at = LOG.index(old)
    return [*LOG[:at], *([new] if new else []), *LOG[at + 1:]]


class PackTests(unittest.TestCase):
    def judge(self, lines, code=0):
        with redirect_stdout(StringIO()) as out:
            result = check.judge("\n".join(lines), code)
        return result, out.getvalue()

    def jars(self):
        """Default, opt-out and opt-in entries over an invented repository."""
        base = test_candidate_jar.CandidateTests()
        base.setUp()
        self.addCleanup(base.doCleanups)
        for root, name in ((pack.GUARD, "ChuteReachGuard"), (pack.CHECK, "ChutePackCheck")):
            path = base.repo / root / f"dev/afterfall/{name}.java"
            path.parent.mkdir(parents=True)
            path.write_text(name, encoding="utf8")
        ordinary = {name: data for name, data in base.good.items() if "EngineFuelSave" not in name}
        return base, ordinary, {**ordinary, GUARD: test_candidate_jar.CLASS}

    def compare(self, base, *entries):
        paths = [base.jar(rows.items(), f"{i}.jar") for i, rows in enumerate(entries)]
        return pack.compare(*paths, base.repo)

    def test_guard_is_only_in_the_opt_in(self):
        base, ordinary, guarded = self.jars()
        lists = candidate_jar.PRODUCTION, candidate_jar.FIXTURES, candidate_jar.TRIAL
        self.assertEqual([], self.compare(base, ordinary, ordinary, guarded))
        changed = {**guarded, "dev/afterfall/Afterfall.class": test_candidate_jar.CLASS + b"other"}
        for name, entries, text in (
                ("guard in the default", (guarded, ordinary, guarded), "default: holds the guard"),
                ("guard in the opt-out", (ordinary, guarded, guarded), "opt-out: holds the guard"),
                ("opt-in without guard", (ordinary, ordinary, ordinary), f"opt-in: Missing class: {pack.GUARD_CLASS}"),
                ("opt-in changes more", (ordinary, ordinary, changed), "opt-in against default: dev/afterfall/Afterfall.class"),
                ("check in the opt-in", (ordinary, ordinary, {**guarded, "dev/afterfall/ChutePackCheck.class": test_candidate_jar.CLASS}),
                 "opt-in: Not a production class")):
            with self.subTest(name):
                problems = self.compare(base, *entries)
                self.assertTrue(any(text in problem for problem in problems), problems)
        # The candidate's own rules are untouched and refuse the guard.
        self.assertEqual(lists, (candidate_jar.PRODUCTION, candidate_jar.FIXTURES, candidate_jar.TRIAL))
        self.assertNotIn(pack.GUARD, candidate_jar.PRODUCTION)
        candidate = base.jar([*base.good.items(), (GUARD, test_candidate_jar.CLASS)])
        self.assertEqual([f"Not a production class: {GUARD}"], candidate_jar.inspect(candidate, base.repo))

    def test_game_uses_the_opt_in_jar_unchanged(self):
        base, _, guarded = self.jars()
        classes = base.classes("Afterfall", "ChuteReachGuard", "ChutePackCheck", "ChutePackCheck$Stage")
        target = base.repo / "trial.jar"
        added = pack.with_lists(candidate_jar.make_trial, base.jar(guarded.items()), classes, target, base.repo,
                                PRODUCTION=(pack.MAIN, pack.GUARD), FIXTURES=(pack.CHECK,))
        self.assertEqual({"dev/afterfall/ChutePackCheck.class", "dev/afterfall/ChutePackCheck$Stage.class"}, set(added))
        with ZipFile(target) as archive:
            self.assertEqual(test_candidate_jar.CLASS, archive.read(GUARD))  # From the JAR, not the loose class.
        log = base.repo / "latest.log"
        for name, expected in ((pack.TRIAL, 0), (candidate_jar.TRIAL, 5)):
            log.write_text(test_candidate_jar.FOUND.format(name), encoding="utf8")
            with redirect_stdout(StringIO()):
                self.assertEqual(expected, pack.main(["origin", str(log)]))

    def test_new_chute_must_survive(self):
        code, out = self.judge(LOG)
        self.assertEqual(0, code, out)
        for name, lines, exit_code, text in (
                ("new chute removed", swap(after(2), after(2, same="false")), 0, "attempt 2: the guard removed the chute of the new chunk"),
                ("two chutes dropped", swap(after(2), f"{DROPPED}\n{after(2)}"), 0, "dropped 2 chutes"),
                ("old chute kept", swap(after(1), after(1, old="true")), 0, "kept the chute of the old chunk"),
                ("lost later", swap(later(3), later(3, same="false")), 0, "attempt 3: the new chunk or its chute was lost"),
                ("out of reach later", swap(later(3), later(3, reach="false")), 0, "was lost later"),
                ("other ticks skipped", swap(later(1), later(1, ticks=0)), 0, "ticked 0 times"),
                ("removed after the Nether", swap(after(4), after(4, same="false")), 0, "attempt 4: the guard removed"),
                ("dropped after the Nether", swap(after(4), f"{DROPPED}\n{after(4)}"), 0, "attempt 4: the guard dropped 1"),
                ("old world kept", swap(AWAY, AWAY.replace("false", "true")), 0, "old world"),
                ("other place", [*LOG, "AF_CHUTE_GUARD dropped pos=1,2,3"], 0, "something other"),
                ("server changed", swap(END[0], END[0].replace("true", "false")), 0, "server's chute changed"),
                ("known fault", [*LOG, FAULT], 1, "the client failed"), ("other exit", LOG, 1, "the client failed")):
            with self.subTest(name):
                code, out = self.judge(lines, exit_code)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)

    def test_untried_replacement_is_no_pass(self):
        for name, lines in (
                ("old chunk gone before", swap(before(2), before(2, check.RETURNED))),
                ("same chunk refilled", swap(before(2), before(2, check.OVERLAP.replace("distinct=true", "distinct=false")))),
                ("one load only", swap(before(1), before(1, check.OVERLAP.replace("loads=2", "loads=1")))),
                ("record missing", swap(later(3), None)), ("no Nether", swap(AWAY, None)),
                ("attempt missing", [line for line in LOG if "attempt=3 " not in line]),
                ("server not compared", swap(END[0], None)), ("unfinished", LOG[:-1]), ("empty", [])):
            with self.subTest(name):
                code, out = self.judge(lines)
                self.assertEqual(2, code, out)

    def test_trial_stays_separate_and_hosted(self):
        def read(name):
            return (candidate_jar.REPO / name).read_text(encoding="utf8")

        script, setup = read("tools/alpha3-chute-pack.sh"), read("tools/alpha3-chute-pack.init.gradle")
        self.assertIn("!= github-hosted", script)
        self.assertIn('\n./gradlew jar "${flags[@]}"\n', script)  # The ordinary build has no init script and no option.
        self.assertIn(pack.TRIAL, script)
        self.assertIn(pack.TRIAL, setup)
        self.assertNotIn("chute", read("build.gradle").lower())
        source = read(f"{pack.CHECK}/dev/afterfall/ChutePackCheck.java")
        for text in ("catch", "removeBlockEntity(", ".unload(", "clearAllBlockEntities", "ChuteReachGuard."):
            self.assertNotIn(text, source)
        self.assertEqual({pack.GUARD_CLASS}, candidate_jar.sources(candidate_jar.REPO, [pack.GUARD]))
        for folder in ("tools", ".github"):
            for path in (candidate_jar.REPO / folder).rglob("*"):
                if path.suffix in (".py", ".sh", ".gradle", ".yml") and path.name not in (
                        "chute_pack_jar.py", "test_chute_pack.py", "alpha3-chute-pack.init.gradle"):
                    self.assertNotIn(pack.CHECK, path.read_text(encoding="utf8"), path.name)


if __name__ == "__main__":
    unittest.main()
