"""Review-only synthetic checks. No observer entry point, game, event bus, adapter or world."""
import ast
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


JAVA = "106bb8005ae06387428307078bc55af9d5d9506dc9bd970efe51da5b790d6bec"
PYTHON = "facaa57fd6431801eebe98a397bc3df1e230711356919b8d61130c59c95205e7"
TEMPLATE = "55498716b378ae7e87faa0a13a8cb7e5d8043f9ca9744e543d1356c4f109ccb3"
LEFT = "X GRAY LIGHT_GRAY ANDESITE PLANKS STONE"
RIGHT = "X GRAY PLANKS STONE LIGHT_GRAY ANDESITE"
REASONS = ("UNSHARED", "OTHER_Y", "OFF_RING", "UNBOUND", "NO_ROW",
           "INVALID_ROW", "UNAVAILABLE", "CHANGED", "SPLIT_START")
stage = "host"
checks = 0


def require(ok):
    if not ok:
        raise ValueError()


def pinned(path, digest):
    require(path.is_file() and not path.is_symlink() and path.resolve() == path)
    raw = path.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == digest)
    return raw.decode("utf-8")


def java_cases(source, template):
    global stage
    stage = "selection"
    lines = source.splitlines()
    spans = ((182, 183), (203, 290), (362, 496))
    selected = "\n".join("\n".join(lines[a-1:b]) for a, b in spans)
    for token in ("record Start(", "enum Across {", "static EdgeEvidence edgeAt(",
                  "static void resolve(", "class Trace {", "static void edgeCounts()"):
        require(selected.count(token) == 1)
    require(template.count("@@OBSERVER@@") == 1)
    jdk = Path(os.environ["JAVA_HOME"]) / "bin"
    env = {k: os.environ[k] for k in ("GITHUB_ACTIONS", "RUNNER_ENVIRONMENT")}
    env["LANG"] = "C.UTF-8"
    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"], prefix="edge-unit-") as folder:
        root = Path(folder).resolve()
        env["HOME"] = str(root)
        classes = root / "classes"
        classes.mkdir()
        unit = root / "BirthEdgeCases.java"
        unit.write_text(template.replace("@@OBSERVER@@", selected), encoding="utf-8", newline="\n")

        def invoke(tool, *args):
            return subprocess.run([jdk/tool, *args], env=env, cwd=root, timeout=45,
                                  stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)

        stage = "jdk"
        version = invoke("javac", "-version")
        require(version.returncode == 0 and re.match(rb"javac 21(?:\.|\s)", version.stdout))
        stage = "compile"
        built = invoke("javac", "--release", "21", "-proc:none", "-g:none", "-encoding", "UTF-8",
                       "-classpath", classes, "-d", classes, unit)
        require(built.returncode == 0)
        stage = "observer"
        result = invoke("java", "-Xmx128m", "-cp", classes, "BirthEdgeCases")
        if result.returncode:
            label = re.fullmatch(rb"EDGE_UNIT_HOLD ([A-Za-z0-9_-]{1,60})\n", result.stdout)
            if label:
                stage = "observer-" + label[1].decode("ascii")
            raise ValueError()
        require(result.stdout == b"EDGE_UNIT_OK cases=62\n")
    print("EDGE_QA Java cases=62", flush=True)


def functions(source):
    # The rest of the donor, including its client entry point, is never imported or executed.
    wanted = ["require", "edge_summary", "assess"]
    nodes = [node for node in ast.parse(source).body if isinstance(node, ast.FunctionDef) and node.name in wanted]
    require([n.name for n in nodes] == wanted)
    scope = {"re": re, "json": json}
    exec(compile(ast.Module(body=nodes, type_ignores=[]), "<reviewed-functions>", "exec"), scope)
    return scope["edge_summary"], scope["assess"]


def case(label):
    global checks, stage
    checks += 1
    stage = label


