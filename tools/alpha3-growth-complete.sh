#!/usr/bin/env bash
# Hosted runners only. Usage: alpha3-growth-complete.sh [folder with the ZCT JAR already downloaded]
# Runs the unchanged growth check, then lists every pair of differing blocks from the same saves.
# The exit code of the growth check always wins. If it passed, 2 means that the list needs a person or is incomplete.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
game=0
bash tools/alpha3-growth-check.sh "$@" || game=$?
pairs=0
python3 -B tools/alpha3/growth_pairs.py build/alpha3GrowthCheck build/alpha3-growth-report.txt 2>&1 \
    | tee build/alpha3-growth-pairs.txt || pairs=$?
echo "Growth check exit $game, block pairs exit $pairs"
# Shown on the page of the run, so the evidence stays without an artifact. Reports only, no world data or files.
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then
    for name in report pairs; do
        if [[ -f build/alpha3-growth-$name.txt ]]; then
            { echo '```text'; cat "build/alpha3-growth-$name.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
        fi
    done
fi
if [[ $game != 0 ]]; then exit "$game"; fi
if [[ $pairs != 0 ]]; then exit 2; fi
