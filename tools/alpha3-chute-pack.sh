#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout. Builds Afterfall three times: as usual, with the chute guard
# explicitly off, and with it on. Then one short game with the third JAR and Create 6.0.10 alone, in a new flat world.
# No JAR of this script is a candidate or a release. Never upload, install or publish one.
# Exit 0 pass, 1 failure, 2 the replacement was not tried or evidence is missing, 5 no proof that the game used the JAR.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
main=$(git rev-parse HEAD:src/main)
if [[ $main != 8b3b4e3* ]]; then echo "Unexpected src/main tree $main"; exit 1; fi
if [[ -n $(git status --porcelain --untracked-files=all -- src build.gradle gradle.properties LICENSE) ]]; then
    echo 'The sources differ from the commit'; exit 1
fi
root=build/alpha3ChutePack
work=build/alpha3-chute-pack
if [[ -e $root || -e $work ]] || compgen -G 'build/libs/*' > /dev/null; then echo 'Start from a new checkout'; exit 1; fi
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # As in the earlier chute trials.
mkdir -p "$work"

only() { # Prints the single file that matches.
    if [[ $# != 1 || ! -f $1 ]]; then echo "Expected exactly one JAR, found: $*" >&2; return 1; fi
    echo "$1"
}
flags=(--no-daemon --no-configuration-cache)
pack=(-I tools/alpha3-chute-pack.init.gradle)
# The ordinary build comes first and without the init script, exactly as anyone would run it.
./gradlew jar "${flags[@]}"
default=$(only build/libs/*.jar)
./gradlew "${pack[@]}" -PchuteGuard=off jar "${flags[@]}"
off=$(only build/libs/*-chute-guard-off.jar)
./gradlew "${pack[@]}" -PchuteGuard=on jar "${flags[@]}"
on=$(only build/libs/*-chute-guard-on.jar)

report=$work/report.txt
summary() { # The report only, no world data or files.
    if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then { echo '```text'; cat "$report"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"; fi
}
trap summary EXIT
{
    echo "Commit $(git rev-parse HEAD), src/main $main"
    sha256sum "$default" "$off" "$on"
    python3 -B tools/alpha3/chute_pack_jar.py compare "$default" "$off" "$on"
} 2>&1 | tee "$report"

./gradlew "${pack[@]}" -PchuteGuard=on -PchuteCheck=on compileJava "${flags[@]}"
python3 -B tools/alpha3/chute_pack_jar.py trial "$on" build/classes/java/main "$work/afterfall-chute-pack-trial.jar" 2>&1 \
    | tee -a "$report"
python3 -B tools/alpha3/chute_guard_check.py stage "$root"
client=0
xvfb-run -a ./gradlew "${pack[@]}" -PchuteGuard=on -PchuteCheck=on runClient "${flags[@]}" > "$work/client.log" 2>&1 || client=$?
grep -a -E 'AF_CHUTE_(PACK|GUARD)' "$work/client.log" || true
if [[ $client != 0 ]]; then tail -n 70 "$work/client.log"; fi
# Both are always reported.
result=0
python3 -B tools/alpha3/chute_pack_check.py "$work/client.log" "$client" 2>&1 | tee -a "$report" || result=$?
origin=0
python3 -B tools/alpha3/chute_pack_jar.py origin "$root/logs/latest.log" 2>&1 | tee -a "$report" || origin=$?
echo "Judge exit $result, origin exit $origin" | tee -a "$report"
if [[ $result != 0 ]]; then exit "$result"; fi
exit "$origin"
