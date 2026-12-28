"""Offline checks for the safe travel run on invented logs and source text. No game, Gradle or mod file is used."""
from contextlib import redirect_stdout
import difflib
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import candidate_jar
import safe_travel_check
import safe_travel_jar
import test_chute_fault_report as chutes


def read(name):
    return (candidate_jar.REPO / name).read_text(encoding="utf8")


def move(visit, start, end, kind="hop"):
    return f"[Server thread/INFO]: AF_SAFE_TRAVEL {kind} pass={visit} time=900 from={start} to={end} held=117"


def arrived(visit):
    return f"[Server thread/INFO]: AF_SAFE_TRAVEL arrived pass={visit} time=905 pos=1794,35,6991 chunk=112,436"


def client(kind, chute="false"):
    return f"[Render thread/INFO]: AF_SAFE_TRAVEL {kind} pass=1 time=900 chunk=3,-2 player=112,436 chutes={chute}"


GOOD = [move(1, "0,-1", "112,436", "start"), client("left_behind"),
        *(line for visit in (1, 2, 3) for line in (move(visit, "112,436", "113,435"), chutes.row(visit=visit), arrived(visit)))]


class TravelTests(unittest.TestCase):
    def judge(self, lines):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            path = Path(folder) / "game.log"
            path.write_text("\n".join(lines), encoding="utf8")
            return safe_travel_check.main([str(path)]), out.getvalue()

    def test_short_moves_in_every_visit_pass(self):
        code, out = self.judge(GOOD)
        self.assertEqual(0, code, out)
        self.assertIn("Long teleports stay unsafe", out)

    def test_every_unsafe_sign_fails(self):
        for name, line, text in (
                ("long hop", move(2, "118,436", "110,434"), "more than one chunk"),
                ("second start", move(2, "0,-1", "112,436", "start"), "other than the first one"),
                ("chunk out of reach", client("lost"), "out of reach on the client"),
                ("chute out of reach", chutes.AWAY, "chute records out of reach"),
                ("chute at spawn", client("left_behind", "true"), "near the world spawn"),
                ("travel stopped", "IllegalStateException: AF_SAFE_TRAVEL failed client did not follow to 1,2", "did not follow"),
                ("crash", "\n".join(chutes.FAULT), "the client crashed")):
            with self.subTest(name):
                code, out = self.judge([*GOOD, line])
                self.assertEqual(1, code, out)
                self.assertIn(text, out)

    def test_missing_evidence_is_never_a_pass(self):
        for name, lines, text in (
                ("visit", [line for line in GOOD if "arrived pass=3" not in line], "visit 3 reached no container"),
                ("chute", [line for line in GOOD if "AF_CLIENT_CHUTE pass=2" not in line], "visit 2 never loaded the chute"),
                ("moves", [line for line in GOOD if " hop " not in line], "no short move"), ("empty", [], "no short move")):
            with self.subTest(name):
                code, out = self.judge(lines)
                self.assertEqual(2, code, out)
                self.assertIn(text, out)

    def test_the_derived_fixture_changes_only_the_teleport(self):
        frozen = read(f"{safe_travel_jar.FROZEN}/{safe_travel_jar.NAME}")
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()):
            repo = Path(folder)
            source = repo / safe_travel_jar.FROZEN / safe_travel_jar.NAME
            source.parent.mkdir(parents=True)
            source.write_text(frozen, encoding="utf8")
            with patch.object(candidate_jar, "REPO", repo):
                self.assertEqual(0, safe_travel_jar.main(["prepare"]))
            derived = (repo / safe_travel_jar.DERIVED / safe_travel_jar.NAME).read_text(encoding="utf8")
        changes = [line for line in difflib.ndiff(frozen.splitlines(), derived.splitlines()) if line[0] in "+-"]
        self.assertEqual([f"- {safe_travel_jar.OLD.rstrip()}"], [line for line in changes if line[0] == "-"])
        self.assertEqual([f"+ {line}" for line in safe_travel_jar.NEW.splitlines()], [line for line in changes if line[0] == "+"])
        with self.assertRaises(ValueError):
            safe_travel_jar.derive(derived)

    def test_the_run_keeps_all_checks_and_hides_no_crash(self):
        source, script = read("src/safetravel/java/dev/afterfall/SafeTravel.java"), read("tools/alpha3-safe-travel.sh")
        for text in ("catch", ".unload(", ".drop(", "updateView", "clearAllBlockEntities", "setRemoved", "setBlock", "addRegionTicket"):
            self.assertNotIn(text, source)
        for text in ("start", "hop", "left_behind", "lost"):
            self.assertIn(f'"{text}"', source)
        for text in ("!= github-hosted", "sha256sum -c", "sha512sum -c", "chute_fault_report.py", "blood_pack_check.py",
                     'gun_city_check.py "$root" --exit "$client"', "if [[ $client != 0 || $travel == 1 ]]; then exit 1; fi"):
            self.assertIn(text, script)
        self.assertNotIn("curl", script)
        self.assertNotIn(safe_travel_jar.FROZEN, safe_travel_jar.FIXTURES)
        self.assertEqual({f"dev/afterfall/{name}" for name in (
            "StackLimitWatch", "BloodPackReload", "ClientChuteWatch", "EngineFuelRecorder", "SafeTravel")},
            candidate_jar.sources(candidate_jar.REPO, [root for root in safe_travel_jar.FIXTURES if root != safe_travel_jar.DERIVED]))


if __name__ == "__main__":
    unittest.main()
