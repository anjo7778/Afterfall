import io
import unittest

import building_survey as survey


class BuildingSurveyTest(unittest.TestCase):
    def test_quarters_do_not_overlap(self):
        parts = [survey.quarter(i) for i in range(4)]
        self.assertEqual([576] * 4, list(map(len, parts)))
        self.assertEqual(2304, len(set().union(*parts)))

    def test_categories(self):
        self.assertEqual(["medical", "household", None], [survey.category(name) for name in (
            "zct:tier/rare/medical", "zct:household_loot", "minecraft:chests/simple_dungeon")])

    def test_corner_joins_and_gap_splits(self):
        self.assertEqual([[(0, 0), (1, 1)], [(5, 5)]], survey.groups({(0, 0), (1, 1), (5, 5)}))

    def test_saved_chunk_is_read(self):
        from nbtlib import Compound, File, Int, List, Long, String
        raw = io.BytesIO()
        File({"Status": String("minecraft:full"), "block_entities": List[Compound]([
            Compound({"id": String("minecraft:barrel"), "x": Int(1), "y": Int(70), "z": Int(2),
                      "LootTable": String("zct:tier/epic/police"), "LootTableSeed": Long(9)}),
            Compound({"id": String("minecraft:bed"), "x": Int(3), "y": Int(70), "z": Int(2)})]),
            "sections": List[Compound]([Compound({"block_states": Compound({"palette": List[Compound]([
                Compound({"Name": String("zct_cities:sign")}), Compound({"Name": String("minecraft:stone")})])})})]),
            "structures": Compound({"starts": Compound({"zct_cities:city_tile": Compound({"Children": List[Compound]([
                Compound({"id": String("zct_cities:city_chunk"), "Kind": String("a")})])})})})}).write(raw)
        lines = survey.report(*survey.read({(0, 0): raw.getvalue()}, {(0, 0)}))
        text = "\n".join(lines)
        self.assertIn("CONTAINERS 1 {'police': 1}", text)
        self.assertIn("1 at x 1..1 y 70..70 z 2..2; 1 chunks; all {'police': 1}; bed halves 1; blocks ['zct_cities:sign']", text)
        self.assertIn("PIECE TEXT Kind: 1 different, {'a': 1}", text)


if __name__ == "__main__":
    unittest.main()
