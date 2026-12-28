"""Offline checks for the chute guard trial in the full ZCT profile, on invented logs and source text. Starts no game."""
from contextlib import redirect_stdout
import difflib
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import candidate_jar
import safe_travel_jar
import test_chute_fault_report as chutes
import zct_chute_guard_check as guard
import zct_chute_guard_jar

DROPPED = f"AF_CHUTE_GUARD dropped pos={guard.CHUTE}"
WHOLE = "chunk=found chute=Block{create:smart_chute}[powered=false] entity=create:smart_chute blocks=ab12 entities=9:77"


def read(name):
    return (candidate_jar.REPO / name).read_text(encoding="utf8")


def row(when, visit, trip, kind, reach, chutes, others=8):
    return f"AF_LONG_TRAVEL {when} pass={visit} trip={trip} kind={kind} reach={reach} chutes={chutes} others={others}"


def look(side, visit, moment, text=WHOLE):
    return f"AF_LONG_TRAVEL {side} pass={visit} moment={moment} {text} data={'5c' if side == 'server' else 'none'}"


STATE = "player=116,432 tracked=true pending=false holder=31_St:_minecraft:full_Ch:_minecraft:full_ENTITY_TICKING"


def ready(visit):
    return f"AF_LONG_TRAVEL ready pass={visit} ticks=60 serverHeld=40 clientHeld=30 {STATE}"


def settled(visit, what="settled", quiet=40, fluids=0):
    return f"AF_LONG_TRAVEL {what} pass={visit} ticks=900 serverHeld=40 clientHeld=900 quiet={quiet} fluids={fluids} {STATE}"


def changed(side, visit, total=0, listed=0, kinds=0):
    return f"AF_LONG_TRAVEL changed side={side} pass={visit} total={total} listed={listed} kinds={kinds} time=900..1400"


def block(side, visit, x=1905):
    return (f"AF_LONG_TRAVEL block side={side} pass={visit} pos={x},64,6920 "
            "before=Block{minecraft:air} after=Block{minecraft:water}[level=3]")


def visit(number):
    looks = {moment: [look(side, number, moment) for side in ("server", "client")] for moment in ("baseline", "returned")}
    trips = [line for trip in (1, 2, 3) for line in (
        row("first", number, trip, "outbound", "false", 1), DROPPED, row("later", number, trip, "outbound", "false", 0))]
    return [row("first", number, 0, "approach", "true", 1), ready(number), settled(number), *looks["baseline"], *trips,
            row("first", number, 4, "return", "true", 1), row("later", number, 4, "return", "true", 1), *looks["returned"],
            changed("server", number), changed("client", number),
            row("first", number, 4, "visit", "true", 1)]


GOOD = [line for number in (1, 2, 3) for line in visit(number)]


