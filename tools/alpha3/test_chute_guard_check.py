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


def later(attempt, chute="false", ticks=20, reach="false"):
    return f"AF_CHUTE_JUMP later attempt={attempt} reach={reach} chute={chute} table_ticks={ticks}"


def swap(lines, old, new):
    """Replace or remove the first line that equals the old one."""
    at = lines.index(old)
    return [*lines[:at], *([new] if new else []), *lines[at + 1:]]


OFF = [PLACED, first(1, "true"), later(1, "true"), first(2), FAULT]
# The return repeats number 10, as in run 52280541947.
BACK = [first(10, "true"), later(10, "true", reach="true")]
ON = [PLACED, first(1, "true"), DROPPED, later(1),
      *(line for attempt in range(2, 11) for line in (first(attempt), DROPPED, later(attempt))), *BACK, *END]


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
                ("chute kept", swap(ON, later(2), later(2, "true")), 0, "was not dropped"),
                ("other ticks skipped", swap(ON, later(2), later(2, ticks=0)), 0, "ticked 0 times"),
                ("other thing dropped", [*ON, "AF_CHUTE_GUARD dropped pos=1,2,3"], 0, "something other"),
                ("not restored", swap(ON, END[0], guard.RETURNED.replace("chute=create:smart_chute", "chute=none")), 0, "after the return"),
                ("server changed", [line.replace("same=true", "same=false") for line in ON], 0, "server's chute"),
                ("unfinished", ON[:-1], 0, "did not finish")):
            with self.subTest(name):
                code, out = self.judge(on=on, on_exit=exit_code)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)
        never = [line.replace("reach=false chute=true", "reach=true chute=true") for line in ON]
        code, out = self.judge(on=never)
        self.assertEqual(2, code, out)
        self.assertIn("no new chute was out of reach", out)

    def test_last_outbound_trip_and_return_are_judged_apart(self):
        """Both carry number 10. A good return must not hide a bad outbound trip, nor the other way round."""
        code, out = self.judge()
        self.assertEqual(0, code, out)
        self.assertIn("Return: first ('true', 'true'), later ('true', 'true', '20')", out)
        for name, on, text in (
                ("outbound chute kept", swap(ON, later(10), later(10, "true")), "attempt 10: the chute was not dropped"),
                ("outbound chunk came back", swap(ON, later(10), later(10, "true", reach="true")), "attempt 10: the chute was not dropped"),
                ("outbound ticks skipped", swap(ON, later(10), later(10, ticks=0)), "attempt 10: the other block entity"),
                ("return out of reach", swap(ON, BACK[0], first(10)), "the return did not bring back"),
                ("return without chute", swap(ON, BACK[1], later(10, reach="true")), "the return did not bring back"),
                ("return without ticks", swap(ON, BACK[1], later(10, "true", 0, "true")), "the return did not bring back")):
            with self.subTest(name):
                code, out = self.judge(on=on)
                self.assertEqual(1, code, out)
                self.assertIn(text, out)

    def test_missing_or_extra_trips_are_incomplete(self):
        without_return = [line for line in ON if line not in BACK]
        for name, on in (("no return", without_return), ("no return record", swap(ON, BACK[1], None)),
                         ("no outbound record", swap(ON, later(10), None)), ("second return", [*ON, *BACK]),
                         ("attempt missing", [line for line in ON if "attempt=5 " not in line]),
                         ("later twice", swap(ON, END[0], f"{later(10, 'true', reach='true')}\n{END[0]}"))):
            with self.subTest(name):
                code, out = self.judge(on=on)
                self.assertEqual(2, code, out)
        # A crash stays a failure, even if every record before it is good.
        self.assertEqual(1, self.judge(on=[*ON, FAULT], on_exit=1)[0])
        self.assertEqual(1, self.judge(on=ON, on_exit=1)[0])

    def test_guard_stays_separate_and_uses_narrow_calls(self):
        source = read("src/chuteguard/java/dev/afterfall/ChuteReachGuard.java")
        self.assertIn("chunk.removeBlockEntity(pos)", source)
        for text in ("catch", ".unload(", "clearAllBlockEntities", "ServerLevel", "getSingleplayerServer", "setBlock", "com.simibubi"):
            self.assertNotIn(text, source)
        self.assertNotIn("catch", read("src/chutejump/java/dev/afterfall/ChuteJumpCheck.java"))
        # The guard would hide the crash that every other check must show.
        for path in [candidate_jar.REPO / "build.gradle", *(candidate_jar.REPO / "tools").rglob("*")]:
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (
                    "alpha3-chute-guard.init.gradle", "test_chute_guard_check.py",
                    "alpha3-zct-chute-guard.init.gradle", "zct_chute_guard_jar.py", "alpha3-chute-view.init.gradle",
                    "alpha3-chute-pack.init.gradle", "chute_pack_jar.py"):
                self.assertNotIn("src/chuteguard", path.read_text(encoding="utf8"), path.name)


if __name__ == "__main__":
    unittest.main()
