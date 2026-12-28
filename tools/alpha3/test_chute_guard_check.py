"""Offline checks for the judge of the chute guard trial on invented logs. No game, download or mod file is used."""
from contextlib import redirect_stdout
from io import StringIO
import unittest

import candidate_jar
import chute_guard_check as guard

PLACED = "AF_CHUTE_JUMP placed pos=600,-58,8"
FAULT = ("Caused by: java.lang.IllegalStateException: Invalid block entity create:smart_chute // some.SmartChuteBlockEntity "
         "state at BlockPos{x=600, y=-58, z=8}, got Block{minecraft:void_air}")
DROPPED = "AF_CHUTE_GUARD dropped pos=600,-58,8"
END = [guard.RETURNED, "AF_CHUTE_JUMP server same=true", "AF_CHUTE_JUMP DONE attempts=10"]


def first(attempt, reach="false"):
    return f"AF_CHUTE_JUMP first attempt={attempt} reach={reach} chute=true"


def later(attempt, chute="false", ticks=20):
    return f"AF_CHUTE_JUMP later attempt={attempt} reach=false chute={chute} table_ticks={ticks}"


OFF = [PLACED, first(1, "true"), later(1, "true"), first(2), FAULT]
ON = [PLACED, first(1, "true"), DROPPED, later(1), first(2), DROPPED, later(2), *END]


def read(name):
    return (candidate_jar.REPO / name).read_text(encoding="utf8")


class GuardTests(unittest.TestCase):
    def judge(self, off=OFF, off_exit=1, on=ON, on_exit=0):
        with redirect_stdout(StringIO()) as out:
            code = guard.judge("\n".join(off), off_exit, "\n".join(on), on_exit)
        return code, out.getvalue()

    def test_pass_needs_the_crash_without_the_guard(self):
        code, out = self.judge()
        self.assertEqual(0, code, out)
        self.assertIn("EXPECTED CRASH without the guard", out)
        code, out = self.judge(off=[PLACED, first(1), later(1, "true"), *END], off_exit=0)
        self.assertEqual(2, code, out)
        self.assertIn("the known fault did not occur, 1 attempts", out)

    def test_another_crash_is_not_the_proof(self):
        for name, off, exit_code, text in (
                ("other fault", OFF[:-1], 1, "not with the known fault"),
                ("other place", [*OFF[:-1], FAULT.replace("x=600", "x=601")], 1, "another one"),
                ("in reach", [PLACED, first(1, "true"), FAULT], 1, "without a new chute out of reach"),
                ("client went on", OFF, 0, "did not stop"), ("guard active", [*OFF, DROPPED], 1, "was active")):
            with self.subTest(name):
                code, out = self.judge(off=off, off_exit=exit_code)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)

    def test_guard_must_be_narrow_and_complete(self):
        for name, on, exit_code, text in (
                ("crash", [*ON[:5], FAULT], 1, "failed with the guard"),
                ("chute kept", [*ON[:6], later(2, "true"), *END], 0, "was not dropped"),
                ("other ticks skipped", [*ON[:6], later(2, ticks=0), *END], 0, "ticked 0 times"),
                ("other thing dropped", [*ON, "AF_CHUTE_GUARD dropped pos=1,2,3"], 0, "something other"),
                ("not restored", [*ON[:7], guard.RETURNED.replace("chute=create:smart_chute", "chute=none"), *END[1:]], 0, "after the return"),
                ("server changed", [line.replace("same=true", "same=false") for line in ON], 0, "server's chute"),
                ("unfinished", ON[:-1], 0, "did not finish")):
            with self.subTest(name):
                code, out = self.judge(on=on, on_exit=exit_code)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)
        self.assertEqual(2, self.judge(on=[PLACED, first(1, "true"), DROPPED, later(1), *END])[0])

    def test_guard_stays_separate_and_uses_narrow_calls(self):
        source = read("src/chuteguard/java/dev/afterfall/ChuteReachGuard.java")
        self.assertIn("chunk.removeBlockEntity(pos)", source)
        for text in ("catch", ".unload(", "clearAllBlockEntities", "ServerLevel", "getSingleplayerServer", "setBlock", "com.simibubi"):
            self.assertNotIn(text, source)
        self.assertNotIn("catch", read("src/chutejump/java/dev/afterfall/ChuteJumpCheck.java"))
        # The guard would hide the crash that every other check must show.
        for path in [candidate_jar.REPO / "build.gradle", *(candidate_jar.REPO / "tools").rglob("*")]:
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (
                    "alpha3-chute-guard.init.gradle", "test_chute_guard_check.py"):
                self.assertNotIn("src/chuteguard", path.read_text(encoding="utf8"), path.name)


if __name__ == "__main__":
    unittest.main()
