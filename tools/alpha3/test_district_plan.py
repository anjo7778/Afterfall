"""Checks for district expansion: approval, reserves, annexes, roads, and protection of what already stands."""
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import unittest

import blueprint_check as bc
import district_plan as dp
import settlement_plan as sp

FOLDER = Path(__file__).with_name("blueprints") / "districts"


def read(name):
    return json.loads((FOLDER / f"{name}.json").read_text(encoding="utf8"))


def propose(name, link, *area, by="planner"):
    return {"do": "propose", "id": name, "link": link, "area": list(area), "by": by}


def player(do, name, by="player"):
    return {"do": do, "id": name, "by": by}


def install(name, *box):
    return {"do": "install", "id": name, "in": None, "kind": "machine", "box": list(box), "by": "player"}


def clinic(name, at, rotation=0, **paths):
    return {"do": "place", "id": name, "blueprint": "afterfall:clinic", "revision": 1, "at": list(at),
            "rotation": rotation, "paths": paths, "skip": ["ambulance_bay"]}


def own(name, link, *area):
    return [propose(name, link, *area), player("approve", name), player("open", name)]


ANNEX = ("south_annex", "road", 70, 66, 99, 95)
NORTH = ("north", "beside", 40, 20, 80, 39)


class DistrictTests(unittest.TestCase):
    def setUp(self):
        self.castle, self.fortress = read("boxed_in_castle"), read("open_fortress")

    def run_all(self, district, actions, state=None):
        state, found = dp.replay(district, actions, state)
        self.assertFalse([text for level, text in found if level == "BLOCK"], found)
        return state, " ".join(text for _, text in found)

    def refused(self, district, state, action, text):
        before = deepcopy(state)
        after, found = dp.apply(district, state, action)
        self.assertTrue(any(level == "BLOCK" and text in message for level, message in found), found)
        self.assertEqual(before, after)
        self.assertEqual(before, state)

    def test_examples(self):
        out = StringIO()
        with redirect_stdout(out):
            self.assertEqual(0, dp.main([]), out.getvalue())
        self.assertNotIn("WARN", out.getvalue())
        self.assertRegex(out.getvalue(), r"plot south_annex: road, open, \d+ blocks by road")
        self.assertIn("proposal east_annex: road, waiting for the player", out.getvalue())
        self.assertIn("plot north_reserve: beside, reserve", out.getvalue())

    def test_district_files(self):
        for change, text in ((lambda d: d.update(home=[20, 19, 60, 60]), "covers existing structure office_block"),
                             (lambda d: d.update(home=[20, 20, 61, 60]), "covers road east_road"),
                             (lambda d: d["existing"][0].update(box=[18, -3, 8, 60, 25, 20]), "office_block overlaps apartments"),
                             (lambda d: d["roads"][1].update(box=[0, 0, 61, 119, 5, 66]), "warehouse overlaps south_road"),
                             (lambda d: d.update(home=[20, 20, 60, 120]), "out of bounds"),
                             (lambda d: d.update(road_width=0), "invalid road width"),
                             (lambda d: d["existing"][0].update(source="unknown"), "unknown source")):
            district = deepcopy(self.castle)
            change(district)
            with self.subTest(text=text):
                self.assertIn(text, " ".join(dp.check_district(district)))
        self.assertEqual([], dp.check_district(self.castle) + dp.check_district(self.fortress))

    def test_only_the_player_approves(self):
        state, _ = self.run_all(self.fortress, [propose(*NORTH)])
        self.assertEqual({"home"}, set(state["plots"]))  # A proposal alone changes nothing on the ground.
        self.refused(self.fortress, state, clinic("clinic", (45, 0, 22)), "outside the district")
        for by in ("planner", "npc", "", None):
            self.refused(self.fortress, state, player("approve", "north", by), "only the player may approve")
        approved, _ = self.run_all(self.fortress, [player("approve", "north")], state)
        for do in ("open", "release"):
            self.refused(self.fortress, approved, player(do, "north", "planner"), f"only the player may {do}")
        rejected, _ = self.run_all(self.fortress, [player("reject", "north")], state)
        self.assertEqual(dp.new_state(self.fortress), rejected)
        self.refused(self.fortress, rejected, player("approve", "north"), "unknown id north")

    def test_reserve_is_kept_free(self):
        state, _ = self.run_all(self.fortress, [propose(*NORTH), player("approve", "north")])
        self.refused(self.fortress, state, clinic("clinic", (45, 0, 22)), "needs reserve north to be opened first")
        self.refused(self.fortress, state, clinic("clinic", (45, 0, 35)), "needs reserve north to be opened first")
        self.refused(self.fortress, state, propose("other", "beside", 60, 10, 90, 30), "would cover plot north")
        state, _ = self.run_all(self.fortress, [player("open", "north"), clinic("clinic", (45, 0, 35))], state)
        self.refused(self.fortress, state, player("open", "north"), "already open")
        self.refused(self.fortress, state, player("release", "north"), "still holds clinic")  # It crosses both plots.
        self.refused(self.fortress, state, player("release", "home"), "home plot cannot be released")
        # An attached room must stay on the plot as well.
        steps = [clinic("edge", (41, 0, 60)), *({"do": do, "id": "edge"} for do in ("start", "finish") * 2)]
        room = {"do": "add_room", "id": "storage", "blueprint": "afterfall:storage_annex", "revision": 1,
                "parent": "edge", "at": [-5, 0, 2], "rotation": 0}
        self.refused(self.fortress, self.run_all(self.fortress, steps)[0], room, "storage is outside the district")

    def test_plot_must_fit(self):
        state = dp.new_state(self.fortress)
        for action, text in ((propose("a", "beside", 40, 10, 80, 38), "does not touch"),
                             (propose("a", "beside", 81, 30, 90, 39), "does not touch"),  # Only a shared corner.
                             (propose("a", "beside", 30, 40, 39, 60), "would cover existing structure fire_station"),
                             (propose("a", "beside", 40, 81, 80, 95), "would cover road south_road"),
                             (propose("a", "beside", 40, -5, 80, 39), "out of bounds"),
                             (propose("a", "beside", 80, 20, 40, 39), "invalid link or area"),
                             (propose("a", "tunnel", 40, 20, 80, 39), "invalid link or area"),
                             (propose("a", "road", 40, 20, 80, 39), "not a separate annex"),
                             (propose("south_road", "beside", 40, 20, 80, 39), "not a new valid id")):
            with self.subTest(text=text):
                self.refused(self.fortress, state, action, text)

    def test_boxed_in_district_grows_by_annex(self):
        state = dp.new_state(self.castle)
        self.assertIsNone(dp.room_beside(self.castle, state, (0, 0, 4, 4)))  # Not even a small plot fits beside it.
        state, found = self.run_all(self.castle, [*own(*ANNEX), clinic("clinic", (78, 0, 66), 180, main_entrance="south_road")])
        self.assertEqual("", found)
        self.assertFalse(dp.touch(state["plots"]["home"]["area"], state["plots"]["south_annex"]["area"]))
        # With room left, a separate annex is allowed but the player is told.
        _, found = self.run_all(self.fortress, [propose("across", "road", 40, 86, 60, 95)])
        self.assertIn("still room beside the district at", found)
        # An annex can grow beside itself, and cannot be released from under that plot.
        state, _ = self.run_all(self.castle, own("more", "beside", 80, 96, 99, 99), state)
        empty, _ = self.run_all(self.castle, [*own(*ANNEX), *own("more", "beside", 80, 96, 99, 99)])
        self.refused(self.castle, empty, player("release", "south_annex"), "plot more has lost its connection")
        self.run_all(self.castle, [player("release", "more"), player("release", "south_annex")], empty)

    def test_road_must_reach_the_annex(self):
        far = propose("far", "road", 70, 70, 99, 95)  # Four blocks short of the road.
        self.refused(self.castle, dp.new_state(self.castle), far, "cannot be reached by road")
        for change in (lambda d: d["roads"][1].update(box=[0, 0, 61, 60, 5, 65]),  # Ends before the annex.
                       lambda d: d["roads"].append({"id": "track", "box": [66, 0, 61, 119, 5, 62]}) or
                       d["roads"][1].update(box=[0, 0, 61, 65, 5, 65]),  # Too narrow, two blocks instead of three.
                       lambda d: d["roads"][1].update(box=[67, 0, 61, 119, 5, 65])):  # A gap at the crossing.
            district = deepcopy(self.castle)
            change(district)
            self.refused(district, dp.new_state(district), propose(*ANNEX), "cannot be reached by road")
        # The shortest way: from the last three-block square beside home to the first one beside the annex.
        state, _ = self.run_all(self.castle, own(*ANNEX))
        straight = deepcopy(self.castle)
        straight["roads"] = [straight["roads"][1]]
        self.assertEqual(10, dp.links(straight, state)["south_annex"])

    def test_cut_road(self):
        state, _ = self.run_all(self.castle, own(*ANNEX))
        # Part of the width stays free, so the road is still open.
        partly, found = self.run_all(self.castle, [install("pump", 67, 0, 61, 67, 1, 62)], state)
        self.assertEqual("", found)
        self.assertIsNotNone(dp.links(self.castle, partly)["south_annex"])
        cut, found = self.run_all(self.castle, [install("pump", 67, 0, 62, 67, 1, 63)], state)
        self.assertIn("the road to south_annex is cut", found)
        self.assertIsNone(dp.links(self.castle, cut)["south_annex"])
        # The player's machine stays, the annex stays, and clearing the road restores the link.
        self.assertIn("pump", cut["settlement"]["equipment"])
        self.assertIn("south_annex", cut["plots"])
        restored, _ = self.run_all(self.castle, [player("uninstall", "pump")], cut)
        self.assertEqual(dp.links(self.castle, state), dp.links(self.castle, restored))
        # A road can also be cut between proposal and approval.
        waiting, _ = self.run_all(self.castle, [propose(*ANNEX), install("pump", 67, 0, 62, 67, 1, 63)])
        self.refused(self.castle, waiting, player("approve", "south_annex"), "cannot be reached by road")
        # A machine on a crossing blocks both roads that share it.
        crossing = deepcopy(self.castle)
        crossing["roads"][0]["box"] = [61, 0, 0, 65, 5, 65]
        _, found = self.run_all(crossing, [*own(*ANNEX), install("pump", 63, 0, 61, 63, 0, 65)])
        self.assertIn("the road to south_annex is cut", found)

    def test_player_machines_are_protected(self):
        machine = install("generator", 50, 0, 25, 51, 1, 26)
        state, found = self.run_all(self.fortress, [machine, *own(*NORTH)])
        self.assertIn("north contains generator, installed by the player", found)
        self.refused(self.fortress, state, clinic("clinic", (45, 0, 22)), "clinic would destroy generator")
        self.refused(self.fortress, state, player("release", "north"), "still holds generator")
        beside, _ = self.run_all(self.fortress, [clinic("clinic", (60, 0, 22))], state)
        self.assertEqual(state["settlement"]["equipment"], beside["settlement"]["equipment"])

    def test_existing_structures_are_never_touched(self):
        for district in (self.castle, self.fortress):
            before = deepcopy(district)
            state, _ = self.run_all(district, district["steps"])
            self.assertEqual(before, district)
            catalog = dp.catalog_of(district)[0]
            used = [plot["area"] for plot in state["plots"].values()]
            used += [dp.flat(sp.body_of(state["settlement"], catalog, name)) for name in state["settlement"]["entries"]]
            for part in district["existing"]:
                self.assertFalse([area for area in used if dp.overlap(area, dp.flat(part["box"]))])
        self.refused(self.fortress, dp.new_state(self.fortress), clinic("clinic", (30, 0, 50)), "clinic overlaps fire_station")
        # An older building of the player is protected in the same way as a ZCT building.
        self.fortress["existing"][0]["source"] = "player"
        self.refused(self.fortress, dp.new_state(self.fortress), propose("a", "beside", 30, 40, 39, 60),
                     "would cover existing structure fire_station")

    def test_competing_proposals(self):
        state, _ = self.run_all(self.fortress, [propose(*NORTH), propose("second", "beside", 60, 10, 85, 39),
                                                player("approve", "north")])
        self.refused(self.fortress, state, player("approve", "second"), "would cover plot north")
        self.assertIn("second", state["proposals"])
        # An id used after the proposal cannot be taken over by it.
        state, _ = self.run_all(self.fortress, [propose(*NORTH), clinic("north", (45, 0, 50))])
        self.refused(self.fortress, state, player("approve", "north"), "not a new valid id")

    def test_saved_state(self):
        for district in (self.castle, self.fortress):
            expected, state = self.run_all(district, district["steps"])[0], dp.new_state(district)
            for action in district["steps"]:
                state, _ = dp.apply(district, json.loads(json.dumps(state)), action)
            self.assertEqual(expected, state)
        good, _ = self.run_all(self.fortress, [*own(*NORTH), clinic("clinic", (45, 0, 22))])
        for change, text in ((lambda s: s["plots"].pop("home"), "no valid home plot"),
                             (lambda s: s["plots"].pop("north"), "clinic is outside the district"),
                             (lambda s: s["plots"]["north"].update(open=False), "needs reserve north to be opened"),
                             (lambda s: s["plots"]["north"].update(area=[40, 10, 80, 38]), "north has lost its connection"),
                             (lambda s: s["plots"]["north"].update(area=[30, 20, 80, 50]), "covers existing structure"),
                             (lambda s: s.update(district="afterfall:other"), "another format or district")):
            state = deepcopy(good)
            change(state)
            with self.subTest(text=text):
                self.refused(self.fortress, state, propose("a", "beside", 81, 40, 100, 80), text)

    def test_invalid_actions(self):
        state = dp.new_state(self.fortress)
        for action, text in (({"do": "choose_settlement", "type": "afterfall:castle"}, "fixed by the district"),
                             ({**propose(*NORTH), "approved": True}, "invalid action propose"),
                             ({**player("open", "home"), "force": True}, "invalid action open"),
                             ({"do": "expand"}, "invalid action expand"),
                             (clinic("fire_station", (45, 0, 50)), "not a new valid id")):
            with self.subTest(text=text):
                self.refused(self.fortress, state, action, text)


if __name__ == "__main__":
    unittest.main()
