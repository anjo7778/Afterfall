#!/usr/bin/env bash
# Hosted runners only, in a separate job and new checkout. The packaged chute guard trial once more, now with all nine mods of
# the ZCT profile: three chunk replacements within one tick and one trip to the Nether, in a new flat world of its own.
# No ZCT building is visited or changed. Guard, rules and judge are the submitted ones. The check is a copy that can also start
# from ZCT's first-run screen, see chute_full_fixture.py.
# Needs build-inputs/tacz.jar and build-inputs/lrtactical.jar, see docs/ALPHA3_TACZ_SETUP.md. Both are verified here.
# Never upload, install or publish a JAR of this script.
# Exit 0 pass, 1 failure, 2 not tried or evidence missing, 5 no proof that the game used the JAR.
set -eu -o pipefail
if [[ ${GITHUB_ACTIONS:-false} != true || ${RUNNER_ENVIRONMENT:-} != github-hosted ]]; then
    echo 'Run this on a GitHub-hosted runner only'; exit 1
fi
if [[ -n $(git status --porcelain --untracked-files=all -- src build.gradle gradle.properties LICENSE) ]]; then
    echo 'The sources differ from the commit'; exit 1
fi
root=build/alpha3ChutePack
work=build/alpha3-chute-pack
other=build/alpha3-chute-full
if [[ -e $root || -e $work || -e $other ]] || compgen -G 'build/libs/*' > /dev/null; then echo 'Start from a new checkout'; exit 1; fi
tacz=b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1
lrtactical=f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a
sha256sum -c - <<< "$tacz  build-inputs/tacz.jar"
sha512sum -c - <<< "$lrtactical  build-inputs/lrtactical.jar"
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
export ORG_GRADLE_PROJECT_neo_version=21.1.262 # As in the earlier chute and gun trials.
mkdir -p "$work"

flags=(--no-daemon --no-configuration-cache)
python3 -B tools/alpha3/chute_full_fixture.py
# The order matters, see alpha3-chute-full.init.gradle and alpha3-chute-full-fixture.init.gradle.
pack=(-I tools/alpha3-chute-full.init.gradle -I tools/alpha3-chute-pack.init.gradle
    -I tools/alpha3-chute-full-fixture.init.gradle -PchuteGuard=on)
./gradlew "${pack[@]}" jar "${flags[@]}"
jars=(build/libs/*-chute-guard-on.jar)
if [[ ${#jars[@]} != 1 || ! -f ${jars[0]} ]]; then echo 'Expected exactly one opt-in JAR'; exit 1; fi
./gradlew "${pack[@]}" -PchuteCheck=on compileJava "${flags[@]}"
python3 -B tools/alpha3/chute_pack_jar.py trial "${jars[0]}" build/classes/java/main "$work/afterfall-chute-pack-trial.jar"

python3 -B tools/alpha3/vehicle_profile.py build/no-jars "$other" --download --simulated
cp build-inputs/tacz.jar build-inputs/lrtactical.jar "$other/mods/"
mkdir -p "$root/mods"
cp "$other/mods/create-1.21.1-6.0.10.jar" "$root/mods/"
log=$work/full-client.log
report=$work/full-report.txt
client=0
xvfb-run -a ./gradlew "${pack[@]}" -PchuteCheck=on runClient "${flags[@]}" > "$log" 2>&1 || client=$?
grep -a -E 'AF_CHUTE_(PACK|GUARD)' "$log" || true
if [[ $client != 0 ]]; then tail -n 70 "$log"; fi
# All three are always reported.
echo 'This game had all nine mods of the ZCT profile. The judge still says "Create alone", because it is unchanged' | tee "$report"
# The first screen, and the reason if the check stopped itself. For reading only, the judge decides.
grep -a -o -E 'AF_CHUTE_PACK (start|failed) .*' "$log" | sort -u | tee -a "$report" || true
result=0
python3 -B tools/alpha3/chute_pack_check.py "$log" "$client" 2>&1 | tee -a "$report" || result=$?
origin=0
python3 -B tools/alpha3/chute_pack_jar.py origin "$root/logs/latest.log" 2>&1 | tee -a "$report" || origin=$?
profile=0 # The pinned files, and ZCT's settings file, which exists only if ZCT was really loaded.
python3 -B tools/alpha3/profile_check.py "$root" --extra "tacz.jar=$tacz" --extra "lrtactical.jar=$lrtactical" \
    --own afterfall-chute-pack-trial.jar 2>&1 | tee -a "$report" || profile=$?
echo "Judge exit $result, origin exit $origin, profile exit $profile" | tee -a "$report"
if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then # The report only, no world data or files.
    { echo '```text'; cat "$report"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
for code in "$result" "$origin" "$profile"; do
    if [[ $code != 0 ]]; then exit "$code"; fi
done
