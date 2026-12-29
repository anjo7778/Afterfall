"""Synthetic observer controls only. Use the isolated public Java source and QA helper template."""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


SOURCE = "8e8e97b24fd93298fd4e9d14dde9cd1306869781ccac3f964b651ed3b73c174b"
HELPERS = "55498716b378ae7e87faa0a13a8cb7e5d8043f9ca9744e543d1356c4f109ccb3"
WINDOW = "00e7aff3f334c8bcf86dbe275215772e46a07a4338696d9af72ce1e560a0f7b7"
CASES = "23c7efa6b8537bba822b2ff5bacd7e4d2f6d6ba0554a3f539ce082a5c24d366e"
stage = "host"


def require(ok):
    if not ok:
        raise ValueError()


def pinned(path, expected):
    require(path.is_file() and path.resolve(strict=True) == path)
    raw = path.read_bytes()
    require(hashlib.sha256(raw).hexdigest() == expected)
    return raw.decode("utf-8")


def once(text, old, new):
    require(text.count(old) == 1)
    return text.replace(old, new, 1)


def fixture(source, template, window, cases):
    # Reuse the public doubles and helper methods only. Exclude the old tests and their entry point.
    prefix, divider, _ = template.partition("    static void geometry() {")
    require(divider and prefix.count("@@OBSERVER@@") == 1)
    prefix = once(prefix, "        bindEdges(world, INDEX);\n", "")
    lines = source.splitlines(keepends=True)

    def part(a, b):
        return "".join(lines[a-1:b])

    observer = part(182, 183) + part(203, 290)
    observer = once(observer, "    interface EdgeIndex {\n",
                    "    interface EdgeIndex {\n        default boolean available() { return true; }\n")
    observer = once(observer, 'if (edges == null) return new EdgeEvidence("UNBOUND");',
                    'if (edges == null || !edges.available()) return new EdgeEvidence("UNBOUND");')

    # Same boundary, owner age and cadence. The fixture supplies the clock and age directly.
    begin = "    private static void beginWindow(long now, int ownerTicks) {\n"
    begin += once(part(354, 356), "owner.tickCount", "ownerTicks")
    require("RoadBirths.take(world, home)" in part(357, 358))
    begin += "            bindEdges(world, new BirthWindow(world, home));\n"
    begin += part(359, 361)
    begin += "        ((BirthWindow) edges).beforeOffer(now);\n"
    begin += part(362, 364)
    # Unmodified resolve, Trace and edgeCounts. No production entry point or external adapter.
    selected = observer + window + begin + part(366, 500)
    return once(prefix, "@@OBSERVER@@", selected) + cases


def main():
    global stage
    require(len(sys.argv) == 1 and sys.flags.isolated and sys.dont_write_bytecode and sys.version_info >= (3, 11))
    env = os.environ
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted")
    require(env.get("RUNNER_OS") == "Linux" and env.get("RUNNER_ARCH") == "X64")
    require(env.get("GITHUB_REPOSITORY") == "anjo7778/Afterfall" and env.get("AF_EDGE_VISIBILITY") == "public")
    require(env.get("GITHUB_REF") == "refs/heads/codex/ci-alpha03-combined")
    require(env.get("GITHUB_RUN_ATTEMPT") == "1" and env.get("GITHUB_EVENT_NAME") == "push")
    stage = "pins"
    temp = Path(env["RUNNER_TEMP"]).resolve(strict=True)
    root = Path.cwd()
    require(root != temp and root.is_relative_to(temp))
    folder = Path(__file__).resolve(strict=True).parent
    source = pinned(root / "tools/alpha1-open-day/OpenDay.java", SOURCE)
    helpers = pinned(root / "tools/alpha03-district-road/BirthEdgeCases.java.in", HELPERS)
    window = pinned(folder / "BirthWindow.java.in", WINDOW)
    cases = pinned(folder / "AvailabilityCases.java.in", CASES)
    stage = "selection"
    text = fixture(source, helpers, window, cases)
    jdk = Path(env["JAVA_HOME"]) / "bin"
    with tempfile.TemporaryDirectory(dir=temp, prefix="window-") as work:
        work = Path(work)
        classes = work / "classes"
        classes.mkdir()
        unit = work / "BirthEdgeCases.java"
        unit.write_text(text, encoding="utf-8", newline="\n")

        def invoke(tool, *args):
            return subprocess.run([jdk / tool, *args], cwd=work, timeout=45, stdin=subprocess.DEVNULL,
                                  stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                  env={"HOME": str(work), "LANG": "C.UTF-8", "GITHUB_ACTIONS": env["GITHUB_ACTIONS"],
                                       "RUNNER_ENVIRONMENT": env["RUNNER_ENVIRONMENT"]})

        stage = "jdk"
        version = invoke("javac", "-version")
        require(version.returncode == 0 and re.match(rb"javac 21(?:\.|\s)", version.stdout))
        stage = "compile"
        compiled = invoke("javac", "--release", "21", "-proc:none", "-g:none", "-encoding", "UTF-8",
                          "-classpath", classes, "-d", classes, unit)
        require(compiled.returncode == 0)
        stage = "controls"
        result = invoke("java", "-Xmx128m", "-cp", classes, "BirthEdgeCases")
        if result.returncode:
            reason = re.fullmatch(rb"WINDOW_HOLD ([a-z-]{1,48})\n", result.stdout)
            if reason:
                stage = "control-" + reason[1].decode("ascii")
            raise ValueError()
        require(result.stdout == b"WINDOW_OK cases=10\n")
    print("AF_WINDOW_SYNTHETIC_OK cases=10 game_launches=0")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        print("AF_WINDOW_HOLD " + stage)
        sys.exit(1)
