#!/usr/bin/env bash
# Hosted runners only, in a new checkout, one mode for each job.
# Usage: alpha3-growth-order.sh batch|serial [folder with the ZCT JAR already downloaded]
# Does the restart or the order of generation change the world? Four game processes with ZCT Cities 0.58.0 alone, new worlds only:
# 1 the west of the site, 2 the same world reopened and the rest generated, 3 all at once, 4 west, pause and rest without a restart.
# batch requests chunks as the growth check does. serial requests one chunk at a time and is a trial of a mitigation.
# The exit code of the unchanged strict check always wins. Otherwise growth_order.py decides: 0 explained or equal, 1 damage or a
# failed run, 2 incomplete, 3 differences remain. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
mode=${1:-}
if [[ $mode != batch && $mode != serial ]]; then echo 'Name the mode, batch or serial'; exit 1; fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GrowthOrder-$mode
out=build/alpha3-growth-order-$mode
python3 -B tools/alpha3/growth_order.py prepare
python3 tools/alpha3/vehicle_profile.py "${2:-build/no-jars}" "$root" --download --zct-only
codes=(1 1 1 1)
for part in 1 2 3 4; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-growth-order.init.gradle runClient "-Palpha3GrowthPart=$part" "-Palpha3GrowthOrder=$mode" \
        --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_ZCT_(SAVE|GROWTH)' "$out-$part.log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "$out-$part.log"
        break # The later parts would not test a finished world.
    fi
    if [[ $part == 1 ]]; then # The game has exited, so the save is complete.
        mkdir "$root/copies"
        cp -r "$root/saves/zct-grown" "$root/copies/1"
    fi
done
strict=0
python3 -B tools/alpha3/growth_check.py "$root" --exits "${codes[@]:0:3}" 2>&1 | tee "$out-strict.txt" || strict=$?
result=0
python3 -B tools/alpha3/growth_order.py judge "$root" --exits "${codes[@]}" --mode "$mode" --list "$out-blocks.tsv" 2>&1 \
    | tee "$out-report.txt" || result=$?
echo "Strict growth check exit $strict, order diagnosis exit $result" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # Reports only, no world data or files.
    for name in strict report; do
        { echo '```text'; cat "$out-$name.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
    done
fi
if [[ $strict != 0 ]]; then exit "$strict"; fi
exit "$result"
