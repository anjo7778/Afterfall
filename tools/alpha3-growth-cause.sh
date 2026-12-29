#!/usr/bin/env bash
# Hosted runners only, in a new checkout, one mode for each job.
# Usage: alpha3-growth-cause.sh site|plain [folder with the ZCT JAR already downloaded]
# site: the correction. ZCT Cities 0.58.0 alone, the whole site is complete before the restart, and only then the land next to it grows.
# plain: the control. Border 201 as in run 52445956094, without ZCT. No mod file is downloaded.
# Four game processes with one background worker, one chunk at a time, new worlds only: 1 before the pause, 2 the same world reopened
# and the rest generated, 3 all in one go, 4 as 1 and 2 without a restart.
# The exit code of the strict check always wins. Otherwise growth_cause.py decides: 0 all equal, 1 damage or a failed run,
# 2 incomplete, 3 differences remain, 4 the finished site is equal but later chunks are not. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
mode=${1:-}
if [[ $mode != site && $mode != plain ]]; then echo 'Name the mode, site or plain'; exit 1; fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GrowthCause-$mode
out=build/alpha3-growth-cause-$mode
python3 -B tools/alpha3/growth_cause.py prepare --mode "$mode"
if [[ $mode == site ]]; then
    python3 tools/alpha3/vehicle_profile.py "${2:-build/no-jars}" "$root" --download --zct-only
else
    mkdir "$root"
fi
codes=(1 1 1 1)
for part in 1 2 3 4; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-growth-cause.init.gradle -I tools/alpha3-growth-single.init.gradle runClient \
        "-Palpha3GrowthPart=$part" "-Palpha3GrowthMode=$mode" \
        --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_ZCT_(SAVE|GROWTH)' "$out-$part.log" | grep -a -v 'AF_ZCT_GROWTH trace' || true # The trace stays in the log file.
    if [[ $code != 0 ]]; then
        tail -n 70 "$out-$part.log" | cut -c 1-1000
        break # The later parts would not test a finished world.
    fi
    if [[ $part == 1 ]]; then # The game has exited, so the save is complete.
        mkdir "$root/copies"
        cp -r "$root/saves/zct-grown" "$root/copies/1"
    fi
done
strict=0
python3 -B tools/alpha3/growth_cause.py strict "$root" --mode "$mode" --exits "${codes[@]:0:3}" 2>&1 \
    | tee "$out-strict.txt" || strict=$?
result=0
python3 -B tools/alpha3/growth_cause.py judge "$root" --mode "$mode" --exits "${codes[@]}" --list "$out-blocks.tsv" \
    --core "$out-core.tsv" 2>&1 | tee "$out-report.txt" || result=$?
if [[ -f $out-blocks.tsv ]]; then
    python3 -B tools/alpha3/growth_single.py kinds "$out-blocks.tsv" 2>&1 | tee -a "$out-report.txt"
fi
echo "Mode $mode, strict check exit $strict, cause diagnosis exit $result" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # Reports only, no world data or files.
    for name in strict report; do
        { echo '```text'; cat "$out-$name.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
    done
fi
if [[ $strict != 0 ]]; then exit "$strict"; fi
exit "$result"
