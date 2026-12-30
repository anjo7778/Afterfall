from pathlib import Path
import re
import unittest

import service_loot_check as check

REPO = Path(__file__).resolve().parents[2]


class ServiceLootTest(unittest.TestCase):
    def world(self):
        rolled, first = {}, {}
        for n, site in enumerate(check.SITES):
            for i in range(3):
                rolled[n, 70, i] = site, "zct:tier/rare/" + site
                first[n, 70, i] = {"Items": [{"id": "x:" + site, "count": 1}, {"id": "minecraft:paper", "count": i + 1}]}
        return rolled, first, dict(first)

    def test_good(self):
        self.assertEqual(([], []), check.judge(*self.world())[:2])

    def test_changes_fail(self):
        for bad in (None, {"LootTable": "zct:a", "Items": []}, {"Items": [{"id": "x:hospital", "count": 2}]}):
            rolled, first, second = self.world()
            second[0, 70, 0] = bad
            self.assertEqual(1, len(check.judge(rolled, first, second)[0]), bad)

    def test_empty_type_fails_and_missing_type_is_incomplete(self):
        rolled, first, _ = self.world()
        for i in range(3):
            first[1, 70, i] = {"Items": []}
        self.assertEqual(1, len(check.judge(rolled, first, dict(first))[0]))
        rolled, first, second = self.world()
        del rolled[2, 70, 0]
        self.assertEqual(([], ["gun_store: only 2 containers"]), check.judge(rolled, first, second)[:2])

    def test_same_loot_everywhere_is_incomplete(self):
        rolled, first, _ = self.world()
        first = {place: {"Items": [{"id": "minecraft:paper", "count": 1}]} for place in first}
        self.assertEqual(len(check.SITES), len(check.judge(rolled, first, dict(first))[1]))

    def test_names_match_the_fixture(self):
        source = (REPO / "src/serviceloot/java/dev/afterfall/ServiceLoot.java").read_text(encoding="utf8")
        self.assertEqual(list(check.SITES), re.findall(r'new Site\("(\w+)"', source))
        self.assertEqual({(-1, 2, 3): ("home", "a:b")}, check.rolls("AF_SERVICE roll site=home pos=-1,2,3 block=c:d table=a:b"))


if __name__ == "__main__":
    unittest.main()
