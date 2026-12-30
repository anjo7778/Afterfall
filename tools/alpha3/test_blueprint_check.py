"""Checks for the example blueprints, with a failing case for each placement rule."""
from contextlib import redirect_stdout
from copy import deepcopy
from io import StringIO
import json
from pathlib import Path
import unittest

import blueprint_check as bc

FOLDER = Path(__file__).with_name("blueprints")


class BlueprintTests(unittest.TestCase):
    def setUp(self):
        self.registry, self.blueprints, self.sites = bc.load(FOLDER)

    def site_problems(self, name, change):
        site = deepcopy(self.sites["afterfall:" + name])
        change(site)
        return [f"{level} {text}" for level, text in bc.check_site(site, self.blueprints)]

    def test_examples_pass(self):
        out = StringIO()
        with redirect_stdout(out):
            self.assertEqual(0, bc.main([]), out.getvalue())
        self.assertIn("PASS 2 buildings, 3 rooms, 3 sites, 0 warnings", out.getvalue())

    def test_all_sites_share_the_same_blueprints(self):
        self.assertEqual({"afterfall:fortress", "afterfall:citadel", "afterfall:castle"}, set(self.sites))
        turns = {}
        for site in self.sites.values():
            self.assertEqual({"main_gate": "afterfall:gatehouse", "clinic": "afterfall:clinic"},
                             {item["id"]: item["blueprint"] for item in site["placements"]})
            for item in site["placements"]:
                turns.setdefault(item["blueprint"], set()).add(item["rotation"])
        self.assertEqual({"afterfall:gatehouse": {0, 90, 180}, "afterfall:clinic": {90, 180, 270}}, turns)

    def test_rotation(self):
        # One block in the north-west corner of a 3 by 2 footprint, followed clockwise.
        for turn, expected in ((0, (0, 0)), (90, (1, 0)), (180, (2, 1)), (270, (0, 2))):
            box = bc.turn_box((0, 0, 0, 0, 0, 0), (3, 1, 2), turn)
            self.assertEqual(expected, (box[0], box[2]))
        self.assertEqual(["north", "east", "south", "west"], [bc.turn_side("north", t) for t in (0, 90, 180, 270)])
        # In every direction each approach starts right outside its door and stays inside the clearance.
        for blueprint in self.blueprints.values():
            for turn in (0, 90, 180, 270):
                body, keep, paths = bc.place({"at": [100, 64, -50], "rotation": turn}, blueprint)
                self.assertEqual((100, -50), (body[0], body[2]))
                for path in paths.values():
                    self.assertFalse(bc.overlaps(path, body))
                    self.assertTrue(bc.inside(path, keep))

    def test_placement_conflicts(self):
        def move(name, *at):
            def change(site):
                next(p for p in site["placements"] if p["id"] == name)["at"] = list(at)
            return change

        def turn(name, rotation):
            def change(site):
                next(p for p in site["placements"] if p["id"] == name)["rotation"] = rotation
            return change

        def drop(name):
            def change(site):
                site["reserved"] = [part for part in site["reserved"] if part["id"] != name]
            return change

        def copy(site):
            site["placements"].append({**site["placements"][1], "id": "clinic_two", "at": [50, 0, 46]})

        for name, change, level, text in (
                # Something would be destroyed, or the placement has no meaning.
                ("fortress", move("clinic", 36, 0, 14), "BLOCK", "main_gate overlaps clinic"),
                ("fortress", move("clinic", 36, 0, 57), "BLOCK", "clinic overlaps south_wall"),
                ("fortress", move("main_gate", 33, 0, -1), "BLOCK", "main_gate is out of bounds"),
                ("castle", lambda s: s["reserved"][5].update(box=s["reserved"][7]["box"]), "BLOCK", "keep overlaps courtyard"),
                ("castle", lambda s: s["reserved"][7].update(box=[6, 0, 18, 37, 5, 43]), "BLOCK", "keep overlaps courtyard"),
                ("castle", lambda s: s["placements"][0].update(revision=2), "BLOCK", "revision 2"),
                ("castle", lambda s: s["placements"][0].update(id="clinic"), "BLOCK", "unique valid ids"),
                ("castle", lambda s: s["placements"][0].update(rotation=45), "BLOCK", "invalid position or rotation"),
                ("castle", lambda s: s["placements"][0]["paths"].update(attic="courtyard"), "BLOCK", "unknown door attic"),
                ("castle", lambda s: s["placements"][1].update(blueprint="afterfall:guard_room"), "BLOCK", "is a room"),
                # Only looks or works worse, so the player may still do it.
                ("fortress", move("clinic", 36, 0, 54), "WARN", "too little space beside south_wall"),
                ("fortress", move("clinic", 36, 0, 40), "WARN", "clinic blocks open area courtyard"),
                ("fortress", move("main_gate", 33, 0, 7), "WARN", "clearance out of bounds"),
                ("fortress", turn("clinic", 0), "WARN", "door main_entrance has no path"),
                ("fortress", copy, "WARN", "clinic and clinic_two are too close"),
                # Back to front: the outer gate opens on free ground, but inside the walls.
                ("citadel", turn("main_gate", 270), "WARN", "door outer_gate has no path to approach_road"),
                ("citadel", lambda s: s["placements"][0]["paths"].pop("guard_door"), "WARN", "door guard_door has no path"),
                ("citadel", drop("ambulance_lane"), "WARN", "door ambulance_door has no path to ambulance_lane"),
                ("castle", move("clinic", 40, 0, 18), "WARN", "too little space beside east_wall"),
                ("castle", move("clinic", 38, 6, 18), "WARN", "door main_entrance has no path")):
            with self.subTest(site=name, text=text):
                found = self.site_problems(name, change)
                self.assertTrue(any(text in problem and problem.startswith(level) for problem in found), found)
                if level == "WARN":
                    self.assertFalse([problem for problem in found if problem.startswith("BLOCK")])

    def test_ambulance_lane_is_optional(self):
        def without_lane(site):
            site["reserved"] = [part for part in site["reserved"] if part["id"] != "ambulance_lane"]
            del site["placements"][1]["paths"]["ambulance_door"]

        for name in ("fortress", "citadel", "castle"):
            self.assertEqual([], self.site_problems(name, without_lane))

    def test_blueprint_rules(self):
        for change, text in (
                (lambda b: b["doors"][0].update(at=[5, 0, 1]), "not in the north outer wall"),
                (lambda b: b["doors"][0].update(at=[12, 0, 0]), "not in the north outer wall"),
                (lambda b: b["doors"][0].update(approach=9), "more free space than the north clearance"),
                (lambda b: b["doors"][2].update(at=[9, 0, 8]), "inner_gate and guard_door overlap"),
                (lambda b: b["doors"][2].update(id="inner_gate"), "unique doors"),
                (lambda b: b["stages"][1].update(requires=["upper_floor"]), "does not come before it"),
                (lambda b: b["stages"][2].update(requires=[]), "requires nothing"),
                (lambda b: b["stages"][3].update(box=[0, 6, 0, 14, 10, 8]), "outside the building"),
                (lambda b: b["stages"].pop(), "full height"),
                (lambda b: b["stages"][2].update(doors=[]), "every door in exactly one stage"),
                (lambda b: b["stages"][2].update(box=[1, 0, 1, 4, 4, 8]), "does not contain door guard_door"),
                (lambda b: b.update(usable_after="roof"), "unknown stage"),
                (lambda b: b.update(optional_stages=["roof"]), "unknown optional stage"),
                (lambda b: b.update(optional_stages=["gate_passage"]), "stage side_room requires an optional stage"),
                (lambda b: b.update(optional_stages=["side_room"]), "path to a door of an optional stage"),
                (lambda b: b.update(optional_stages=["upper_floor"]), "full height"),
                (lambda b: b.update(size=[15, 0, 9]), "invalid size"),
                (lambda b: b.update(id="Gate House"), "invalid id")):
            blueprint = deepcopy(self.blueprints["afterfall:gatehouse"])
            change(blueprint)
            with self.subTest(text=text):
                found = bc.check_blueprint(blueprint)
                self.assertTrue(any(text in problem for problem in found), found)
        with self.assertRaisesRegex(ValueError, "colour"):
            bc.check_blueprint({**self.blueprints["afterfall:clinic"], "colour": "white"})

    def test_ids_stay_stable(self):
        self.assertEqual([], bc.check_registry(self.registry, self.blueprints))
        clinic = "afterfall:clinic"
        for change, text in ((lambda b: b.pop(clinic), "registered but missing"),
                             (lambda b: b.update({"afterfall:new": b[clinic]}), "afterfall:new is not registered"),
                             (lambda b: b[clinic]["doors"][0].update(id="front"), "dropped or renamed doors id main_entrance"),
                             (lambda b: b[clinic]["stages"][2].update(id="garage"), "unregistered stages id garage"),
                             (lambda b: b[clinic].update(size=[14, 7, 11]), "changed size without a new revision"),
                             (lambda b: b[clinic].update(revision=2), "has revision 2, registered 1")):
            blueprints = deepcopy(self.blueprints)
            change(blueprints)
            with self.subTest(text=text):
                found = bc.check_registry(self.registry, blueprints)
                self.assertTrue(any(text in problem for problem in found), found)

    def test_room_types_must_lead_to_a_building(self):
        self.assertEqual([], bc.check_hosts(self.blueprints))
        guard, annex, treatment = ("afterfall:" + name for name in ("guard_room", "storage_annex", "treatment_room"))
        for hosts, text in (({guard: ["afterfall:bunker"]}, "guard_room has unknown host afterfall:bunker"),
                            ({annex: [annex]}, "storage_annex can never be built"),
                            ({guard: [treatment], treatment: [guard]}, "treatment_room can never be built"),
                            ({guard: []}, "guard_room can never be built")):
            rooms = deepcopy(self.blueprints)
            for name, value in hosts.items():
                rooms[name]["hosts"] = value
            with self.subTest(text=text):
                self.assertIn(text, " ".join(bc.check_hosts(rooms)))
        for change, text in (({"where": "above"}, "inside or attached"), ({"foundation": 1}, "cannot have a foundation"),
                             ({"equipment": ["furniture"]}, "unknown kind of equipment")):
            self.assertIn(text, " ".join(bc.check_blueprint({**self.blueprints[guard], **change})))

    def test_markers_are_only_hints(self):
        """Machines and wiring are installed by the player, so nothing may depend on a marker."""
        plain = deepcopy(self.blueprints)
        for blueprint in plain.values():
            blueprint.pop("markers", None)
        self.assertEqual([], bc.check(self.registry, plain, self.sites))
        clinic = self.blueprints["afterfall:clinic"]
        self.assertEqual({"machine", "wiring"}, {marker["kind"] for marker in clinic["markers"]})
        for key in ("block", "item", "required", "stage"):
            changed = deepcopy(clinic)
            changed["markers"][0][key] = "anything"
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, key):
                bc.check_blueprint(changed)
        for change, text in (
                (lambda b: b["markers"][0].update(box=[5, 0, 10, 5, 0, 10]), "is in door main_entrance"),
                (lambda b: b["markers"][0].update(box=[12, 0, 0, 13, 0, 0]), "outside the building"),
                (lambda b: b["markers"][0].update(kind="furniture"), "unknown kind"),
                (lambda b: b["markers"][0].update(id="wiring_route"), "unique valid markers"),
                (lambda b: b["stages"][2].update(requires=["medical_machine"]), "does not come before it"),
                (lambda b: b.update(usable_after="medical_machine"), "unknown stage")):
            changed = deepcopy(clinic)
            change(changed)
            with self.subTest(text=text):
                found = bc.check_blueprint(changed)
                self.assertTrue(any(text in problem for problem in found), found)

    def test_player_can_choose_another_layout(self):
        def only(name):
            def change(site):
                site["placements"] = [item for item in site["placements"] if item["id"] == name]
            return change

        def move(site):
            site["placements"][1]["at"] = [37, 0, 46]
            site["reserved"][7]["box"] = [30, 0, 46, 36, 5, 56]

        for name in self.sites:
            for change in (only("clinic"), only("main_gate"), lambda site: site["placements"].clear()):
                self.assertEqual([], self.site_problems(name.split(":")[1], change))
        self.assertEqual([], self.site_problems("fortress", move))

    def test_mod_ships_exactly_the_checked_blueprints(self):
        """The mod loads the buildings and rooms. Example sites, plans and districts stay outside every build."""
        source = FOLDER.parents[2] / "src"
        shipped = source / "main/resources/data/afterfall/afterfall/building"
        found = {}
        for path in shipped.glob("*.json"):
            data = json.loads(path.read_text(encoding="utf8"))
            data.update(data.pop("room", {}))
            found["afterfall:" + path.stem] = data
        self.assertEqual({key: {name: value for name, value in blueprint.items() if name not in ("format", "id", "status")}
                          for key, blueprint in self.blueprints.items()}, found)
        self.assertEqual([], [p for p in source.rglob("*.json") if p.parent != shipped and p.stem in
                              {path.stem for path in FOLDER.rglob("*.json")}])


if __name__ == "__main__":
    unittest.main()
