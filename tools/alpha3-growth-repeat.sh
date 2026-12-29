#!/usr/bin/env bash
# Hosted runners only, in a new checkout. Usage: alpha3-growth-repeat.sh [folder with the ZCT JAR already downloaded]
# The unchanged growth check with ZCT and its complete list of blocks, then one more process: a second world generated at once.
# With it, growth_repeat.py asks for each differing block whether it needs the restart.
# The exit code of the growth check always wins, so a sculk difference still fails this job. Otherwise the diagnosis decides:
# 0 no open place, 1 damage or a failed run, 2 incomplete or nothing to explain, 3 open places. Nothing is retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GrowthCheck
report=build/alpha3-growth-repeat-report.txt
game=0
bash tools/alpha3-growth-complete.sh "$@" || game=$?
if [[ ! -f $root/saves/zct-whole/level.dat ]]; then
    echo 'The growth check did not finish its worlds, so there is nothing to repeat'
    if [[ $game != 0 ]]; then exit "$game"; fi
    exit 2
fi
# The first whole world makes room, because the frozen setup accepts part 3 only without one.
mv "$root/saves/zct-whole" "$root/copies/whole-1"
code=0
xvfb-run -a ./gradlew -I tools/alpha3-growth.init.gradle runClient -Palpha3GrowthPart=3 \
    --no-daemon --no-configuration-cache > build/alpha3-growth-4.log 2>&1 || code=$?
mv "$root/logs/latest.log" "$root/logs/part4.log" || true
grep -a -E 'AF_ZCT_(SAVE|GROWTH)' build/alpha3-growth-4.log || true
if [[ $code != 0 ]]; then tail -n 70 build/alpha3-growth-4.log; fi
result=0
# The report has all counts and a list of limited size. The .tsv file has every place.
python3 -B tools/alpha3/growth_repeat.py "$root" build/alpha3-growth-report.txt --exit "$code" \
    --list build/alpha3-growth-repeat-blocks.tsv 2>&1 | tee "$report" || result=$?
echo "Growth check exit $game, repeat diagnosis exit $result" | tee -a "$report"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; cat "$report"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
if [[ $game != 0 ]]; then exit "$game"; fi
exit "$result"
