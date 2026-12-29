#!/usr/bin/env bash
# Hosted runners only, in a new checkout, without arguments. One disposable save, four game processes:
# 1 to 3 the unchanged exploration check, alpha3-explore-places.sh. Its saves are then read for rooms, caves and structures.
# 4 the first night in the explored city, with natural spawning. See city_night_check.py.
# Exit 1 one of the three verdicts is a failure or possible damage, 2 one is incomplete, else the exit of the exploration check.
# No exit is a release or an adoption. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
root=build/alpha3Explore
out=build/alpha3-city-night
explored=0 rooms=0 night=0 client=0
bash tools/alpha3-explore-places.sh || explored=$?
python3 -B tools/alpha3/explore_rooms.py "$root" 2>&1 | tee "$out-rooms.txt" || rooms=$?
if [[ -f $root/copies/3/level.dat ]]; then
    export ORG_GRADLE_PROJECT_neo_version=21.1.262 LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
    xvfb-run -a ./gradlew -I tools/alpha3-city-night.init.gradle runClient --no-daemon --no-configuration-cache \
        > "$out.log" 2>&1 || client=$?
    mv "$root/logs/latest.log" "$root/logs/part4.log" || true
    grep -a -E 'AF_ZCT_(SAVE|NIGHT|TRACE)' "$out.log" || true # The population lines are long. The report sums them up.
    if [[ $client != 0 ]]; then tail -n 70 "$out.log" | cut -c 1-1000; fi
    python3 -B tools/alpha3/city_night_check.py "$root" --exit "$client" 2>&1 | tee "$out-report.txt" || night=$?
else
    echo 'INCOMPLETE The exploration left no third copy, so the night was not started' | tee "$out-report.txt"
    night=2
fi
echo "Processors: $(nproc). Exits: exploration $explored, rooms $rooms, night $night" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The reports only, no world data or files.
    { echo '```text'; cat "$out-rooms.txt" "$out-report.txt" | head -c 900000; echo '```'; } >> "$GITHUB_STEP_SUMMARY" || true
fi
for code in 1 2; do
    if [[ $explored == "$code" || $rooms == "$code" || $night == "$code" ]]; then exit "$code"; fi
done
exit "$explored"
