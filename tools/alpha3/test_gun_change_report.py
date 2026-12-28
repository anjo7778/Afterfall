"""Offline checks for gun_change_report.py on invented data. No game file is read, and the component names are made up."""
from collections import Counter
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

import gun_change_report
import test_world_checks

BARREL, ENGINE = (1830, 65, 6884), (1835, 69, 6899)  # Both in the 25 synthetic chunks.


def stack(slot, name, **components):
    return {"Slot": slot, "id": name, "count": 1, "components": components}


class ChangeTests(unittest.TestCase):
    def rows(self, old, new):
        return list(gun_change_report.changes(*(gun_change_report.by_slot({"id": "barrel", "Items": items})
                                                for items in (old, new))))

    def test_only_the_changed_field_is_named(self):
        arrow = stack(0, "a:arrow")
        self.assertEqual([], self.rows([arrow], [stack(0, "a:arrow")]))
        for name, old, new, expected in (
                ("value", {"x": {"heat": 1, "same": 2}}, {"x": {"heat": 0, "same": 2}}, ("x > heat", 1, 0)),
                ("removed", {"x": 1, "same": 2}, {"same": 2}, ("x", 1, None)),
                ("added", {}, {"x": 1}, ("x", None, 1)),
                ("list entry", {"x": [1, 2]}, {"x": [1, 3]}, ("x[1]", 2, 3)),
                ("list order", {"x": [1, 2]}, {"x": [2, 1]}, ("x (same entries, other order)", [1, 2], [2, 1])),
                ("list length", {"x": [1]}, {"x": [1, 1]}, ("x", [1], [1, 1]))):
            with self.subTest(name):
                self.assertEqual([("slot 3 b:tool > components > " + expected[0], *expected[1:])],
                                 self.rows([arrow, stack(3, "b:tool", **old)], [arrow, stack(3, "b:tool", **new)]))

    def test_a_moved_stack_shows_both_slots(self):
        self.assertEqual(["slot 1 a:arrow", "slot 2 a:arrow"],
                         [row[0] for row in self.rows([stack(1, "a:arrow")], [stack(2, "a:arrow")])])


class FuelTests(unittest.TestCase):
    def test_accounting(self):
        coal = "minecraft:coal"

        def items(**counts):
            return Counter({f"minecraft:{name}": count for name, count in counts.items()})

        for name, before, after, start, text in (
                ("burning", (1000, 600.0, items(coal=5)), (1500, 120.0, items(coal=5)), "EXPLAINED", "20 ticks without burning"),
                ("next piece", (1000, 300.0, items(coal=5)), (1500, 1400.0, items(coal=4)), "EXPLAINED", "gave 1600 units"),
                ("last piece", (1000, 300.0, items(coal=1)), (1500, 1400.0, items()), "EXPLAINED", f"used {{'{coal}': 1}}"),
                ("item lost", (1000, 600.0, items(coal=5)), (1500, 100.0, items(coal=4)), "NOT EXPLAINED", "1600 units are gone"),
                ("fuel lost", (1000, 600.0, items(coal=5)), (1100, 0.0, items(coal=5)), "NOT EXPLAINED", "500 units are gone"),
                ("fuel back", (1000, 600.0, items(coal=5)), (1100, 700.0, items(coal=5)), "NOT EXPLAINED", "gained fuel"),
                ("item back", (1000, 600.0, items(coal=4)), (1100, 500.0, items(coal=5)), "OPEN", "items were added"),
                ("unknown fuel", (1000, 0.0, items(stick=2)), (1100, 9.0, items(stick=1)), "OPEN", "minecraft:stick")):
            with self.subTest(name):
                result = gun_change_report.account(before, after)
                self.assertTrue(result.startswith(start + " "), result)
                self.assertIn(text, result)


class RunTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def report(self):
        with redirect_stdout(StringIO()) as out:
            code = gun_change_report.main([str(self.root)])
        return code, out.getvalue()

    def test_missing_run_is_incomplete(self):
        code, out = self.report()
        self.assertEqual(2, code)
        self.assertIn("INCOMPLETE report_containers", out)

    def test_it_stays_outside_the_gates(self):
        """No judge or script may depend on the diagnosis."""
        for path in Path(__file__).parents[1].rglob("*"):
            if path.suffix in (".py", ".sh", ".gradle") and path.name not in (Path(__file__).name, "gun_change_report.py"):
                self.assertNotIn("gun_change_report", path.read_text(encoding="utf8"), path.name)

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
    def test_a_rewrite_on_the_first_reload_is_found_once(self):
        """The run of 81bc9ef in small: one field changes when visit 2 loads the container, then it stays."""
        import nbtlib
        from nbtlib import Byte, Compound, Double, List, String

        builder = test_world_checks.WorldCheckTests()
        builder.root = self.root
        for number in (1, 2, 3):
            item = builder.stack("example:tool", state=String("old" if number == 1 else "new"))
            item["Slot"] = Byte(4)
            barrel = builder.entity(BARREL, "minecraft:barrel", Items=List[Compound]([item]))
            engine = builder.entity(ENGINE, gun_change_report.ENGINE, BurnTime=Double(700), Inventory=Compound(
                {"Items": List[Compound]([builder.stack("minecraft:coal", 6)])}))
            world = builder.world(f"copies/{number}", [barrel, engine])
            level = nbtlib.load(world / "level.dat")
            level["Data"]["Player"] = Compound({"Inventory": List[Compound]([])})
            level.save(world / "level.dat", gzipped=True)
            for moment in ("loaded", "opened", "left"):
                target = self.root / "live" / f"{number}-{moment}"
                target.mkdir(parents=True)
                nbtlib.File(barrel, gzipped=True).save(target / ("_".join(map(str, BARREL)) + ".nbt"))
                if moment != "opened":
                    nbtlib.File({"Inventory": List[Compound]([])}, gzipped=True).save(target / "player.nbt")
        code, out = self.report()
        self.assertEqual(0, code, out)
        self.assertEqual(1, out.count("CHANGED"), out)
        self.assertIn(f"CHANGED {BARREL}, from visit 1 saved to visit 2 loaded\n  slot 4 example:tool > components > state\n"
                      "    old: String old\n    new: String new", out)
        self.assertIn(f"engine {ENGINE}, before: tick 1000, BurnTime 700, items {{'minecraft:coal': 6}}", out)
        self.assertIn("Portable engines in the saves: [1, 1, 1]", out)


if __name__ == "__main__":
    unittest.main()
