"""prepare: write build/districtRoad, copies of RoadShape.java and RoadEdges.java that RoadRows.java may read. Their rules stay the same."""
import sys

import arrival_edge
import arrival_why

EDGES = arrival_why.REPO / "src/arrivaledge/java/dev/afreach/RoadEdges.java"
TARGET = arrival_why.REPO / "build/districtRoad/java/dev/afreach"
CONSTRUCTOR = ("RoadShape() {}",)
OPENED = ("enum Guess {", "static final class Piece {", "final Map<RoadShape.Run, Piece> rows = ", "RoadEdges(RoadShape road) {", "List<String> explain(")


def opened(text, members):
    for member in members:
        if text.count("    private " + member) != 1:
            raise ValueError(f"The source has changed. Review the copy first: {member}")
        text = text.replace("    private " + member, "    " + member)
    return text


def copies():
    """Name to text. RoadShape is the copy of arrival_edge.py with its constructor opened as well."""
    shape = arrival_edge.derived(arrival_edge.SHAPE.read_text(encoding="utf8"))
    return {"RoadShape.java": opened(shape, CONSTRUCTOR), "RoadEdges.java": opened(EDGES.read_text(encoding="utf8"), OPENED)}


def main(argv):
    if argv != ["prepare"]:
        raise SystemExit(__doc__)
    TARGET.mkdir(parents=True)
    for name, text in copies().items():
        (TARGET / name).write_text(text, encoding="utf8", newline="\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
