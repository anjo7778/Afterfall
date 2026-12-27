"""Checks for the offline settlement model: player choices, rooms, interruptions and protected equipment."""
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import unittest

import blueprint_check as bc
import settlement_plan as sp

FOLDER = Path(__file__).with_name("blueprints")
FIELD = {"format": 1, "id": "afterfall:field", "status": "example", "bounds": [0, -4, 0, 99, 30, 99],
         "reserved": [], "placements": []}


def place(name="clinic", at=(40, 0, 40), rotation=0, skip=("ambulance_bay",), blueprint="clinic", **paths):
    return {"do": "place", "id": name, "blueprint": "afterfall:" + blueprint, "revision": 1, "at": list(at),
            "rotation": rotation, "paths": paths, "skip": list(skip)}


def room(name="treatment", parent="clinic", at=(1, 0, 5), rotation=0, blueprint="treatment_room"):
    return {"do": "add_room", "id": name, "blueprint": "afterfall:" + blueprint, "revision": 1, "parent": parent,
            "at": list(at), "rotation": rotation}


def annex(name="storage", parent="clinic", at=(-5, 0, 2), rotation=0):
    return room(name, parent, at, rotation, "storage_annex")


def install(name="machine", where="treatment", box=(1, 0, 1, 2, 1, 2), kind="machine", by="player"):
    return {"do": "install", "id": name, "in": where, "kind": kind, "box": list(box), "by": by}


def do(what, name, **more):
    return {"do": what, "id": name, **more}


def build(name, stages=2):
    return [do(what, name) for _ in range(stages) for what in ("start", "finish")]


CHOOSE = {"do": "choose_settlement", "type": "afterfall:field"}
CLINIC = [CHOOSE, place(), *build("clinic")]
TREATMENT = [*CLINIC, room(), *build("treatment")]


