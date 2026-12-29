#!/usr/bin/env bash
# Hosted runners only, in a new checkout, one border for each job.
# Usage: alpha3-growth-single.sh 200|201 [folder with the ZCT JAR already downloaded]
# The growth seam trial with one background worker: same fixture, site, order, trace and judge. Do equal runs then give equal worlds?
# Four game processes with ZCT Cities 0.58.0 alone, new worlds only. See alpha3-growth-seam.sh for the four parts.
# The exit code of the strict check always wins, then 1 if a process did not have one worker. Otherwise growth_seam.py decides:
# 0 all 81 chunks and the trace are equal, 1 damage or a failed run, 2 incomplete, 3 differences remain. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
border=${1:-}
if [[ $border != 200 && $border != 201 ]]; then echo 'Name the last column before the pause, 200 or 201'; exit 1; fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GrowthSeam-$border
out=build/alpha3-growth-single-$border
python3 -B tools/alpha3/growth_single.py prepare
python3 tools/alpha3/vehicle_profile.py "${2:-build/no-jars}" "$root" --download --zct-only
codes=(1 1 1 1)
for part in 1 2 3 4; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-growth-seam.init.gradle -I tools/alpha3-growth-single.init.gradle runClient \
        "-Palpha3GrowthPart=$part" "-Palpha3GrowthBorder=$border" \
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
python3 -B tools/alpha3/growth_seam.py strict "$root" --border "$border" --exits "${codes[@]:0:3}" 2>&1 \
    | tee "$out-strict.txt" || strict=$?
workers=0
python3 -B tools/alpha3/growth_single.py workers "$root" 2>&1 | tee "$out-report.txt" || workers=$?
result=0
python3 -B tools/alpha3/growth_seam.py judge "$root" --border "$border" --exits "${codes[@]}" --list "$out-blocks.tsv" \
    --core "$out-core.tsv" 2>&1 | tee -a "$out-report.txt" || result=$?
if [[ -f $out-blocks.tsv ]]; then
    python3 -B tools/alpha3/growth_single.py kinds "$out-blocks.tsv" 2>&1 | tee -a "$out-report.txt"
fi
echo "Strict growth check exit $strict, one worker exit $workers, seam diagnosis exit $result" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # Reports only, no world data or files.
    for name in strict report; do
        { echo '```text'; cat "$out-$name.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
    done
fi
if [[ $strict != 0 ]]; then exit "$strict"; fi
if [[ $workers != 0 ]]; then exit "$workers"; fi
exit "$result"
