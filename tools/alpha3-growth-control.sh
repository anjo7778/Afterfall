#!/usr/bin/env bash
# Hosted runners only, in a new checkout. The load sequence of alpha3-growth-check.sh without ZCT Cities, to see whether
# ordinary Minecraft varies its underground sculk in the same way. No mod file is downloaded.
# Exit 0 sculk varies without ZCT too, 1 damage or a failed run, 2 incomplete evidence, 3 no variation seen in this run.
# No exit of this script changes the verdict on ZCT. Nothing is retried.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
# The run with ZCT used the NeoForge version of gradle.properties.
if [[ -n ${ORG_GRADLE_PROJECT_neo_version:-} ]]; then echo 'Do not set the NeoForge version for the whole job'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
root=build/alpha3GrowthControl
report=build/alpha3-growth-control-report.txt
mkdir -p build
# An earlier Gradle step may have created the empty run folder. A folder with content stays and is refused here.
rmdir "$root" 2>/dev/null || true
mkdir "$root"
python3 -B tools/alpha3/growth_control.py prepare
codes=(1 1 1)
for part in 1 2 3; do
    log=build/alpha3-growth-control-$part.log
    code=0
    xvfb-run -a ./gradlew -I tools/alpha3-growth-control.init.gradle runClient "-Palpha3GrowthPart=$part" \
        --no-daemon --no-configuration-cache > "$log" 2>&1 || code=$?
    codes[part - 1]=$code
    # The next process starts a new latest.log.
    mv "$root/logs/latest.log" "$root/logs/part$part.log" || true
    grep -a -E 'AF_ZCT_(SAVE|GROWTH)' "$log" || true
    if [[ $code != 0 ]]; then
        tail -n 70 "$log"
        break # The later parts would not test a finished world.
    fi
    if [[ $part == 1 ]]; then # The game has exited, so the save is complete.
        mkdir "$root/copies"
        cp -r "$root/saves/zct-grown" "$root/copies/1"
    fi
done
result=0
python3 -B tools/alpha3/growth_control.py judge "$root" --exits "${codes[@]}" 2>&1 | tee "$report" || result=$?
# Shown on the page of the run, so the positions stay without an artifact. The report only, no world data or files.
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then
    { echo '```text'; cat "$report"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
exit "$result"
