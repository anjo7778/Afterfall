"""Two trials after run 52445956094, where one worker made all fresh worlds equal, but a restart next to unfinished chunks did not.

site   The correction. All 81 chunks of the site are complete before the pause. Only then do three more columns grow, 206 to 208.
       No chunk of the site is unfinished when the game closes. Tickets only, with ZCT Cities alone.
plain  The control. Border 201 as in that run, but without ZCT and its data pack.

prepare --mode MODE              Write the fixture of growth_single.py for this mode.
strict ROOT --mode MODE --exits A B C
                                 site: the frozen growth_check.py. plain: the frozen growth_control.py, because the strict check
                                 needs ZCT's buildings. Its results 0 and 3 only tell whether sculk varied, so both count as 0.
judge ROOT --mode MODE --exits A B C D --list NEW_TEXT_FILE --core NEW_TEXT_FILE
                                 All checks of growth_seam.py, and that every process had one worker.

Exit 0 everything is equal, 1 damage or a failed run, 2 incomplete evidence, 3 differences remain. Only with site: 4 the 81 chunks
are equal in all three worlds, but later chunks outside them are not. That is no pass either. Requires nbtlib 2.0.4.
"""
import argparse
from contextlib import contextmanager
from pathlib import Path
from unittest import mock

import fresh_pair_check
import growth_check
import growth_control
import growth_order
import growth_seam
import growth_single
import save_check

REPO = Path(__file__).resolve().parents[2]
DERIVED = "build/alpha3-growth-cause/java/dev/afterfall/GrowthCheck.java"
BORDERS = {"site": 205, "plain": 201}
MORE = 3  # Columns after the site. The last one must still be without blocks at the pause, as the strict check demands.
WORLDS = ("zct-whole", "zct-staged", "zct-grown")
REPLACED = {
    "site": (
        ("(BORDER == 200 || BORDER == 201)", "BORDER == 205"),
        ("BORDER : CENTER.x + RADIUS)", f"BORDER : CENTER.x + RADIUS + {MORE})"),
        ("x <= CENTER.x + RADIUS; x++", f"x <= CENTER.x + RADIUS + {MORE}; x++"),
    ),
    "plain": growth_control.REPLACED,
}


def derive(source, mode):
    source = growth_single.derive(source)
    for old, new in REPLACED[mode]:
        if source.count(old) != 1:
            raise ValueError(f"The fixture of the one worker trial no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


@contextmanager
def layout(mode):
    """The chunks and the border of this run for the frozen checks. Their rules stay the same."""
    chunks = set(growth_check.SITE)
    if mode == "site":
        last = max(x for x, _ in chunks)
        chunks |= {(x + last, z) for x in range(1, MORE + 1) for _, z in growth_check.SITE}
    with mock.patch.object(growth_check, "SITE", chunks), growth_seam.border(BORDERS[mode]):
        print(f"Mode {mode}: {len(growth_check.OLD)} chunks complete before the pause, {len(growth_check.SITE)} in the end. "
              "Lines of the shared tools that say 81 chunks mean all of these")
        yield


def check_finished(root, places):
    """Return what differs in the chunks that were complete before the pause, between any two of the three worlds."""
    inside = [pos for pos in places if (pos[0] // 16, pos[2] // 16) in growth_check.OLD]
    sides = []
    for name in WORLDS:
        chunks = save_check.full_chunks(root / "saves" / name)
        sides.append({save_check.position(entity): entity for key in growth_check.OLD & chunks.keys()
                      for entity in save_check.parse(chunks[key]).get("block_entities", [])})
    print("Block entities in the finished chunks only")
    problems = [problem for left, right in ((0, 1), (1, 2))
                for problem in fresh_pair_check.check_block_entities(sides[left], sides[right])]
    print(f"FINISHED CHUNKS: {len(inside)} blocks and {len(problems)} block entities differ between the worlds, "
          f"{len(places) - len(inside)} blocks differ in later chunks")
    return len(inside) + len(problems)


def count_lush(world):
    """Chunks with moss. Without a lush cave the control could not show the difference that ZCT's run had."""
    chunks = save_check.full_chunks(world)
    return sum(any(str(entry["Name"]) == "minecraft:moss_block" for section in save_check.parse(chunks[key])["sections"]
                   if "block_states" in section for entry in section["block_states"]["palette"])
               for key in growth_check.SITE & chunks.keys())


def judge(root, codes, mode, target, core):
    """Return failures, what is missing, remaining differences, and whether they all lie outside the finished chunks."""
    failures, review, remain = growth_seam.judge(root, codes, target, core)
    failures += growth_single.check_workers(root)
    if failures or not target.is_file():
        return failures, review, remain, False
    if mode == "plain":
        lush = count_lush(root / "saves" / WORLDS[0])
        print(f"Chunks with moss without ZCT: {lush}")
        if not lush:
            review.append("No lush cave here without ZCT, so this place cannot serve as a control")
        return failures, review, remain, False
    places = [tuple(map(int, line.split("\t")[:3])) for line in target.read_text(encoding="utf8").splitlines()[1:]]
    return failures, review, remain, not check_finished(root, places)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for name, parts in (("prepare", ()), ("strict", ("FIRST", "SECOND", "THIRD")), ("judge", ("FIRST", "SECOND", "THIRD", "FOURTH"))):
        command = commands.add_parser(name)
        command.add_argument("--mode", choices=BORDERS, required=True)
        if parts:
            command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
            command.add_argument("--exits", type=int, nargs=len(parts), required=True, metavar=parts)
        if name == "judge":
            command.add_argument("--list", type=Path, required=True, help="Text file for every differing place")
            command.add_argument("--core", type=Path, required=True, help="The same for the inner 25 chunks")
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / growth_order.FROZEN).read_text(encoding="utf8"), args.mode)
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED} for mode {args.mode}")
        return 0
    with layout(args.mode):
        if args.command == "strict":
            exits = ["--exits", *map(str, args.exits)]
            if args.mode == "site":
                return growth_check.main([str(args.root), *exits])
            code = growth_control.main(["judge", str(args.root), *exits])
            return 0 if code == 3 else code
        failures, review, remain, outside = judge(args.root, args.exits, args.mode, args.list, args.core)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    for problem in remain:
        print("REMAINS", problem)
    print(f"CAUSE DIAGNOSIS, mode {args.mode}:", "FAILED" if failures else "INCOMPLETE" if review else
          "everything is equal, with and without a restart" if not remain else
          "THE FINISHED SITE IS EQUAL, but chunks outside it differ" if outside else "differences remain")
    print("No earlier verdict is changed by this, and there is no waiver")
    return 1 if failures else 2 if review else 0 if not remain else 4 if outside else 3


if __name__ == "__main__":
    raise SystemExit(main())