class ZctGuardTests(unittest.TestCase):
    def judge(self, lines, code=0):
        with TemporaryDirectory() as folder, redirect_stdout(StringIO()) as out:
            path = Path(folder) / "game.log"
            path.write_text("\n".join(lines), encoding="utf8")
            return guard.main([str(path), "--exit", str(code)]), out.getvalue()

    def change(self, old, new):
        self.assertEqual(1, GOOD.count(old), old)
        return [line for given in GOOD for line in ([new] if given == old else [given]) if line]

    def test_three_exposed_and_whole_visits_pass(self):
        code, out = self.judge(GOOD)
        self.assertEqual(0, code, out)
        self.assertIn("Visit 3: 3 of 3 controlled trips exposed a new chute, and 0 of the visit's own", out)
        code, out = self.judge([*GOOD, row("first", 2, 4, "visit", "false", 1)])
        self.assertEqual(0, code, out)
        self.assertIn("and 1 of the visit's own", out)

    def test_every_fault_fails(self):
        for name, lines, code, text in (
                ("crash", [*GOOD, *chutes.FAULT], 1, "the client failed"), ("other exit", GOOD, 1, "the client failed"),
                ("stopped", [*GOOD, "AF_LONG_TRAVEL failed no progress at SENDING of trip 1"], 0, "no progress"),
                ("chute kept", self.change(row("later", 2, 1, "outbound", "false", 0), row("later", 2, 1, "outbound", "false", 1)), 0, "kept out of reach"),
                ("others dropped", self.change(row("later", 2, 1, "outbound", "false", 0), row("later", 2, 1, "outbound", "false", 0, 7)), 0, "from 8 to 7"),
                ("no chute after return", self.change(row("later", 3, 4, "return", "true", 1), row("later", 3, 4, "return", "true", 0)), 0, "did not come back"),
                ("client blocks", self.change(look("client", 2, "returned"), look("client", 2, "returned", WHOLE.replace("ab12", "ab13"))), 0, "blocks differ"),
                ("client entities", self.change(look("client", 2, "returned"), look("client", 2, "returned", WHOLE.replace("9:77", "8:76"))), 0, "changed on the client"),
                ("server data", self.change(look("server", 1, "returned"), look("server", 1, "returned").replace("5c", "5d")), 0, "['data'] changed on the server"),
                ("no chunk", self.change(look("client", 1, "returned"), "AF_LONG_TRAVEL client pass=1 moment=returned chunk=none"), 0, "was missing")):
            with self.subTest(name):
                result, out = self.judge(lines, code)
                self.assertEqual(1, result, out)
                self.assertIn(text, out)

    def test_no_exposure_or_evidence_is_never_a_pass(self):
        seen = [line.replace("kind=outbound reach=false chutes=1", "kind=outbound reach=true chutes=1") if "pass=2" in line else line for line in GOOD]
        for name, lines, text in (
                ("reachable in one visit", seen, "visit 2: no new chute was out of reach"),
                ("trip missing", self.change(row("later", 1, 2, "outbound", "false", 0), None), "visit 1: trips are missing"),
                ("trip twice", [*GOOD, row("first", 1, 4, "return", "true", 1)], "visit 1: trips are missing"),
                ("visit missing", [line for line in GOOD if "pass=3" not in line], "visit 3: trips are missing"),
                ("no look", self.change(look("server", 3, "baseline"), None), "not exactly one description"),
                ("guard absent", [line for line in GOOD if line != DROPPED], "never acted"), ("empty", [], "visit 1")):
            with self.subTest(name):
                code, out = self.judge(lines)
                self.assertEqual(2, code, out)
                self.assertIn(text, out)

    def test_a_missing_chunk_is_named_and_the_rest_is_still_judged(self):
        """The shape of the first failure of run 52287679097. It stays a failure."""
        lines = self.change(look("server", 1, "baseline"), "AF_LONG_TRAVEL server pass=1 moment=baseline chunk=none "
                            "serverHeld=0 clientHeld=0 player=116,432 tracked=true pending=false holder=31_St:_minecraft:carvers_FULL")
        broken = look("client", 1, "returned")
        lines[lines.index(broken)] = broken.replace("ab12", "ab13")
        code, out = self.judge(lines)
        self.assertEqual(1, code, out)
        for text in ("FAIL visit 1: the chute's chunk was missing in a description, server baseline",
                     "FAIL visit 1: ['blocks'] changed on the client", "FAIL visit 1: client and server blocks differ",
                     "Visit 1 server baseline: chunk=none serverHeld=0", "holder=31_St:_minecraft:carvers_FULL"):
            self.assertIn(text, out)
        self.assertNotIn("changed on the server", out)

    def test_readiness_is_bounded_and_recorded(self):
        waiting = ready(1).replace("ready", "waiting").replace("clientHeld=30", "clientHeld=0")
        code, out = self.judge([waiting, *GOOD])
        self.assertEqual(0, code, out)
        self.assertIn("Visit 1 waiting: ticks=60 serverHeld=40 clientHeld=0", out)
        for lines in (self.change(ready(1), waiting), [*GOOD, ready(1)]):
            code, out = self.judge(lines)
            self.assertEqual(2, code, out)
            self.assertIn("visit 1: not exactly one record that the chute's chunk was ready", out)
        code, out = self.judge([*GOOD, f"AF_LONG_TRAVEL failed no progress at SETTLING of trip 0, ticks=1200 {STATE}"])
        self.assertEqual(1, code, out)
        self.assertIn("ticks=1200 player=116,432", out)
        source = read("src/longtravel/java/dev/afterfall/LongTravel.java")
        self.assertIn("waited < 60 || serverHeld < LATER || clientHeld < LATER", source)
        self.assertIn("step == Step.SETTLING ? READY_LIMIT : step == Step.FLOWING ? SETTLE_LIMIT : LIMIT", source)

    def test_the_baseline_needs_settled_fluids(self):
        for name, lines in (("missing", self.change(settled(1), None)), ("still waiting", self.change(settled(1), settled(1, fluids=2))),
                            ("a chunk did not run", self.change(settled(1), settled(1, fluids=-1))),
                            ("too short", self.change(settled(1), settled(1, quiet=39))), ("twice", [*GOOD, settled(1)]),
                            ("too late", [*self.change(settled(1), None), settled(1)])):
            with self.subTest(name):
                code, out = self.judge(lines)
                self.assertEqual(2, code, out)
                self.assertIn("visit 1: no proof that the fluids had settled before the first description", out)
        code, out = self.judge([settled(1, "settling", 0, 7), *GOOD, settled(1, "back", 40, 0)])
        self.assertEqual(0, code, out)
        self.assertIn("quiet=0 fluids=7", out)
        code, out = self.judge([*GOOD, settled(1, "failed no progress at FLOWING of trip 0,", 0, 7)])
        self.assertEqual(1, code, out)
        source = read("src/longtravel/java/dev/afterfall/LongTravel.java")
        self.assertIn(f"QUIET = {guard.QUIET};", source)
        for text in ("SETTLE_LIMIT = 3600;", "if (quiet < QUIET || clientHeld < LATER)", "here.getFluidTicks().count()"):
            self.assertIn(text, source)
        for text in ("scheduleTick", "removeIf", "setTickRate", "clearArea"):
            self.assertNotIn(text, source)

    def test_a_change_after_settling_still_fails(self):
        """Settling only moves the first description. Lava that flows after it is a failure, as in run 52297216566."""
        lines = [line.replace("minecraft:water", "minecraft:lava") for line in self.with_changed_blocks((1,))]
        code, out = self.judge(lines)
        self.assertEqual(1, code, out)
        for side in ("server", "client"):
            self.assertIn(f"FAIL visit 1: ['blocks'] changed on the {side}", out)

    def with_changed_blocks(self, visits):
        """The shape of run 52292392071: the blocks differ after the return, on both sides alike."""
        lines = list(GOOD)
        for number in visits:
            for side in ("server", "client"):
                old = look(side, number, "returned")
                lines[lines.index(old)] = old.replace("ab12", "ff" + str(number))
                at = lines.index(changed(side, number))
                lines[at:at + 1] = [block(side, number), f"AF_LONG_TRAVEL kind side={side} pass={number} count=1 "
                                    "blocks=minecraft:air>minecraft:water", changed(side, number, 1, 1, 1)]
        return lines

    def test_changed_blocks_are_listed_and_still_fail(self):
        code, out = self.judge(self.with_changed_blocks((1, 2)))
        self.assertEqual(1, code, out)
        for number in (1, 2):
            for side in ("server", "client"):
                self.assertIn(f"FAIL visit {number}: ['blocks'] changed on the {side}", out)
                self.assertIn(f"Visit {number} {side} kind: count=1 blocks=minecraft:air>minecraft:water", out)
        for side in ("server", "client"):
            self.assertIn(f"Visit 1 {side} block: pos=1905,64,6920 before=Block{{minecraft:air}} after=Block{{minecraft:water}}[level=3]", out)
        self.assertNotIn("Visit 2 server block:", out)  # Only the first failure is printed in full.
        self.assertNotIn("INCOMPLETE", out)

    def test_a_missing_or_wrong_list_is_incomplete(self):
        for name, lines in (("missing", self.change(changed("server", 2), None)),
                            ("twice", [*GOOD, changed("server", 2)]),
                            ("claims a change", self.change(changed("server", 2), changed("server", 2, 1, 0, 1))),
                            ("too few listed", self.change(changed("server", 2), changed("server", 2, 0, 1)))):
            with self.subTest(name):
                code, out = self.judge(lines)
                self.assertEqual(2, code, out)
                self.assertIn("visit 2: the list of changed blocks on the server is missing or does not fit", out)
        hidden = [line for line in self.with_changed_blocks((1,)) if " block side=" not in line and " kind side=" not in line]
        hidden[hidden.index(changed("server", 1, 1, 1, 1))] = changed("server", 1)
        code, out = self.judge(hidden)
        self.assertEqual(1, code, out)
        self.assertIn("FAIL visit 1: ['blocks'] changed on the server", out)
        self.assertIn("INCOMPLETE visit 1: the list of changed blocks on the server", out)
        source = read("src/longtravel/java/dev/afterfall/LongTravel.java")
        self.assertIn("if (total++ < MAX_BLOCKS)", source)
        self.assertIn("limit(MAX_KINDS)", source)

    def test_only_the_teleport_line_differs(self):
        frozen = read(f"{safe_travel_jar.FROZEN}/{safe_travel_jar.NAME}")
        derived = zct_chute_guard_jar.derive(frozen)
        changes = [line for line in difflib.ndiff(frozen.splitlines(), derived.splitlines()) if line[0] in "+-"]
        self.assertEqual([f"- {safe_travel_jar.OLD.rstrip()}"], [line for line in changes if line[0] == "-"])
        self.assertEqual(4, len(changes) - 1)
        self.assertEqual(1, derived.count(safe_travel_jar.JUMP))
        self.assertNotIn("SafeTravel", derived)

    def test_the_run_keeps_every_check(self):
        source, script = read("src/longtravel/java/dev/afterfall/LongTravel.java"), read("tools/alpha3-zct-chute-guard.sh")
        for text in ("catch", "setBlock", "removeBlockEntity", "setRemoved", ".unload(", "addRegionTicket", "ChuteReachGuard"):
            self.assertNotIn(text, source)
        self.assertIn(f"new BlockPos({guard.CHUTE.replace(',', ', ')})", source)
        self.assertIn(f"OUTBOUND = {sum(kind == 'outbound' for kind in guard.KINDS.values())};", source)
        for text in ("!= github-hosted", "sha256sum -c", "sha512sum -c", "alpha3-fuel-record.init.gradle", "blood_pack_check.py",
                     'gun_city_check.py "$root" --exit "$client"', "if [[ $client != 0 || $guard == 1 ]]; then exit 1; fi"):
            self.assertIn(text, script)
        self.assertNotIn("curl", script)
        self.assertEqual({f"dev/afterfall/{name}" for name in (
            "StackLimitWatch", "BloodPackReload", "ClientChuteWatch", "EngineFuelRecorder", "ChuteReachGuard", "LongTravel")},
            candidate_jar.sources(candidate_jar.REPO, [root for root in zct_chute_guard_jar.FIXTURES if root != zct_chute_guard_jar.DERIVED]))


if __name__ == "__main__":
    unittest.main()
