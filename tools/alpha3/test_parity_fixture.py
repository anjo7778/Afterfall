"""Keep parity/one_lot.json, the golden answers for the governor in Phase 4, in step with governor_sites.py.

A case with "expect": null has an incomplete or stale survey. The server must then not ask the planner at all, and
must not show or save anything. The planner cannot check this itself.
"""
import json
from pathlib import Path
import unittest

import district_plan as dp
import governor_sites as gs
import test_governor_sites as base

FIXTURE = json.loads(Path(__file__).with_name("parity").joinpath("one_lot.json").read_text(encoding="utf8"))
DISTRICT, SHIFT = FIXTURE["district"], (-200, -300)
LOT = [-140, -244, -126, -232]


def usable(case):
    return case["survey"] == {"complete": True, "current": True}


def keys(value):
    """Yield every field name in the fixture."""
    if isinstance(value, dict):
        yield from value
        value = value.values()
    if not isinstance(value, (str, int, type(None))):
        for item in value:
            yield from keys(item)


class ParityTests(unittest.TestCase):
    def study(self, case, asked=(), **more):
        state, found = dp.replay(DISTRICT, case["saved"])
        self.assertEqual([], [text for level, text in found if level == "BLOCK"])
        hazards = [item for name in case["hazards"] for item in FIXTURE["hazards"][name]]
        asked = [{key: report[key] for key in ("home", "need", "notice")} for report in asked]
        return gs.study(DISTRICT, state, {"district": "negative_citadel", "needs": case["needs"], "hazards": hazards,
                                          "declined": case["declined"], "asked": asked, **more})

    def test_fixture_is_the_shifted_example(self):
        """The map is full_citadel with the hazards of ONE_LOT, moved to negative coordinates."""
        old = base.read("full_citadel")
        self.assertEqual(base.move(old["home"], *SHIFT), DISTRICT["home"])
        self.assertEqual(list(gs.shift(old["bounds"], *SHIFT)), DISTRICT["bounds"])
        for kind in ("roads", "existing"):
            self.assertEqual([{**part, "box": list(gs.shift(part["box"], *SHIFT))} for part in old[kind]], DISTRICT[kind])
        self.assertEqual([{"id": name, "area": base.move(area, *SHIFT)} for name, area in base.ONE_LOT],
                         FIXTURE["hazards"]["one_lot"])

    def test_planner_gives_the_golden_answers(self):
        for case in FIXTURE["cases"]:
            if not usable(case):
                continue
            with self.subTest(case["name"]):
                reports = self.study(case)
                answer = [{key: report[key] for key in ("need", "result", "options")} for report in reports]
                self.assertEqual(case["expect"], json.loads(json.dumps(answer)))
                again = self.study(case, asked=reports)
                self.assertEqual([{**report, "notify": False} for report in reports], again)

    def test_unusable_surveys_have_no_answer(self):
        withheld = [case for case in FIXTURE["cases"] if not usable(case)]
        self.assertEqual([case for case in FIXTURE["cases"] if case["expect"] is None], withheld)
        self.assertEqual([(False, True), (True, False)],
                         [(case["survey"]["complete"], case["survey"]["current"]) for case in withheld])
        for case in withheld:  # Asked anyway, the planner would offer the lot. So the server has to hold back.
            with self.subTest(case["name"]):
                self.assertEqual(LOT, self.study(case)[0]["options"][0]["send"][0]["area"])

    def test_sequence_belongs_to_the_server(self):
        case = FIXTURE["cases"][0]
        self.assertNotIn("sequence", set(keys(FIXTURE)) | set(keys(self.study(case))))
        with self.assertRaisesRegex(ValueError, "sequence"):
            self.study(case, sequence=1)


if __name__ == "__main__":
    unittest.main()