def counters(parse):
    def allowed(name, rows, totals, live=1, shared=1, floors=None, qualified=1):
        case(name)
        result = parse(rows, live, shared, {"GRAY": shared} if floors is None else floors, qualified, {"GRAY": qualified})
        require((result["context"], result["dry_shared_sun"]) == totals)
        return result["groups"]

    def denied(name, rows, live=1, shared=1, qualified=1):
        case(name)
        try:
            parse(rows, live, shared, {"GRAY": shared}, qualified, {"GRAY": qualified})
        except SystemExit:
            return
        raise ValueError()

    require(allowed("empty", [], (0, 0), 0, 0, qualified=0) == {})
    require(allowed("maximum", [f"EDGE {LEFT} 12 10"], (12, 10), 12, 12, qualified=10) == {LEFT: [12, 10]})
    pair = allowed("separate-sides", [f"EDGE {LEFT} 1 1", f"EDGE {RIGHT} 1 0"], (2, 1), 2, 2)
    require(pair == {LEFT: [1, 1], RIGHT: [1, 0]})
    for way in ("X", "Z", "XZ", "X_NEG_Z"):
        key = way + LEFT[1:]
        require(allowed("axis-" + way, [f"EDGE {key} 1 0"], (1, 0), qualified=0) == {key: [1, 0]})
    for reason in REASONS:
        shared = int(reason != "UNSHARED")
        require(allowed("reject-" + reason, [f"EDGE {reason} 1 0"], (0, 0),
                        shared=shared, qualified=0) == {reason: [1, 0]})
        denied("sun-" + reason, [f"EDGE {reason} 1 1"], shared=shared, qualified=shared)
    for name, value in (
        ("zero-births", "0 0"), ("negative", "-1 0"), ("too-many", "13 0"),
        ("leading-zero", "01 0"), ("bad-sunny", "1 01"), ("sun-above-total", "1 2"),
        ("signed", "1 +1"), ("fraction", "1 0.5"), ("missing", "1"), ("trailing", "1 0 0"),
        ("spacing", "1  0"), ("tab", "1\t0"), ("non-ascii", "1 \u0660"),
    ):
        denied(name, [f"EDGE {LEFT} {value}"])
    for name, key in (
        ("direction", "NEG_X" + LEFT[1:]), ("short", LEFT.rsplit(" ", 1)[0]),
        ("extra", LEFT + " STONE"), ("unknown-material", LEFT.replace("PLANKS", "WOOD")),
        ("wrong-floor", LEFT.replace(" GRAY ", " STONE ")), ("unknown-rejection", "UNKNOWN"),
    ):
        denied(name, [f"EDGE {key} 1 0"])
    denied("duplicate", [f"EDGE {LEFT} 1 0", f"EDGE {LEFT} 1 1"], 2, 2)
    denied("duplicate-rejection", ["EDGE NO_ROW 1 0"] * 2, 2, 2)
    denied("missing-group", [])
    denied("excess-group", ["EDGE CHANGED 1 0", "EDGE NO_ROW 1 0"])
    denied("unshared-short", ["EDGE NO_ROW 1 0"], shared=0, qualified=0)
    denied("unshared-excess", ["EDGE UNSHARED 1 0"])
    denied("global-sun", [f"EDGE {LEFT} 1 1"], qualified=0)
    case("cumulative-floor")
    try:
        parse([f"EDGE {LEFT} 1 0", f"EDGE {RIGHT} 1 0"], 2, 2, {"GRAY": 1, "STONE": 1}, 1, {"GRAY": 1})
    except SystemExit:
        return
    raise ValueError()


def body(ground="GRAY", route="DRY", shared=1, visitor=0, sun=210, best=None, fire=0, sensitive=0):
    return ground, route, shared, visitor, sun, sun if best is None else best, fire, sensitive


def transcript(bodies, edges):
    records = ["READY 2"]
    for i in range(12):
        state = "1 1 LIVE" if i < len(bodies) else "0 0 NO_FINALIST"
        records.append(f"SLOT {i} {100*(i+1)} 0 0 {state} 0")
    for i, (floor, route, common, visit, sun, best, fire, sensitive) in enumerate(bodies):
        records += [f"BIRTH {i} {max(1, common)} {common} {floor} {route} {visit} {sun}",
                    f"LIGHT {i} {1110 - 100*i} 1 1 {best} {fire} {sensitive} 0 0 0 0"]
    records.extend("EDGE " + row for row in edges)
    records.append(f"END 1111 {len(bodies)}")
    return "\n".join("AF_OPEN " + row for row in records) + "\nAll dimensions are saved\nAF_OPEN CLOSED\n"


