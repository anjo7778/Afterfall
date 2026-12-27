"""Counterexamples: what the site report cannot know about its survey, so the server has to enforce it.

These tests pin down current behavior. A failure here means that the split of duties in docs/ALPHA3_HANDOFF.md changed.
"""
from copy import deepcopy
import unittest

import district_plan as dp
import governor_sites as gs
import test_governor_sites as base

ROAD = (57, 51, 58, 55)  # The whole width of the only road to the lot in ONE_LOT.


class SurveyContractTests(unittest.TestCase):
    def setUp(self):
        self.district = base.read("full_citadel")
        self.state = dp.new_state(self.district)

    def one(self, hazards=base.ONE_LOT, state=None, district=None, **more):
        district = district or self.district
        return gs.study(district, state or self.state, base.given(hazards=hazards, home=district["id"], **more))[0]

    def blocks(self, district, actions, state=None):
        return [text for level, text in dp.replay(district, actions, state)[1] if level == "BLOCK"]

    def test_unobserved_road_looks_safe(self):
        """The road burns, but its chunks were not loaded. The input is the same as for a road seen to be safe."""
        self.assertEqual("no_viable_lot", self.one((*base.ONE_LOT, ("fire", ROAD)))["result"])
        unseen = self.one()
        self.assertEqual(("options", "propose_annex"), (unseen["result"], unseen["options"][0]["kind"]))
        # The format has no place to say what was observed, or when.
        with self.assertRaisesRegex(ValueError, "observed"):
            gs.study(self.district, self.state, {**base.given(), "observed": []})

    def test_unobserved_building_looks_like_free_land(self):
        partial = deepcopy(self.district)
        north = partial["existing"].pop(0)
        option = self.one((), district=partial)["options"][0]
        self.assertTrue(dp.overlap(option["send"][0]["area"], dp.flat(north["box"])))
        # The complete survey refuses the same request.
        self.assertIn("would cover existing structure north_block", self.blocks(self.district, option["send"])[0])

    def test_unobserved_is_not_the_same_as_unsafe(self):
        """Listing unseen land as unsafe never authorizes it, but it gives wrong answers about waiting proposals."""
        self.assertEqual("no_viable_lot", self.one((*base.ONE_LOT, ("unseen", ROAD)))["result"])
        two_lots = (base.NORTH, base.WEST, ("east", (56, 20, 89, 50)), ("corner", (76, 0, 89, 19)), *base.ONE_LOT[3:])
        for walls, result in ((base.ONE_LOT, "no_viable_lot"), (two_lots, "options")):
            sent, _ = dp.replay(self.district, self.one(walls)["options"][0]["send"], self.state)
            waiting = self.one(walls, sent)
            self.assertEqual("waiting", waiting["result"])
            unseen = ("unseen", sent["proposals"]["clinic_plot"]["area"])
            report = self.one((*walls, unseen), sent, asked=[waiting])
            self.assertEqual((result, True), (report["result"], report["notify"]))  # A false alarm for the player.
        self.assertEqual("clinic_plot_2", report["options"][0]["send"][0]["id"])  # And a second request.

    def test_old_answer_passes_the_district_rules(self):
        """The road catches fire after the report. Approval and placement know nothing about hazards."""
        option = self.one()["options"][0]
        steps = [*option["send"], base.player("approve", "clinic_plot"), base.player("open", "clinic_plot"), option["then"]]
        self.assertEqual("no_viable_lot", self.one((*base.ONE_LOT, ("fire", ROAD)))["result"])
        self.assertEqual([], self.blocks(self.district, steps))

    def test_refusals_need_the_district_id(self):
        """The game saves refusals by home UUID, dimension and layout frame. The report knows only the district id."""
        lot = self.one()["options"][0]["send"][0]["area"]
        given = base.given(hazards=base.ONE_LOT, declined=[("clinic", lot)], home=self.district["id"])
        self.assertEqual("no_viable_lot", gs.study(self.district, self.state, given)[0]["result"])
        # An untranslated home is taken for another district, so the refused land is offered again without an error.
        given["declined"][0]["home"] = "00000000-0000-0000-0000-000000000001"
        self.assertEqual(lot, gs.study(self.district, self.state, given)[0]["options"][0]["send"][0]["area"])
        given["declined"][0]["dimension"] = "minecraft:overworld"
        with self.assertRaisesRegex(ValueError, "dimension"):
            gs.study(self.district, self.state, given)


if __name__ == "__main__":
    unittest.main()
