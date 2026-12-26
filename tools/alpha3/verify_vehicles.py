"""Read-only regression check for the fixed seed-7211 ZCT vehicle sample."""
import argparse
from collections import Counter
from pathlib import Path

from compare import sample


def verify(reference, trial):
    _, expected_loot = sample(reference, "military")
    entities = []
    _, loot = sample(trial / "world", "military", entities=entities)
    categories = Counter(table.rsplit("/", 1)[-1] for _, _, _, table, _ in loot)
    if loot != expected_loot or categories != {"vehicle": 14, "medical": 7, "industrial": 8}:
        raise ValueError("Expected all 29 original loot positions, tables and seeds")

    counts = Counter()
    for entity in entities:
        kind = entity["id"]
        if kind == "create:copycat":
            material = "railways:plated_locometal"
            if (entity.get("Item", {}).get("id") == material
                    and entity.get("Material", {}).get("Name") == material):
                counts["plated"] += 1
        elif kind in ("create:depot", "create:smart_chute"):
            item = (entity.get("HeldItem", {}).get("Item", {}) if kind == "create:depot"
                    else entity.get("Filter", {}))
            if (item.get("id") == "createbigcannons:big_cartridge"
                    and int(item.get("count", 0)) > 0
                    and "createbigcannons:power" in item.get("components", {})):
                counts[str(kind)] += 1
        elif kind == "createbigcannons:cannon_mount":
            counts["mounts"] += 1
    if counts != {"plated": 68, "create:depot": 2, "create:smart_chute": 1, "mounts": 6}:
        raise ValueError(f"Unexpected vehicle data in the 25 sampled chunks: {counts}")

    log = (trial / "logs/latest.log").read_text(encoding="utf-8", errors="replace")
    required = ("MILITARY READY chunks=25", "All dimensions are saved", " (railways)",
                " (createbigcannons)", " (ritchiesprojectilelib)")
    if any(marker not in log for marker in required):
        raise ValueError("Missing mod list, military generation or clean shutdown evidence")
    errors = [line for line in log.splitlines() if any(
        token in line for token in ("/ERROR]", "/FATAL]", "Tried to load invalid item",
                                    "Unknown registry key", "No component with type"))]
    if errors:
        raise ValueError(f"Unexpected server errors: {errors[:3]}")
    print("PASS", trial, dict(categories), dict(counts))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path, help="Original unopened military world directory")
    parser.add_argument("trial", type=Path, help="Fresh stopped server root with world and logs")
    args = parser.parse_args()
    verify(args.reference, args.trial)
