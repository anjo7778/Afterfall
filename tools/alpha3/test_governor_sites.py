"""Checks for the governor's site report: safe choices, clear reasons and no repeated requests."""
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import unittest
from unittest.mock import patch

import district_plan as dp
import governor_sites as gs
import settlement_plan as sp

FOLDER = Path(__file__).with_name("blueprints")
CLINIC = {"id": "clinic", "blueprint": "afterfall:clinic"}


def read(name):
    return json.loads((FOLDER / "districts" / f"{name}.json").read_text(encoding="utf8"))


def given(needs=(CLINIC,), hazards=(), declined=(), asked=(), home="afterfall:none"):
    """Needs get revision 1 and priority 1 unless stated. Earlier reports can be passed on as asked."""
    return {"district": "any", "needs": [{"revision": 1, "priority": 1, **need} for need in needs],
            "hazards": [{"id": name, "area": list(area)} for name, area in hazards],
            "declined": [{"home": home, "need": need, "area": list(area)} for need, area in declined],
            "asked": [{key: report[key] for key in ("home", "need", "notice")} for report in asked]}


def clinic(name, priority=1, **more):
    return {**CLINIC, "id": name, "priority": priority, **more}


def player(do, name):
    return {"do": do, "id": name, "by": "player"}


def install(name, *box):
    return {"do": "install", "id": name, "in": None, "kind": "machine", "box": list(box), "by": "player"}


def own(name, link, area, opened=True):
    steps = [{"do": "propose", "id": name, "link": link, "area": list(area), "by": "player"}, player("approve", name)]
    return steps + ([player("open", name)] if opened else [])


def reload(value):
    """Save and load again."""
    return json.loads(json.dumps(value))


def move(area, x, z):
    return [area[0] + x, area[1] + z, area[2] + x, area[3] + z]


SOUTH, EAST, NORTH, WEST =(("south", (0, 56, 89, 89)), ("east", (56, 0, 89, 50)),
                            ("north", (0, 0, 50, 27)), ("west", (0, 28, 27, 50)))
# Leaves one lot of 20 by 16 blocks along the road, enough for one clinic but not for two.
ONE_LOT = (EAST, NORTH, WEST, ("left", (0, 56, 59, 89)), ("right", (80, 56, 89, 89)), ("below", (60, 72, 79, 89)))


