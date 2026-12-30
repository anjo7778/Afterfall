#!/usr/bin/env bash
# Hosted runners only, in a new checkout. Usage: alpha3-worldgen-check.sh guns|fuel|chute
# Repeats an accepted check with the fixes in src/main, switched on by alpha3Worldgen, instead of the trial code.
# Only this checkout's copies of the setup files change. The visits and judges stay as they are, and so do their exits.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
python3 -B - "$1" <<'PY'
import pathlib, sys

def edit(name, *changes):
    path = pathlib.Path("tools", name)
    text = path.read_text(encoding="utf8")
    for old, new in changes:
        if text.count(old) != 1:
            raise SystemExit(f"{name} changed: {old}")
        text = text.replace(old, new)
    path.write_text(text, encoding="utf8")

CONFIG = "config/afterfall-common.toml"
if sys.argv[1] == "guns":  # The accepted check without any stack limit trial. It failed as run 52459342594.
    edit("alpha3-gun-restart.sh", ("\ncodes=(1 1 1)\n",
         f'\nmkdir "$root/config"\necho "alpha3Worldgen = true" > "$root/{CONFIG}"\ncodes=(1 1 1)\n'))
elif sys.argv[1] == "fuel":
    edit("alpha3-state.init.gradle", ("emergencyPersonnel = false\n", "emergencyPersonnel = false\nalpha3Worldgen = true\n"))
    edit("alpha3-state-fuel.init.gradle", ("        project.sourceSets.main.java.srcDir 'src/enginefuel/java'\n", ""),
         ("'EngineFuelSave'", "'EngineFuelKeeper'"))
elif sys.argv[1] == "chute":  # The first game has the option off and must still crash.
    edit("alpha3-chute-guard.init.gradle", ("        if (mode == 'on') project.sourceSets.main.java.srcDir 'src/chuteguard/java'\n", ""),
         ("if (new File(classes, 'ChuteReachGuard.class').isFile() != (mode == 'on'))",
          "if (!new File(classes, 'client/CityChuteGuard.class').isFile() || new File(classes, 'ChuteReachGuard.class').isFile())"),
         ("                new File(root, 'options.txt').text", f"                new File(root, 'config').mkdirs()\n"
          f"                new File(root, '{CONFIG}').text = \"alpha3Worldgen = ${{mode == 'on'}}\\n\"\n"
          "                new File(root, 'options.txt').text"))
else:
    raise SystemExit("Use guns, fuel or chute")
PY
result=0
case $1 in
    guns) bash tools/alpha3-gun-restart.sh || result=$?
        echo "Fresh stacks that got their stored limit: $(cat build/alpha3-gun-restart-?.log | grep -a -c 'AF_STACK_LIMIT stored' || true)"
        grep -a -h -o 'AF_STACK_LIMIT stored.*' build/alpha3-gun-restart-?.log | sort | uniq -c || true ;;
    fuel) bash tools/alpha3-state-fuel-check.sh || result=$? ;;
    chute) bash tools/alpha3-chute-guard.sh || result=$? ;;
esac
echo "WORLDGEN CHECK $1 exit $result"
exit "$result"
