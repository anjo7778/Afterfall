"""Offline checks for the plain chute regression on invented logs. No game, download or mod file is used."""
from contextlib import redirect_stdout
from io import StringIO
import unittest

import candidate_jar
import chute_fault_report
import chute_guard_check
import chute_plain
import test_chute_guard_check as smart


def plain(lines):
    return [line.replace(chute_plain.SMART, chute_plain.PLAIN) for line in lines]


class PlainChuteTests(unittest.TestCase):
    def judge(self, off, on, off_exit=1, on_exit=0):
        with redirect_stdout(StringIO()) as out:
            code = chute_plain.judge("\n".join(off), off_exit, "\n".join(on), on_exit)
        return code, out.getvalue()

    def test_only_the_plain_chute_counts(self):
        before = chute_fault_report.CHUTE, chute_guard_check.RETURNED
        off, on = plain(smart.OFF), plain(smart.ON)
        code, out = self.judge(off, on)
        self.assertEqual(0, code, out)
        self.assertIn("Expected chute: create:chute\n", out)
        for name, case, expected, text in (
                ("smart chute crashed", (smart.OFF, on), 1, "another one than the known fault"),
                ("smart chute returned", (off, smart.ON), 1, "not complete after the return"),
                ("guard does not know the plain chute", (off, [*on[:5], off[-1]], 1, 1), 1, "failed with the guard"),
                ("no crash without the guard", (off[:-1], on, 0), 2, "the known fault did not occur")):
            with self.subTest(name):
                code, out = self.judge(*case)
                self.assertEqual(expected, code, out)
                self.assertIn(text, out)
        # The accepted judge still expects the smart chute.
        self.assertEqual(before, (chute_fault_report.CHUTE, chute_guard_check.RETURNED))
        with redirect_stdout(StringIO()):
            self.assertEqual(0, chute_guard_check.judge("\n".join(smart.OFF), 1, "\n".join(smart.ON), 0))

    def test_copy_differs_in_one_block_and_the_guard_names_it(self):
        frozen = smart.read(f"{chute_plain.FROZEN}/{chute_plain.NAME}")
        derived = chute_plain.derive(frozen)
        changed = [pair for pair in zip(frozen.splitlines(), derived.splitlines()) if pair[0] != pair[1]]
        self.assertEqual(1, len(changed))
        self.assertIn(f'parse("{chute_plain.PLAIN}")', changed[0][1])
        self.assertEqual(len(frozen.splitlines()), len(derived.splitlines()))
        with self.assertRaises(ValueError):
            chute_plain.derive(derived)

    def test_run_reuses_the_accepted_setup(self):
        script, setup, accepted = (smart.read(f"tools/{name}") for name in (
            "alpha3-chute-plain.sh", "alpha3-chute-plain.init.gradle", "alpha3-chute-guard.sh"))
        order = [script.index(text) for text in ("!= github-hosted", "chute_plain.py prepare", "./gradlew", "chute_plain.py judge")]
        self.assertEqual(sorted(order), order)
        self.assertIn("-I tools/alpha3-chute-guard.init.gradle -I tools/alpha3-chute-plain.init.gradle", script)
        self.assertIn(f"'{chute_plain.DERIVED}'", setup)
        self.assertIn(f"'{chute_plain.NAME}'", setup)
        for text in ("ORG_GRADLE_PROJECT_neo_version=21.1.262", "for mode in off on; do", 'chute_guard_check.py stage "$root"'):
            self.assertIn(text, script)
            self.assertIn(text, accepted)
        self.assertNotIn("chute", (candidate_jar.REPO / "build.gradle").read_text(encoding="utf8").lower())


if __name__ == "__main__":
    unittest.main()
