"""Synthetic decoded records only. These checks do not exercise a provider or world loader."""
import unittest

SOURCE = (15, -56, 8)
SINK = (18, -56, 8)
CAPACITY = 2_000_000
OFFER = 5_000
BANK = "createaddition:modular_accumulator"


def bank(pos, energy):
    return dict(zip(("x", "y", "z"), pos), id=BANK, EnergyContent={"energy": energy})


def balances(records):
    result = []
    for pos in (SOURCE, SINK):
        matches = [r for r in records if (r["x"], r["y"], r["z"]) == pos]
        if len(matches) != 1 or matches[0]["id"] != BANK:
            raise ValueError(f"Expected one battery at {pos}")
        energy = matches[0]["EnergyContent"]["energy"]
        if type(energy) is not int or not 0 <= energy <= CAPACITY:
            raise ValueError(f"Invalid charge at {pos}")
        result.append(energy)
    return tuple(result)


def check_transfer(headroom, accepted, saved, reopened, drawn, after):
    expected = min(headroom, OFFER)
    final = (OFFER - expected, CAPACITY - headroom + expected)
    if accepted != expected or balances(saved) != final or balances(reopened) != final:
        raise ValueError("Incorrect receipt or persisted balance")
    if drawn != accepted or balances(after) != (final[0], final[1] - drawn):
        raise ValueError("Incorrect spendable balance")


class EnergySnapshots(unittest.TestCase):
    def test_exact_receipts_and_rejection(self):
        for room, moved, donor, sink in [
            (0, 0, 5000, 2000000), (60, 60, 4940, 2000000),
            (256, 256, 4744, 2000000), (257, 257, 4743, 2000000),
            (5001, 5000, 0, 1999999),
        ]:
            with self.subTest(room=room):
                saved = [bank(SOURCE, donor), bank(SINK, sink)]
                after = [bank(SOURCE, donor), bank(SINK, CAPACITY - room)]
                check_transfer(room, moved, saved, saved[::-1], moved, after)

    def test_corrupt_snapshots(self):
        for stage in range(3):
            for index in (0, 1):
                for fault in ("missing", "duplicate", "wrong type", "one FE"):
                    images = [[bank(SOURCE, 4940), bank(SINK, value)]
                              for value in (CAPACITY, CAPACITY, CAPACITY - 60)]
                    records = images[stage]
                    if fault == "missing":
                        records.pop(index)
                    elif fault == "duplicate":
                        records.append(records[index].copy())
                    elif fault == "wrong type":
                        records[index]["id"] = "minecraft:air"
                    else:
                        records[index]["EnergyContent"]["energy"] -= 1
                    with self.subTest(stage=stage, index=index, fault=fault), self.assertRaises(ValueError):
                        check_transfer(60, 60, images[0], images[1], 60, images[2])

    def test_same_total_wrong_owner(self):
        saved = [bank(SOURCE, 4940), bank(SINK, CAPACITY)]
        stale = [bank(SOURCE, 5000), bank(SINK, CAPACITY - 60)]
        with self.assertRaises(ValueError):
            check_transfer(60, 60, saved, stale, 60, [bank(SOURCE, 4940), bank(SINK, CAPACITY - 60)])

    def test_duplicate_credit_or_partial_draw(self):
        saved = [bank(SOURCE, 4940), bank(SINK, CAPACITY)]
        after = [bank(SOURCE, 4940), bank(SINK, CAPACITY - 60)]
        for receipt, drawn in ((120, 60), (60, 59), (60, 120)):
            with self.subTest(receipt=receipt, drawn=drawn), self.assertRaises(ValueError):
                check_transfer(60, receipt, saved, saved, drawn, after)
