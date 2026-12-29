#!/usr/bin/env bash
# Hosted runners only, in a new checkout. Usage: alpha3-same-save.sh [folder with the ZCT JAR already downloaded]
# One new world with ZCT Cities 0.58.0 alone, three game processes: 1 generates the west of Calvale, 2 reopens the world, generates
# the rest, unloads it and loads it again, 3 reopens it. Nothing is compared with another world.
# The exit code is that of same_save_check.py: 0 this check passed, 1 damage or a failed run, 2 incomplete.
# Exit 0 is no release, see the end of the report. Nothing is retried or uploaded.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3SameSave
out=build/alpha3-same-save
python3 -B tools/alpha3/same_save_check.py prepare
python3 tools/alpha3/vehicle_profile.py "${1:-build/no-jars}" "$root" --download --zct-only
codes=(1 1 1)
for part in 1 2 3; do
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-same-save.init.gradle runClient "-Palpha3GrowthPart=$part" \
        --no-daemon --no-configuration-cache > "$out-$part.log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_ZCT_(SAVE|GROWTH)' "$out-$part.log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "$out-$part.log" | cut -c 1-1000
        break # The later parts would not test a finished world.
    fi
    if [[ $part != 3 ]]; then # The game has exited, so the save is complete.
        mkdir -p "$root/copies"
        cp -r "$root/saves/zct-same" "$root/copies/$part"
    fi
done
result=0
python3 -B tools/alpha3/same_save_check.py judge "$root" --exits "${codes[@]}" 2>&1 | tee "$out-report.txt" || result=$?
echo "Same save check exit $result" | tee -a "$out-report.txt"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; cat "$out-report.txt"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
