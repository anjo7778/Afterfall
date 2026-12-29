"""Offline checks for growth_seam.py on small synthetic saves and logs. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import growth_check
import growth_order
import growth_seam
import test_growth_check as strict_worlds
import test_growth_control as control
from test_growth_check import log

REPO = Path(__file__).resolve().parents[2]
COAL = "minecraft:coal_ore"
INSIDE, MOVED, CORNER = (3250, 70, -1980), (3266, 70, -1980), (3281, -40, -1885)  # Chunks (203, -124), (204, -124), (205, -118).
STATE = ("minecraft:full", "b1", "b2", "a1", "c1", "d1")


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class GrowthSeamTest(unittest.TestCase):
    def build(self, whole, staged, grown, column=201):
        builder = control.GrowthControlTest()
        builder.setUp()
        self.addCleanup(builder.doCleanups)
        self.root, self.column = builder.root, column
        self.old = sorted(key for key in growth_check.SITE if key[0] <= column)
        steps = ("minecraft:initialize_light", "minecraft:carvers", "minecraft:biomes")
        first = {key: control.FULL if key[0] <= column else steps[key[0] - column - 1]
                 for key in growth_check.SITE if key[0] <= column + len(steps)}
        self.statuses = {key: first.get(key, "missing") for key in sorted(growth_check.SITE)}
        for part in (1, 2, 3, 4):
            self.write_log(part)
        site = dict.fromkeys(growth_check.SITE, control.FULL)
        builder.world("copies/1", first, 1, {pos: kind for pos, kind in grown.items() if pos[0] // 16 <= column})
        for played, (name, blocks) in enumerate((("grown", grown), ("whole", whole), ("staged", staged)), 2):
            builder.world(f"saves/zct-{name}", site, played, blocks)

    def write_log(self, part, changes=None, border=None, leave_out=0):
        """changes maps a ticket and a chunk near it to another state."""
        site = sorted(growth_check.SITE)
        text = [log(part, len(self.old) if part in (1, 4) else 81), f"AF_ZCT_GROWTH order part={part} serial=true",
                f"AF_ZCT_GROWTH border part={part} x={border or self.column}"]
        if part == 4:
            text += ["AF_ZCT_GROWTH ready part=4 chunks=81", "AF_ZCT_GROWTH boundary part=4 statuses=" + " ".join(
                f"{x},{z}={status}" for (x, z), status in self.statuses.items())]
        for x, z in {1: self.old, 2: site, 3: site, 4: self.old + site}[part][leave_out:]:
            reach = 1 if part == 2 and x <= self.column else 2
            text.append(f"AF_ZCT_GROWTH trace part={part} ticket={x},{z} chunks=" + ";".join(
                ",".join((str(a), str(b), *(changes or {}).get(((x, z), (a, b)), STATE)))
                for a in range(x - reach, x + reach + 1) for b in range(z - reach, z + reach + 1)))
        (self.root / f"logs/part{part}.log").write_text("\n".join(text), encoding="utf8")

    def assert_result(self, expected, *texts):
        with redirect_stdout(StringIO()) as out:
            found = growth_seam.main(["judge", str(self.root), "--border", str(self.column), "--exits", "0", "0", "0", "0",
                                      "--list", str(self.root / "blocks.tsv"), "--core", str(self.root / "core.tsv")])
        self.assertEqual(expected, found, out.getvalue())
        for text in (*texts, "there is no waiver"):
            self.assertIn(text, out.getvalue())
        self.assertEqual((200, 36, 45), (growth_check.BORDER, len(growth_check.OLD), len(growth_check.NEW)))
        return out.getvalue()

    def places(self, name):
        return [tuple(map(int, line.split("\t")[:3]))
                for line in (self.root / name).read_text(encoding="utf8").splitlines()[1:]]

    def test_equal_site_and_trace_pass_for_both_borders(self):
        for column in growth_seam.BORDERS:
            with self.subTest(column):
                same = {INSIDE: COAL, CORNER: control.SENSOR}
                self.build(same, same, same, column)
                self.assert_result(0, "THE WHOLE SITE IS EQUAL", "COLUMN 205, finished after the pause: 0 places")

    def test_seam_that_only_moved_is_no_pass(self):
        self.build({}, {}, {MOVED: COAL})
        out = self.assert_result(3, "THE SEAM ONLY MOVED", "COLUMN 203, finished after the pause: 0 places",
                                 "COLUMN 204, finished after the pause: 1 places, 0 in the inner 25 chunks, 1 outside them")
        self.assertNotIn("differences in the checks of the inner 25 chunks", out)
        self.assertEqual(([MOVED], []), (self.places("blocks.tsv"), self.places("core.tsv")))
        self.assertIn(f"{growth_order.OPEN}\tminecraft:stone\tminecraft:stone\t{COAL}\tminecraft:stone\tminecraft:biomes",
                      (self.root / "blocks.tsv").read_text(encoding="utf8"))

    def test_outer_corner_and_inner_places_are_counted_apart(self):
        self.build({}, {CORNER: control.SENSOR}, {INSIDE: COAL, CORNER: control.SENSOR}, 200)
        out = self.assert_result(3, "2 blocks in the 81 chunks, 1 in the inner 25 and 1 outside them", "{0: 0, 1: 0, 2: 1, 3: 0, 4: 1}",
                                 "1 block entities in the 81 chunks, whole against staged")
        self.assertNotIn("THE SEAM ONLY MOVED", out)
        self.assertEqual(([INSIDE, CORNER], [INSIDE]), (self.places("blocks.tsv"), self.places("core.tsv")))

    def test_trace_names_the_first_ticket_and_sees_unfinished_chunks_outside(self):
        self.build({}, {}, {})
        other = ("minecraft:initialize_light", "ff", *STATE[2:])
        self.write_log(2, {((204, -125), (206, -124)): other, ((205, -124), (206, -124)): other})
        self.assert_result(3, "blocks: 1 chunks differ. First after ticket (204, -125): (206, -124) b1 and ff. All: [(206, -124)]",
                           "REMAINS trace, staged against grown: 1 chunks, 1 of them outside the site")

    def test_hidden_state_is_shown_but_only_its_effect_counts(self):
        self.build({}, {}, {})
        self.write_log(2, {((202, -126), (203, -124)): (*STATE[:4], "ee", "ff")})
        self.assert_result(0, "height maps: 1 chunks differ, hidden state, not counted. First after ticket (202, -126)",
                           "order of references: 1 chunks differ, hidden state, not counted")

    def test_change_by_saving_and_loading_is_found(self):
        self.build({}, {}, {})
        self.write_log(2, {((201, -126), (202, -126)): ("minecraft:initialize_light", "ff", *STATE[2:])})
        self.assert_result(3, "REMAINS trace, last state before the restart against the first after it: 1 chunks, 0 of them")

    def test_incomplete_trace_and_wrong_border_are_no_answer(self):
        self.build({}, {}, {})
        self.write_log(3, leave_out=1)
        self.assert_result(2, "INCOMPLETE Process 3: the trace does not have every ticket once in the fixed order")
        self.write_log(3, {((203, -120), (205, -120)): ("missing",)})
        self.assert_result(2, "INCOMPLETE Process 3: the trace of ticket (203, -120) lacks chunks")
        self.write_log(3, border=200)
        self.assert_result(1, "FAIL Process 3: the log does not show border 201 once")

    def test_strict_check_keeps_its_rules_with_the_other_border(self):
        worlds = strict_worlds.GrowthCheckTest()
        worlds.setUp()
        self.addCleanup(worlds.doCleanups)
        worlds.first.update({(x, z): status for z in range(-126, -117) for x, status in (
            (201, control.FULL), (202, "minecraft:initialize_light"), (203, "minecraft:carvers"), (204, "minecraft:biomes"))})
        (worlds.root / "logs/part1.log").write_text(log(1, 45), encoding="utf8")

        def run(column):
            with redirect_stdout(StringIO()) as out:
                return growth_seam.main(["strict", str(worlds.root), "--border", column, "--exits", "0", "0", "0"]), out.getvalue()

        worlds.worlds()
        self.assertEqual(0, run("201")[0], run("201")[1])
        self.assertEqual(1, run("200")[0])
        for path in sorted(worlds.root.rglob("*"), reverse=True):  # The same run, now with a changed block in column 201.
            if path.is_file() and "logs" not in path.parts:
                path.unlink()
            elif path.is_dir() and path.name != "logs":
                path.rmdir()
        worlds.worlds(grown={"blocks": {((201, -126), 4): "minecraft:water"}})
        code, out = run("201")
        self.assertEqual(1, code, out)
        self.assertIn("FAIL 4096 blocks changed in old chunks", out)


class GrowthSeamFilesTest(unittest.TestCase):
    def test_derived_fixture_adds_only_the_border_and_the_trace(self):
        frozen = (REPO / growth_order.FROZEN).read_text(encoding="utf8")
        serial, derived = growth_order.derive(frozen), growth_seam.derive(frozen)
        lost = set(serial.splitlines()) - set(derived.splitlines())
        self.assertEqual(["    private static final int BORDER = 200;"], sorted(lost))
        for text in ("SEED = 3770L;", "HOLD_TICKS = 40;", "RADIUS = 4;", "chunks.addRegionTicket(TICKET, pos, 0, pos);",
                     "chunks.removeRegionTicket(TICKET, pos, 0, pos);"):
            self.assertEqual((1, 1), (serial.count(text), derived.count(text)), text)
        self.assertEqual(derived.count("{"), derived.count("}"))
        trace = derived[derived.index("private static void trace("):derived.index("/** Requests nothing. The complete west")]
        for word in ("Ticket(", "getHeight(", "setBlock", "ChunkStatus.EMPTY, true"):
            self.assertNotIn(word, trace)
        with self.assertRaises(ValueError):
            growth_seam.derive(serial)

    def test_run_keeps_the_strict_verdict_and_the_settings(self):
        script, setup, original = ((REPO / f"tools/{name}").read_text(encoding="utf8") for name in (
            "alpha3-growth-seam.sh", "alpha3-growth-seam.init.gradle", "alpha3-growth.init.gradle"))
        order = [script.index(text) for text in (
            "!= github-hosted", "growth_seam.py prepare", "--download --zct-only", "gradlew", "growth_seam.py strict",
            "growth_seam.py judge", 'if [[ $strict != 0 ]]; then exit "$strict"; fi\nexit "$result"')]
        self.assertEqual(sorted(order), order)
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")] for text in (setup, original)]
        self.assertEqual(*options)
        self.assertIn("Duration.ofMinutes(15)", setup)


if __name__ == "__main__":
    unittest.main()
