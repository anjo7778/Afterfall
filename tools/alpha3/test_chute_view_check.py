"""Offline checks for the judge of the render distance trial on invented logs. No game, download or mod file is used."""
from contextlib import redirect_stdout
from io import StringIO
import unittest

import candidate_jar
import chute_view_check as view
import test_chute_guard_check as jump

CHANGED = "Changing view distance to 2, from 8"


def lowering(attempt, moved="false", distance=8):
    return f"AF_CHUTE_VIEW lowering attempt={attempt} view={distance} requested=8 moved={moved}"


def rename(lines):
    """The records of the teleport trial under this check's name, with the lowering before each outbound one."""
    result, seen = [CHANGED], set()  # The first change comes before the chute is placed.
    for line in lines:
        line = line.replace("AF_CHUTE_JUMP", "AF_CHUTE_VIEW")
        if " first " in line:
            attempt = int(line.split("attempt=")[1].split()[0])
            if attempt not in seen:
                result += [lowering(attempt), CHANGED]
            seen.add(attempt)
        result.append(line)
    return result


OFF, ON = rename(jump.OFF), rename(jump.ON)


class ViewTests(unittest.TestCase):
    def judge(self, off=OFF, off_exit=1, on=ON, on_exit=0):
        with redirect_stdout(StringIO()) as out:
            code = view.judge("\n".join(off), off_exit, "\n".join(on), on_exit)
        return code, out.getvalue()

    def test_pass_needs_the_crash_and_the_guard(self):
        code, out = self.judge()
        self.assertEqual(0, code, out)
        self.assertIn("EXPECTED CRASH without the guard", out)
        self.assertIn("With the guard: 9 attempts out of reach, 10 client chutes dropped", out)
        for name, options, expected in (
                ("no crash without the guard", {"off": OFF[:-1], "off_exit": 0}, 2),
                ("crash with the guard", {"on": [*ON, jump.FAULT], "on_exit": 1}, 1),
                ("guard in the control", {"off": [*OFF[:-1], jump.DROPPED, jump.FAULT]}, 1),
                ("chute kept", {"on": [line.replace("chute=false", "chute=true") for line in ON]}, 1),
                ("run cut off", {"on": ON[:-1]}, 1)):
            with self.subTest(name):
                code, out = self.judge(**options)
                self.assertEqual(expected, code, out)

    def test_only_a_lower_distance_counts_as_the_cause(self):
        def without(lines, text):
            return [line for line in lines if line != text]

        for name, options, expected, text in (
                ("moved in the control", {"off": [line.replace("moved=false", "moved=true") for line in OFF]}, 1, "player moved"),
                ("moved with the guard", {"on": jump.swap(ON, lowering(4), lowering(4, "true"))}, 1, "player moved"),
                ("teleport check active", {"on": [*ON, "AF_CHUTE_JUMP placed pos=1,2,3"]}, 1, "teleport check"),
                ("not lowered by the game", {"off": without(OFF, CHANGED)}, 2, "without a lowered distance"),
                ("no record of the check", {"off": without(OFF, lowering(2))}, 2, "without a lowered distance"),
                ("never at 8", {"on": jump.swap(ON, lowering(3), lowering(3, distance=4))}, 2, "the distance was 4"),
                ("one lowering missing", {"on": without(ON, lowering(5))}, 2, "expected 10 lowered distances")):
            with self.subTest(name):
                code, out = self.judge(**options)
                self.assertEqual(expected, code, out)
                self.assertIn(text, out)
        # The change must come before the chute's first tick, not after it.
        late = jump.swap(OFF, lowering(2), None)
        late.insert(-1, lowering(2))
        late.insert(-1, CHANGED)
        code, out = self.judge(off=late)
        self.assertEqual(2, code, out)

    def test_fixture_moves_nobody_and_stays_separate(self):
        source = jump.read("src/chuteview/java/dev/afterfall/ChuteViewCheck.java")
        for text in ("teleport", ".move(", "catch", "removeBlockEntity", "ChuteReachGuard", "setViewDistance"):
            self.assertNotIn(text, source)
        self.assertIn(f"HIGH = {view.HIGH};", source)
        self.assertIn(f"LOW = {view.LOW};", source)
        self.assertIn(f"ATTEMPTS = {view.guard.ATTEMPTS};", source)
        # Client reach is the render distance and three more. The server sends up to one more.
        self.assertIn("DISTANCE = 7;", source)
        self.assertTrue(view.LOW + 3 < 7 <= view.HIGH + 1)
        self.assertNotIn("src/chuteview/java", candidate_jar.PRODUCTION)
        for name in ("build.gradle", "tools/alpha3-chute-guard.init.gradle"):
            self.assertNotIn("chuteview", jump.read(name))
        script = jump.read("tools/alpha3-chute-view.sh")
        self.assertLess(script.index("github-hosted ]]"), script.index("gradlew"))


if __name__ == "__main__":
    unittest.main()