def assess_cases(assess):
    def read(log, expected_error=None):
        sink = io.StringIO()
        with contextlib.redirect_stdout(sink):
            try:
                assess(log)
            except SystemExit as stopped:
                if expected_error is not None:
                    require(stopped.code == expected_error)
                return False, sink.getvalue().splitlines()
        return True, sink.getvalue().splitlines()

    def observation(name, bodies, rows, status, context, protected, visitors=0):
        case(name)
        passed, lines = read(transcript(bodies, rows))
        require(passed == (status == "district_witness"))
        require(len(lines) == 2 + int(passed))
        require(lines[0].startswith("AF_EDGE_COUNTS ") and lines[1].startswith("AF_DISTRICT_SUMMARY "))
        edge = json.loads(lines[0].split(" ", 1)[1])
        district = json.loads(lines[1].split(" ", 1)[1])
        require(edge["context"] == context and edge["dry_shared_sun"] == protected)
        require(district["status"] == status and district["incoming_visitors"] == visitors)
        require(not passed or lines[2] == "AF_DISTRICT_PASS")
        return district

    district = observation("qualified", [body()], [LEFT + " 1 1"], "district_witness", 1, 1)
    for reason in REASONS[1:]:
        # A binding, ownership or geometry rejection cannot change the district result.
        require(observation("independent-" + reason, [body()], [reason + " 1 0"],
                            "district_witness", 0, 0) == district)
    observation("visitor", [body(shared=0, visitor=1, sun=0, best=210)], ["UNSHARED 1 0"],
                "no_shared_birth", 0, 0, visitors=1)
    observation("split", [body(shared=2, sun=105, best=210)], [LEFT + " 1 0"], "no_shared_sun", 1, 0)
    observation("short", [body(sun=209)], [LEFT + " 1 0"], "no_shared_sun", 1, 0)
    observation("no-route", [body(route="UNKNOWN")], [LEFT + " 1 0"], "no_dry_witness", 1, 0)
    observation("fire", [body(fire=1)], [LEFT + " 1 0"], "unsafe", 1, 0)
    observation("sensitive", [body(sensitive=1)], [LEFT + " 1 0"], "unsafe", 1, 0)
    observation("no-admission", [], [], "no_admissions", 0, 0)
    observation("separate-traces", [body(sun=105), body(sun=105)], [LEFT + " 2 0"], "no_shared_sun", 2, 0)
    good = transcript([body()], [LEFT + " 1 1"])
    for name, log in (
        ("missing-save", good.replace("All dimensions are saved\n", "")),
        ("duplicate-save", good + "All dimensions are saved\n"),
        ("bad-end", good.replace("END 1111 1", "END 1111 0")),
        ("no-edge", transcript([body()], [])),
        ("double-edge", transcript([body(), body()], [LEFT + " 1 0"] * 2)),
        ("mixed-markers", good.replace("AF_OPEN EDGE", "AF_OPEN AF_OPEN EDGE")),
        ("slot-mismatch", good.replace("BIRTH 0", "BIRTH 1")),
        ("false-visitor", good.replace("DRY 0 210", "DRY 1 210")),
        ("borrowed-visitor", transcript([body(shared=0, visitor=1, sun=0, best=210)], [LEFT + " 1 1"])),
        ("false-illumination", transcript([body(sun=209)], [LEFT + " 1 1"])),
        ("false-protected", transcript([body(route="PARTIAL")], [LEFT + " 1 1"])),
    ):
        case(name)
        require(read(log) == (False, []))

    # A protected edge and its eligible dry birth must have the same birth floor.
    # A failure here is intentionally blocking for confidence in the diagnostic counters.
    leaked = []
    for name, bodies, edges in (
        ("floor-route", [body(route="PARTIAL"), body("STONE")], ["NO_ROW 1 0", LEFT + " 1 1"]),
        ("floor-streak", [body(sun=209), body("STONE")], ["NO_ROW 1 0", LEFT + " 1 1"]),
        ("floor-split-groups", [body(), body(sun=209), body("STONE")],
         ["NO_ROW 1 0", LEFT + " 1 1", RIGHT + " 1 1"]),
    ):
        case(name)
        reason = "Protected edges exceed qualifying births on this floor"
        if read(transcript(bodies, edges), expected_error=reason) != (False, []):
            leaked.append(name)
    return leaked


def main():
    global stage
    require(len(sys.argv) == 1 and sys.version_info >= (3, 11) and sys.flags.isolated and sys.dont_write_bytecode)
    env = os.environ
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted")
    require(env.get("RUNNER_OS") == "Linux" and env.get("RUNNER_ARCH") == "X64")
    require(env.get("GITHUB_REPOSITORY") == "anjo7778/Afterfall" and env.get("AF_EDGE_VISIBILITY") == "public")
    require(env.get("GITHUB_RUN_ATTEMPT") == "1" and env.get("GITHUB_EVENT_NAME") == "push")
    require(env.get("GITHUB_REF") == "refs/heads/codex/ci-alpha03-combined")
    stage = "pins"
    folder = Path.cwd() / "tools/alpha1-open-day"
    observer = pinned(folder / "OpenDay.java", JAVA)
    parser = pinned(folder / "observe.py", PYTHON)
    template = pinned(Path(__file__).resolve().with_name("BirthEdgeCases.java.in"), TEMPLATE)
    java_cases(observer, template)
    stage = "parser-selection"
    parse, assess = functions(parser)
    counters(parse)
    leaked = assess_cases(assess)
    stage = "parser-count"
    require(checks == 83)
    if leaked:
        print(f"EDGE_QA parser_cases={checks} matched={checks - len(leaked)} mismatches={len(leaked)}")
        for label in leaked:
            print("EDGE_QA HOLD " + label)
        return 1
    print(f"EDGE_QA SYNTHETIC_OK java=62 parser={checks}")
    return 0


if __name__ == "__main__":
    try:
        result = main()
    except (Exception, SystemExit):
        print("EDGE_QA HOLD " + stage)
        result = 1
    sys.exit(result)