class SettlementTests(unittest.TestCase):
    def setUp(self):
        _, self.catalog, self.sites = bc.load(FOLDER)
        self.sites["afterfall:field"] = deepcopy(FIELD)

    def run_all(self, actions, warnings=False):
        """Every step must be accepted. Return the final state, and the warnings if asked for."""
        state, found = sp.replay(actions, self.catalog, self.sites)
        self.assertFalse([text for level, text in found if level == "BLOCK"], found)
        return (state, [text for _, text in found]) if warnings else state

    def refused(self, state, action, text):
        before = deepcopy(state)
        after, found = sp.apply(state, action, self.catalog, self.sites)
        self.assertTrue(any(level == "BLOCK" and text in message for level, message in found), found)
        self.assertEqual(before, after)  # A refused action changes nothing.
        self.assertEqual(before, state)

    def status(self, state, name):
        return sp.status(state, self.catalog, name)

    def test_example_plans(self):
        out = StringIO()
        with redirect_stdout(out):
            self.assertEqual(0, sp.main([]), out.getvalue())
        self.assertNotIn("WARN", out.getvalue())
        self.assertIn("treatment: construction complete, usable yes, equipment ready", out.getvalue())
        self.assertIn("storage: construction waiting, usable no", out.getvalue())
        self.assertIn("guards: construction complete, usable yes, equipment not needed", out.getvalue())

    def test_player_chooses_type_then_first_building(self):
        self.refused(sp.new_state(), place(), "choose a settlement type first")
        self.refused(sp.new_state(), {**CHOOSE, "type": "afterfall:village"}, "unknown settlement type")
        fortress = {**CHOOSE, "type": "afterfall:fortress"}
        state = self.run_all([fortress, CHOOSE])  # The player may change their mind before building.
        self.refused(state, room(), "missing parent clinic")
        for blueprint, skip in (("clinic", ("ambulance_bay",)), ("clinic", ()), ("gatehouse", ())):
            first = self.run_all([CHOOSE, place("first", blueprint=blueprint, skip=skip)])
            self.assertEqual("planned", self.status(first, "first")["construction"])
            self.refused(first, fortress, "type is fixed")
        self.refused(state, place(skip=["shell"]), "cannot skip shell")
        self.refused(state, {**place(), "blueprint": "afterfall:guard_room"}, "needs a finished parent")
        self.refused(state, place(ambulance_door="courtyard"), "unknown door ambulance_door")  # Skipped with the bay.

    def test_rooms_wait_for_a_finished_parent(self):
        steps = [CHOOSE, place(), *build("clinic")]
        for count in range(2, len(steps)):
            self.refused(self.run_all(steps[:count]), room(), "must wait until clinic is complete")
        state = self.run_all([*steps, room()])
        self.assertEqual("clinic", state["entries"]["treatment"]["parent"])
        # With the ambulance bay chosen, the shell is usable but the parent is not complete yet.
        state = self.run_all([CHOOSE, place(skip=()), *build("clinic")])
        self.assertEqual({"construction": "waiting", "usable": True, "equipment": "not needed"},
                         self.status(state, "clinic"))
        self.refused(state, room(), "must wait until clinic is complete")
        self.run_all([CHOOSE, place(skip=()), *build("clinic", 3), room()])
        self.refused(self.run_all(CLINIC), room(blueprint="guard_room"), "cannot be added to afterfall:clinic")
        # A room can be a parent too, and follows the same rule.
        self.refused(self.run_all([*CLINIC, annex()]), annex("more", "storage", (-5, 0, 0)), "must wait until storage")
        self.run_all([*CLINIC, annex(), *build("storage"), annex("more", "storage", (-5, 0, 0))])

    def test_damaged_state_is_refused(self):
        good = self.run_all([*CLINIC, annex(), *build("storage"), annex("more", "storage", (-5, 0, 0))])
        self.assertEqual([], sp.check_state(good, self.catalog, self.sites))
        entry = lambda state, name: state["entries"][name]
        for change, text in (
                (lambda s: s["entries"].pop("clinic"), "storage is missing parent clinic"),
                (lambda s: s["entries"].pop("clinic"), "more is missing parent clinic"),
                (lambda s: entry(s, "storage").update(parent="more"), "storage has parents that form a cycle"),
                (lambda s: entry(s, "more").update(parent="more"), "more has parents that form a cycle"),
                (lambda s: entry(s, "storage").update(parent=None), "is a room without a parent"),
                (lambda s: entry(s, "clinic").update(parent="storage"), "is a building with a parent"),
                (lambda s: entry(s, "clinic").update(done=["foundation"]), "was added to unfinished clinic"),
                (lambda s: entry(s, "clinic").update(done=["shell"]), "impossible construction progress"),
                (lambda s: entry(s, "more").update(stage="shell"), "impossible construction progress"),
                (lambda s: entry(s, "more").update(paused=True), "impossible construction progress"),
                (lambda s: entry(s, "clinic").update(revision=9), "revision 9"),
                (lambda s: s.update(type="afterfall:lost"), "unknown settlement type")):
            state = deepcopy(good)
            change(state)
            with self.subTest(text=text):
                self.refused(state, do("start", "more"), text)

    def test_interrupted_addition(self):
        state = self.run_all([*CLINIC, room(), *build("treatment", 1), do("start", "treatment"), do("interrupt", "treatment")])
        self.assertEqual("interrupted", self.status(state, "treatment")["construction"])
        self.assertEqual("complete", self.status(state, "clinic")["construction"])
        self.refused(state, do("start", "treatment"), "it is interrupted")
        self.refused(state, do("finish", "treatment"), "it is interrupted")
        self.refused(state, do("cancel", "treatment"), "it is interrupted")
        self.refused(state, room("second"), "second overlaps treatment")  # It keeps its place.
        state, found = sp.replay([do("resume", "treatment")], self.catalog, self.sites, state)
        self.assertEqual([], found)
        self.assertEqual((["walls"], "ceiling"), (state["entries"]["treatment"]["done"], state["entries"]["treatment"]["stage"]))
        # An interrupted attached room cannot be a parent, and an unstarted room can be dropped.
        halted = self.run_all([*CLINIC, annex(), do("start", "storage"), do("interrupt", "storage")])
        self.refused(halted, annex("more", "storage", (-5, 0, 0)), "must wait until storage")
        self.assertEqual(self.run_all(CLINIC), self.run_all([*CLINIC, room(), do("cancel", "treatment")]))

    def test_every_step_survives_a_save(self):
        for plan in sorted((FOLDER / "plans").glob("*.json")):
            actions = json.loads(plan.read_text(encoding="utf8"))
            expected, state = self.run_all(actions), sp.new_state()
            for action in actions:
                state, _ = sp.apply(json.loads(json.dumps(state)), action, self.catalog, self.sites)
            self.assertEqual(expected, state)

    def test_equipment_is_separate_from_construction(self):
        state = self.run_all(TREATMENT)
        ready = lambda actions: self.status(self.run_all([*TREATMENT, *actions]), "treatment")
        self.assertEqual({"construction": "complete", "usable": True, "equipment": "missing machine, wiring"},
                         self.status(state, "treatment"))
        cable = install("cable", box=(1, 2, 1, 1, 2, 3), kind="wiring")
        both = [install(), cable]
        self.assertEqual("missing wiring", ready([install()])["equipment"])
        self.assertEqual("not working: machine, wiring", ready(both)["equipment"])
        on = [do("report", name, working=True) for name in ("machine", "cable")]
        self.assertEqual("not working: wiring", ready([*both, on[0]])["equipment"])
        self.assertEqual("ready", ready([*both, *on])["equipment"])
        # Taking a machine away changes readiness only. The room stays built.
        self.assertEqual({"construction": "complete", "usable": True, "equipment": "missing machine"},
                         ready([*both, *on, do("uninstall", "machine", by="player")]))
        # A machine elsewhere in the clinic does not count for this room.
        self.assertEqual("missing machine, wiring", ready([install(where="clinic", box=(8, 0, 3, 8, 0, 3))])["equipment"])

    def test_only_the_player_installs(self):
        state = self.run_all([*TREATMENT, install()])
        for by in ("npc", "blueprint", "", None):
            self.refused(state, install("other", box=(1, 0, 3, 1, 0, 3), by=by), "only the player")
            self.refused(state, do("uninstall", "machine", by=by), "only the player")
        self.refused(state, install("other"), "other overlaps machine")
        self.refused(state, install("other", box=(1, 0, 1, 9, 0, 1)), "outside treatment")
        self.refused(state, install("other", box=(1, 0, 3, 1, 0, 3), kind="furniture"), "invalid kind")
        # No sequence of construction steps creates equipment, with or without markers.
        self.assertEqual({}, self.run_all([*TREATMENT, annex(), *build("storage")])["equipment"])

    def test_construction_never_destroys_equipment(self):
        machine = install(where="clinic", box=(2, 0, 6, 3, 1, 7))
        state = self.run_all([*CLINIC, machine])
        self.refused(state, room(), "treatment would destroy machine")
        self.run_all([*CLINIC, machine, do("uninstall", "machine", by="player"), room()])
        # A machine standing in the open protects itself from a new building.
        outside = install(where=None, box=(45, 0, 45, 45, 0, 45))
        self.refused(self.run_all([CHOOSE, outside]), place(), "clinic would destroy machine")
        # Installed after planning: the stage cannot start.
        state = self.run_all([*CLINIC, room(), machine])
        self.refused(state, do("start", "treatment"), "stage walls would destroy machine")
        # Installed during a stage: work stops and cannot continue until the player moves it.
        state, found = self.run_all([*CLINIC, room(), do("start", "treatment"), machine], warnings=True)
        self.assertIn("treatment is interrupted to protect machine", " ".join(found))
        self.refused(state, do("finish", "treatment"), "it is interrupted")
        self.refused(state, do("resume", "treatment"), "stage walls would destroy machine")
        state, found = sp.replay([do("uninstall", "machine", by="player"), do("resume", "treatment"),
                                  do("finish", "treatment")], self.catalog, self.sites, state)
        self.assertEqual([], found)
        # Before the shell of the parent, equipment is protected in the same way.
        state = self.run_all([CHOOSE, place(), *build("clinic", 1), machine])
        self.refused(state, do("start", "clinic"), "stage shell would destroy machine")

    def test_room_conflicts(self):
        state = self.run_all(TREATMENT)
        for action, text in ((room("two", at=(2, 0, 4)), "two overlaps treatment"),
                             (room("two", at=(0, 0, 1)), "does not fit inside the walls"),
                             (room("two", at=(1, 3, 1)), "does not fit inside the walls"),
                             (annex(at=(-4, 0, 2)), "storage overlaps clinic"),
                             (annex(at=(-6, 0, 2)), "does not touch clinic"),
                             (annex(at=(-5, 0, 11)), "does not touch clinic")):
            with self.subTest(text=text):
                self.refused(state, action, text)
        for action, text in ((room("two", at=(5, 0, 5)), "two stands in front of clinic door main_entrance"),
                             (annex(at=(3, 0, 11)), "storage stands in front of clinic door main_entrance")):
            with self.subTest(text=text):
                _, found = self.run_all([*TREATMENT, action], warnings=True)
                self.assertIn(text, " ".join(found))
        # An attached room is checked against the neighbours and the ground like any building.
        near = self.run_all([*CLINIC, place("gate", (22, 0, 42), blueprint="gatehouse", skip=())])
        self.refused(near, annex(), "storage overlaps gate")
        self.sites["afterfall:field"]["reserved"] = [{"id": "ruin", "kind": "solid", "box": [36, 0, 44, 36, 3, 44]}]
        self.refused(self.run_all(CLINIC), annex(), "storage overlaps ruin")

    def test_rooms_turn_with_their_parent(self):
        for turn in (0, 90, 180, 270):
            with self.subTest(turn=turn):
                steps = [CHOOSE, place(rotation=turn), *build("clinic"), room(), *build("treatment"), annex(),
                         install(), install("cable", box=(1, 2, 1, 1, 2, 3), kind="wiring")]
                state, found = self.run_all(steps, warnings=True)
                self.assertFalse([text for text in found if "has no path" not in text], found)
                box = {name: sp.body_of(state, self.catalog, name) for name in state["entries"]}
                self.assertTrue(bc.inside(box["treatment"], box["clinic"]))
                self.assertFalse(bc.overlaps(box["storage"], box["clinic"]))
                self.assertTrue(bc.inside(state["equipment"]["machine"]["box"], box["treatment"]))
                self.assertEqual("not working: machine, wiring", self.status(state, "treatment")["equipment"])
                # The west side of the clinic turns to north, east and south.
                side = {0: box["storage"][3] == 39, 90: box["storage"][5] == 39, 180: box["storage"][0] == 53,
                        270: box["storage"][2] == 53}
                self.assertTrue(side[turn], box)
                self.refused(state, room("two", at=(2, 0, 4)), "two overlaps treatment")
        # A room can also be turned by itself. A quarter turn swaps its width and depth.
        state = self.run_all([*CLINIC, room(at=(1, 0, 2), rotation=90)])
        self.assertEqual((41, 0, 42, 45, 3, 45), sp.body_of(state, self.catalog, "treatment"))
        self.refused(self.run_all(CLINIC), room(rotation=45), "invalid position or rotation")

    def test_warnings_do_not_stop_the_player(self):
        state, found = self.run_all([{**CHOOSE, "type": "afterfall:fortress"},
                                     place(at=(36, 0, 40), rotation=180, main_entrance="courtyard")], warnings=True)
        self.assertIn("clinic blocks open area courtyard", " ".join(found))
        self.assertIn("clinic", state["entries"])

    def test_invalid_actions(self):
        state = self.run_all(CLINIC)
        for action, text in (({"do": "demolish", "id": "clinic"}, "invalid action"),
                             ({**do("start", "clinic"), "force": True}, "invalid action"),
                             (do("start", "clinic"), "it is complete"), (do("start", "attic"), "unknown id attic"),
                             (do("cancel", "clinic"), "it is complete"), (place(at=(70, 0, 70)), "not a new valid id"),
                             (place("two"), "two overlaps clinic"), (place("two", (95, 0, 95)), "out of bounds")):
            with self.subTest(text=text):
                self.refused(state, action, text)


if __name__ == "__main__":
    unittest.main()