class GovernorTests(unittest.TestCase):
    def setUp(self):
        self.full, self.open = read("full_citadel"), read("open_fortress")

    def state(self, district, *actions):
        state, found = dp.replay(district, actions)
        self.assertFalse([text for level, text in found if level == "BLOCK"], found)
        return state

    def study(self, district, state, **more):
        before = deepcopy((district, state))
        reports = gs.study(district, state, given(**{"home": district["id"], **more}))
        self.assertEqual(before, (district, state))  # The report never changes the district.
        return reports

    def one(self, district, state, **more):
        return self.study(district, state, **more)[0]

    def accept(self, district, state, option):
        """Let the player accept an option, and check that nothing is refused."""
        steps = list(option["send"])
        if steps:
            steps += [player("approve", steps[0]["id"]), player("open", steps[0]["id"])]
        state, found = dp.replay(district, [*steps, option["then"]], state)
        self.assertFalse([text for level, text in found if level == "BLOCK"], found)
        return state

    def test_examples(self):
        out = StringIO()
        with redirect_stdout(out):
            self.assertEqual(0, gs.main([]), out.getvalue())
        self.assertIn("options: best option for second_clinic: propose_annex", out.getvalue())
        self.assertIn("no_viable_lot: no viable lot for clinic", out.getvalue())
        self.assertIn("unsafe area burning_south", out.getvalue())

    def test_order_of_options(self):
        """Free space comes first, then a reserve, then land beside the district, then an annex."""
        empty = self.one(self.open, self.state(self.open))
        self.assertEqual(("options", "place"), (empty["result"], empty["options"][0]["kind"]))
        self.assertEqual([], empty["options"][0]["send"])
        small = deepcopy(self.open)
        small["home"] = [40, 70, 49, 80]
        reserve = self.one(small, self.state(small, *own("spare", "beside", (50, 60, 80, 80), opened=False)))
        self.assertEqual("open_reserve", reserve["options"][0]["kind"])
        self.assertEqual([], reserve["options"][0]["send"])  # Only the player can open it.
        beside = self.one(small, self.state(small))
        self.assertEqual("propose_beside", beside["options"][0]["kind"])
        self.assertIn("plot home: too small for 13 by 11 blocks", beside["rejected"])
        annex = self.one(self.full, self.state(self.full))
        self.assertEqual("propose_annex", annex["options"][0]["kind"])
        self.assertIn("existing structure north_block", " ".join(annex["rejected"]))

    def test_options_hold_up(self):
        """Whatever is offered passes the district rules, without warnings and clear of everything standing."""
        for district in (self.full, self.open, read("boxed_in_castle")):
            state = self.state(district)
            option = self.one(district, state)["options"][0]
            self.assertEqual([], option["warnings"])
            after = self.accept(district, state, option)
            body = dp.flat(sp.body_of(after["settlement"], dp.catalog_of(district)[0], "clinic"))
            self.assertFalse([part for part in district["existing"] if dp.overlap(body, dp.flat(part["box"]))])
            for action in option["send"]:
                self.assertEqual(("propose", "governor"), (action["do"], action["by"]))

    def test_unsafe_land_is_refused(self):
        state = self.state(self.full)
        for hazards in ((SOUTH,), (SOUTH, EAST), (SOUTH, EAST, NORTH)):
            report = self.one(self.full, state, hazards=hazards)
            self.assertEqual("options", report["result"])
            area = report["options"][0]["send"][0]["area"]
            self.assertFalse([name for name, unsafe in hazards if dp.overlap(area, unsafe)])
        report = self.one(self.full, state, hazards=(SOUTH, EAST, NORTH, WEST))
        self.assertEqual(("no_viable_lot", []), (report["result"], report["options"]))
        for name in ("south", "east", "north", "west"):
            self.assertIn(f"unsafe area {name}", " ".join(report["rejected"]))
        # An unsafe spot on an open plot is avoided as well.
        whole = self.one(self.open, self.state(self.open), hazards=[("fire", (40, 40, 80, 80))])
        self.assertIn("plot home: no free spot because of unsafe area fire", whole["rejected"])

    def test_blocked_routes(self):
        only_south = (EAST, NORTH, WEST, ("near", (30, 56, 75, 89)))
        reachable = self.one(self.full, self.state(self.full), hazards=only_south)
        self.assertEqual("propose_annex", reachable["options"][0]["kind"])
        # Machines of the player block both directions of the road.
        blocked = self.state(self.full, install("pump", 30, 0, 53, 30, 0, 53), install("mast", 70, 0, 53, 70, 0, 53))
        report = self.one(self.full, blocked, hazards=only_south)
        self.assertEqual("no_viable_lot", report["result"])
        self.assertIn("propose_annex: the land along the road cannot be reached from the district", report["rejected"])
        # Danger on the road counts as well, although the district rules know nothing about it.
        report = self.one(self.full, self.state(self.full), hazards=(
            *only_south, ("fire_west", (30, 51, 31, 55)), ("fire_east", (70, 51, 71, 55))))
        self.assertEqual("no_viable_lot", report["result"])
        # An open annex behind a blocked road is not offered.
        annex = own("annex", "road", (76, 56, 89, 75))
        state = self.state(self.full, *annex, install("mast", 70, 0, 53, 70, 0, 53))
        self.assertIn("plot annex: the road is blocked", self.one(self.full, state, hazards=only_south)["rejected"])

    def test_same_request_is_not_repeated(self):
        state = self.state(self.full)
        first = self.one(self.full, state)
        sent, _ = dp.replay(self.full, first["options"][0]["send"], state)
        self.assertEqual("waiting", self.one(self.full, sent)["result"])
        self.assertEqual([], self.one(self.full, sent)["options"])
        # Another pending proposal with enough room is used instead of asking for more land, but only once.
        other = self.state(self.full, own("market", "road", (60, 56, 80, 75))[0])
        reports = self.study(self.full, other, needs=[CLINIC, {**CLINIC, "id": "second"}])
        self.assertEqual("waiting", reports[0]["result"])
        self.assertIn("proposal market", reports[0]["summary"])
        self.assertEqual("options", reports[1]["result"])
        area = reports[1]["options"][0]["send"][0]["area"]
        self.assertFalse(dp.overlap(area, (60, 56, 80, 75)) or dp.touch(area, (60, 56, 80, 75)))
        # Once built, the need is met.
        built = self.accept(self.full, state, first["options"][0])
        self.assertEqual("planned", self.one(self.full, built)["result"])
        repeated = self.study(self.full, state, needs=[CLINIC, CLINIC])
        self.assertEqual(["options", "duplicate"], [report["result"] for report in repeated])

    def changed_catalog(self, **change):
        """Replace the clinic blueprint everywhere, as a later version of the files would."""
        real = dp.catalog_of

        def catalog_of(district):
            catalog, sites = real(district)
            return {**catalog, CLINIC["blueprint"]: {**catalog[CLINIC["blueprint"]], **change}}, sites

        return patch.object(dp, "catalog_of", catalog_of)

    def test_notification_is_separate_from_the_answer(self):
        state, walls = self.state(self.full), (SOUTH, EAST, NORTH, WEST)
        for hazards in (walls, ()):
            first = self.one(self.full, state, hazards=hazards)
            again = self.one(self.full, state, hazards=hazards, asked=[first])
            self.assertEqual((True, False), (first["notify"], again["notify"]))
            self.assertEqual({**first, "notify": False}, again)  # The full answer is still there.
        # A different answer is a new notice. A change elsewhere with the same answer is not.
        self.assertTrue(self.one(self.full, state, hazards=walls, asked=[first])["notify"])
        elsewhere = self.state(self.full, install("pump", 45, 0, 45, 45, 0, 45))
        self.assertFalse(self.one(self.full, elsewhere, asked=[first])["notify"])
        # A notice counts only for the same need of the same district.
        self.assertTrue(self.one(self.full, state, asked=[{**first, "home": "afterfall:other"}])["notify"])
        self.assertTrue(self.one(self.full, state, needs=[clinic("other")], asked=[first])["notify"])

    def test_two_requests_for_one_lot(self):
        """Phase 4 review: a need that was already asked must keep its claim on the land."""
        state, needs = self.state(self.full), [clinic("clinic_a", 1), clinic("clinic_b", 2)]
        first = self.study(self.full, state, needs=needs, hazards=ONE_LOT)
        self.assertEqual(["options", "no_viable_lot"], [report["result"] for report in first])
        self.assertIn("land suggested for clinic_a", " ".join(first[1]["rejected"]))
        for asked, notify in ((first[:1], [False, True]), (first[1:], [True, False]), (first, [False, False])):
            again = self.study(self.full, state, needs=needs, hazards=ONE_LOT, asked=asked)
            self.assertEqual(notify, [report["notify"] for report in again])
            self.assertEqual([{**report, "notify": None} for report in first], [{**report, "notify": None} for report in again])

    def test_priorities_decide(self):
        state = self.state(self.full)
        low, high = [clinic("clinic_a", 1), clinic("clinic_b", 2)], [clinic("clinic_a", 2), clinic("clinic_b", 1)]
        results = lambda needs, **more: {report["need"]: report["result"]
                                         for report in self.study(self.full, state, needs=needs, hazards=ONE_LOT, **more)}
        self.assertEqual({"clinic_a": "options", "clinic_b": "no_viable_lot"}, results(low))
        self.assertEqual({"clinic_a": "no_viable_lot", "clinic_b": "options"}, results(high))
        # The order in the file does not matter, and earlier notices do not freeze the old order.
        before = self.study(self.full, state, needs=low, hazards=ONE_LOT)
        self.assertEqual(before, self.study(self.full, state, needs=low[::-1], hazards=ONE_LOT))
        after = self.study(self.full, state, needs=high, hazards=ONE_LOT, asked=before)
        self.assertEqual([("clinic_b", "options", True), ("clinic_a", "no_viable_lot", True)],
                         [(report["need"], report["result"], report["notify"]) for report in after])
        tie = [clinic("clinic_b"), clinic("clinic_a")]
        self.assertEqual("options", results(tie)["clinic_a"])

    def test_changed_blueprint(self):
        state = self.state(self.full)
        first = self.one(self.full, state, hazards=ONE_LOT)
        # The same need asks for another building.
        other = self.one(self.full, state, needs=[{**CLINIC, "blueprint": "afterfall:gatehouse"}], hazards=ONE_LOT, asked=[first])
        self.assertTrue(other["notify"])
        self.assertEqual("afterfall:gatehouse", other["options"][0]["then"]["blueprint"])
        # A new revision is too large for the lot. The old revision is no longer available.
        larger = [clinic("clinic", revision=2)]
        with self.changed_catalog(revision=2, size=[25, 7, 11]):
            report = self.one(self.full, state, needs=larger, hazards=ONE_LOT, asked=[first])
            self.assertEqual(("no_viable_lot", True), (report["result"], report["notify"]))
            report = self.one(self.full, state, hazards=ONE_LOT, asked=[first])
            self.assertEqual("invalid", report["result"])
            self.assertIn("has revision 2, not 1", report["summary"])
            # A waiting proposal made for the smaller building no longer answers the need.
            sent, _ = dp.replay(self.full, first["options"][0]["send"], state)
            report = self.one(self.full, sent, needs=larger)
            self.assertEqual("options", report["result"])
            self.assertIn("proposal clinic_plot: too small", " ".join(report["rejected"]))
            self.assertEqual("clinic_plot_2", report["options"][0]["send"][0]["id"])
        # Content changed without a new revision: the place is the same, but the player has not seen this building.
        with self.changed_catalog(category="quarantine"):
            report = self.one(self.full, state, hazards=ONE_LOT, asked=[first])
            self.assertEqual((first["options"], True), (report["options"], report["notify"]))
        # A standing building is not silently replaced, and its old revision must stay readable.
        built = self.accept(self.full, state, first["options"][0])
        report = self.one(self.full, built, needs=[{**CLINIC, "blueprint": "afterfall:gatehouse"}])
        self.assertEqual("changed", report["result"])
        with self.changed_catalog(revision=2), self.assertRaisesRegex(ValueError, "unknown afterfall:clinic revision 1"):
            self.one(self.full, built, needs=larger)
        unclear = self.study(self.full, state, needs=[CLINIC, {**CLINIC, "blueprint": "afterfall:gatehouse"}])
        self.assertEqual(["invalid"], [report["result"] for report in unclear])

    def test_pending_annex_is_not_spoiled(self):
        small = deepcopy(self.open)
        small["home"] = [40, 70, 49, 80]
        market = own("market", "road", (63, 72, 66, 80))[0]
        state = self.state(small, market)
        # Control: a plot between the home and the pending annex would make that annex impossible to approve.
        between, _ = dp.replay(small, own("between", "beside", (50, 60, 62, 80)), state)
        _, found = dp.apply(small, between, player("approve", "market"))
        self.assertIn("not a separate annex", found[0][1])
        # Without the pending annex that is the place the report picks.
        free = self.one(small, self.state(small))["options"][0]["send"][0]
        self.assertTrue(dp.overlap(free["area"], (50, 60, 66, 80)))
        for needs in ([CLINIC], [{**CLINIC, "blueprint": "afterfall:gatehouse"}], [clinic("clinic_a"), clinic("clinic_b")]):
            for report in self.study(small, state, needs=needs):
                self.assertEqual("options", report["result"])
                for option in report["options"]:  # Alternatives as well as the best option.
                    after = self.accept(small, state, option)
                    _, found = dp.replay(small, [player("approve", "market"), player("open", "market")], after)
                    self.assertFalse([text for level, text in found if level == "BLOCK"], found)
                    body = dp.flat(sp.body_of(after["settlement"], dp.catalog_of(small)[0], report["need"]))
                    lots = [body, *(action["area"] for action in option["send"])]
                    self.assertFalse([lot for lot in lots for road in small["roads"] if dp.overlap(lot, dp.flat(road["box"]))])

    def test_alternatives_leave_other_needs_alone(self):
        roomy = deepcopy(self.full)
        roomy["home"], roomy["existing"][1]["box"] = [34, 40, 50, 50], [28, -3, 40, 33, 20, 50]
        state, gate = self.state(roomy), {"id": "gate", "blueprint": "afterfall:gatehouse"}
        alone = self.one(roomy, state, needs=[gate], hazards=ONE_LOT)
        self.assertEqual(["place", "propose_annex"], [option["kind"] for option in alone["options"]])
        gate_report, clinic_report = self.study(roomy, state, needs=[gate, clinic("clinic", 2)], hazards=ONE_LOT)
        self.assertEqual("propose_annex", clinic_report["options"][0]["kind"])
        self.assertTrue(dp.overlap(alone["options"][1]["send"][0]["area"], clinic_report["options"][0]["send"][0]["area"]))
        self.assertEqual(["place"], [option["kind"] for option in gate_report["options"]])
        self.assertIn("alternative propose_annex: kept for clinic", gate_report["rejected"])

    def test_land_requested_by_one_need_is_kept_for_it(self):
        state, needs = self.state(self.full), [clinic("clinic_a", 1), clinic("clinic_b", 2)]
        lot = self.one(self.full, state, needs=needs[1:], hazards=ONE_LOT)["options"][0]["send"][0]
        pending = self.state(self.full, lot)
        urgent, owner = self.study(self.full, pending, needs=needs, hazards=ONE_LOT)
        self.assertEqual(("no_viable_lot", "waiting"), (urgent["result"], owner["result"]))
        reserve, _ = dp.replay(self.full, [player("approve", lot["id"])], pending)
        urgent, owner = self.study(self.full, reserve, needs=needs, hazards=ONE_LOT)
        self.assertIn("plot clinic_b_plot: kept for clinic_b", urgent["rejected"])
        self.assertEqual("open_reserve", owner["options"][0]["kind"])

    def test_refusals_belong_to_one_home_and_need(self):
        state, everywhere = self.state(self.full), [("clinic", (0, 0, 89, 89))]
        self.assertEqual("no_viable_lot", self.one(self.full, state, declined=everywhere)["result"])
        self.assertEqual("options", self.one(self.full, state, declined=everywhere, home="afterfall:other")["result"])
        self.assertEqual("options", self.one(self.full, state, declined=[("school", (0, 0, 89, 89))])["result"])
        # A refusal survives a changed building, a new priority and an earlier notice.
        first = self.one(self.full, state)
        for need in ({**CLINIC, "blueprint": "afterfall:gatehouse"}, clinic("clinic", 5)):
            report = self.one(self.full, state, needs=[need], declined=everywhere, asked=[first])
            self.assertEqual("no_viable_lot", report["result"])
        # It also holds for land the district already owns.
        report = self.one(self.open, self.state(self.open), declined=[("clinic", (40, 40, 80, 80))])
        self.assertIn("plot home: no free spot because of land the player declined (1)", report["rejected"])

    def test_declined_land_is_not_offered_again(self):
        state, declined = self.state(self.full), []
        for _ in range(3):
            option = self.one(self.full, state, declined=declined)["options"][0]
            area = option["send"][0]["area"]
            self.assertFalse([old for _, old in declined if dp.overlap(area, old)])
            declined.append(("clinic", area))
        # Another need may still use that land.
        other = self.one(self.full, state, needs=[{**CLINIC, "id": "other"}], declined=declined)
        self.assertEqual(declined[0][1], other["options"][0]["send"][0]["area"])
        report = self.one(self.full, state, declined=[("clinic", (0, 0, 89, 89))])
        self.assertEqual("no_viable_lot", report["result"])
        self.assertIn("land the player declined (1)", " ".join(report["rejected"]))

    def test_outdated_proposal_is_reported(self):
        first = self.one(self.full, self.state(self.full))["options"][0]["send"][0]
        # The land of the waiting proposal becomes unsafe, so waiting for it makes no sense.
        state = self.state(self.full, first)
        report = self.one(self.full, state, hazards=[("fire", first["area"])])
        self.assertEqual("options", report["result"])
        self.assertIn(f"proposal {first['id']}: cannot be approved now", " ".join(report["rejected"]))
        self.assertEqual("clinic_plot_2", report["options"][0]["send"][0]["id"])

    def test_needs_do_not_share_land(self):
        for district in (self.full, self.open):
            needs = [{**CLINIC, "id": f"clinic_{number}"} for number in ("a", "b", "c")]
            state = self.state(district)
            reports = self.study(district, state, needs=needs)
            for report in reports:  # All of them can be accepted together.
                self.assertEqual("options", report["result"])
                state = self.accept(district, state, report["options"][0])
            self.assertEqual(3, len(state["settlement"]["entries"]))

    def test_player_machines_are_avoided(self):
        small = deepcopy(self.open)
        small["home"] = [40, 66, 56, 80]
        state = self.state(small, install("generator", 48, 0, 73, 48, 0, 73))
        report = self.one(small, state)
        self.assertIn("plot home: no free spot because of player equipment generator", report["rejected"])
        self.assertEqual("propose_beside", report["options"][0]["kind"])
        after = self.accept(small, state, report["options"][0])
        self.assertEqual(state["settlement"]["equipment"], after["settlement"]["equipment"])

    def test_unsafe_areas_with_the_same_id_all_count(self):
        """Two lots, each at the end of its own road. A second area must not replace the first one."""
        walls = (NORTH, WEST, ("east", (56, 20, 89, 50)), ("corner", (76, 0, 89, 19)), *ONE_LOT[3:])
        cuts, state = [(51, 30, 55, 31), (57, 51, 58, 55)], self.state(self.full)
        for cut in cuts:
            self.assertEqual("options", self.one(self.full, state, hazards=(*walls, ("fire", cut)))["result"])
        same = [("fire", cut) for cut in cuts]
        report = self.one(self.full, state, hazards=(*walls, *same))
        self.assertEqual("no_viable_lot", report["result"])
        # Neither the order nor an exact repeat makes a new notice.
        for hazards in ((*same[::-1], *walls), (*walls, *same, same[0])):
            self.assertEqual({**report, "notify": False}, self.one(self.full, state, hazards=hazards, asked=[report]))
        burning = [("fire", area) for _, area in (SOUTH, EAST, NORTH, WEST)]
        self.assertEqual("no_viable_lot", self.one(self.full, state, hazards=burning)["result"])

    def test_survey_changed_before_reload(self):
        """The saved state is read again, but roads or structures are no longer what they were."""
        first = self.one(self.full, self.state(self.full))["options"][0]
        state = reload(self.state(self.full, *first["send"]))
        waiting = self.one(self.full, state)
        self.assertEqual("waiting", waiting["result"])
        x0, z0, x1, z1 = first["send"][0]["area"]
        built, no_roads, on_home = (deepcopy(self.full) for _ in range(3))
        built["existing"].append({"id": "new_block", "source": "zct", "box": [x0, -3, z0, x1, 20, z1]})
        no_roads["roads"] = []
        on_home["existing"].append({"id": "new_block", "source": "zct", "box": [42, -3, 42, 45, 20, 45]})
        for district, reason in ((built, "would cover existing structure new_block"), (no_roads, "cannot be reached by road")):
            report = self.one(district, state, asked=[waiting])
            self.assertEqual(("options", True), (report["result"], report["notify"]))
            self.assertIn(f"proposal clinic_plot: cannot be approved now, clinic_plot {reason}", report["rejected"])
            self.accept(district, state, report["options"][0])
            # The answer from before the reload is refused as well, so it cannot be used by mistake.
            _, found = dp.replay(district, first["send"])
            self.assertEqual("BLOCK", found[0][0])
        with self.assertRaisesRegex(ValueError, "plot home covers existing structure new_block"):
            self.one(on_home, state)
        self.assertEqual({**waiting, "notify": False}, self.one(self.full, state, asked=[waiting]))

    def test_refusals_hold_when_the_origin_changes(self):
        """Refusals are world coordinates. Neither the map edge nor the home plot may move them."""
        state = self.state(self.full)
        lot = self.one(self.full, state)["options"][0]["send"][0]["area"]
        second = self.one(self.full, state, declined=[("clinic", lot)])["options"][0]["send"][0]["area"]
        # A larger map with another origin: everything on the old map stays refused.
        larger, whole = deepcopy(self.full), (0, 0, 89, 89)
        larger["bounds"] = [-60, -4, -60, 149, 30, 149]
        report = self.one(larger, self.state(larger), declined=[("clinic", whole)])
        self.assertEqual("options", report["result"])
        for option in report["options"]:
            self.assertFalse(dp.overlap(option["send"][0]["area"], whole))
        # Another home plot of the same district.
        moved = deepcopy(self.full)
        moved["home"] = [44, 44, 50, 50]
        report = self.one(moved, self.state(moved), declined=[("clinic", whole)])
        self.assertEqual("no_viable_lot", report["result"])
        # The same district elsewhere, also below zero, gives the same answer in the same place.
        for x, z in ((-200, -300), (1000, 7)):
            there = deepcopy(self.full)
            there["home"] = move(there["home"], x, z)
            there["bounds"] = list(gs.shift(there["bounds"], x, z))
            for part in (*there["roads"], *there["existing"]):
                part["box"] = list(gs.shift(part["box"], x, z))
            report = self.one(there, self.state(there), declined=[("clinic", move(lot, x, z))])
            self.assertEqual(move(second, x, z), report["options"][0]["send"][0]["area"])

    def test_failed_notice_is_repeated_after_reload(self):
        state, needs = self.state(self.full), [clinic("clinic_a", 1), clinic("clinic_b", 2)]
        more = {"needs": needs, "hazards": ONE_LOT}
        first = self.study(self.full, state, **more)
        # Nothing was delivered, then only the first notice, then both.
        self.assertEqual(first, self.study(self.full, reload(state), **more))
        for asked, notify in ((first[:1], [False, True]), (first, [False, False])):
            again = self.study(self.full, reload(state), asked=reload(asked), **more)
            self.assertEqual(notify, [report["notify"] for report in again])
        # The proposal was saved, but its notice failed: tell the player, and do not send a second proposal.
        sent = reload(self.state(self.full, *first[0]["options"][0]["send"]))
        report = self.study(self.full, sent, asked=first, **more)[0]
        self.assertEqual(("waiting", [], True), (report["result"], report["options"], report["notify"]))
        # The notice was saved, but the proposal was lost: no second notice, and the proposal is still in the answer.
        report = self.study(self.full, reload(state), asked=first, **more)[0]
        self.assertEqual((first[0]["options"], False), (report["options"], report["notify"]))

    def test_order_in_the_save_makes_no_new_notice(self):
        district, walls = deepcopy(self.full), (SOUTH, EAST, NORTH, WEST)
        state = self.state(district, *own("east_lot", "road", (70, 56, 74, 60), False), *own("a_lot", "road", (58, 56, 62, 60)),
                           own("park", "road", (78, 56, 82, 60))[0], own("market", "road", (20, 56, 24, 60))[0])
        everywhere = ("clinic", (0, 0, 89, 89))
        first = self.one(district, state, hazards=walls, declined=[everywhere])
        self.assertEqual("no_viable_lot", first["result"])
        other = reload(state)
        for key in ("plots", "proposals"):
            other[key] = dict(reversed(other[key].items()))
        for key in ("roads", "existing"):
            district[key].reverse()
        # A refusal for another need does not change this answer either.
        report = self.one(district, other, hazards=walls[::-1], declined=[("school", (0, 0, 9, 9)), everywhere], asked=[first])
        self.assertEqual({**first, "notify": False}, report)

    def test_invalid_input(self):
        state = self.state(self.full)
        for need, text in (({"id": "clinic", "blueprint": "afterfall:guard_room"}, "not a known building"),
                           ({"id": "clinic", "blueprint": "afterfall:castle"}, "not a known building"),
                           ({**CLINIC, "id": "home"}, "not a new valid id"), ({**CLINIC, "id": "The Clinic"}, "not a new valid id")):
            report = self.one(self.full, state, needs=[need])
            self.assertEqual("invalid", report["result"])
            self.assertIn(text, report["summary"])
        with self.assertRaisesRegex(ValueError, "invalid area"):
            gs.study(self.full, state, given(hazards=[("fire", (9, 9, 0, 0))]))
        with self.assertRaisesRegex(ValueError, "urgent"):
            gs.study(self.full, state, {**given(), "urgent": True})
        damaged = deepcopy(state)
        damaged["plots"].pop("home")
        with self.assertRaisesRegex(ValueError, "no valid home plot"):
            gs.study(self.full, damaged, given())


if __name__ == "__main__":
    unittest.main()
