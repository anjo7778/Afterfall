#!/usr/bin/env bash
# Run from a disposable checkout. The client creates a unique save in build/alpha1ClientCheck.
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
set -eu -o pipefail
mkdir -p build/alpha1ClientCheck/config
printf '%s\n' 'alpha1Outbreak = true' 'infection = true' > build/alpha1ClientCheck/config/afterfall-common.toml
printf '%s\n' 'onboardAccessibility:false' 'tutorialStep:none' 'pauseOnLostFocus:false' 'renderDistance:4' 'simulationDistance:5' 'enableVsync:false' > build/alpha1ClientCheck/options.txt
xvfb-run -a ./gradlew runClient -Palpha1ClientCheck "$@" --no-daemon --no-configuration-cache | tee build/alpha1-client.log
grep -F 'AF_CLIENT PASS saved and rejoined' build/alpha1-client.log
grep -F 'AF_PROFILE seconds=' build/alpha1-client.log
grep -F 'AF_FIRST_AID retryTicks=' build/alpha1-client.log
grep -F 'AF_RETREAT targets=2' build/alpha1-client.log
grep -F 'AF_PURSUIT targets=2 turns=2 tracked=' build/alpha1-client.log
grep -F 'AF_CRAFT furnace empty,' build/alpha1-client.log
grep -F 'AF_RENEW day=9 crafted=1 left=0' build/alpha1-client.log
grep -F 'AF_RESPAWN healthy, day=9' build/alpha1-client.log
grep -F 'AF_COMBAT wins=2' build/alpha1-client.log
grep -F 'AF_COVER PASS arrivals=2' build/alpha1-client.log
grep -F 'AF_PRESSURE PASS husks=3' build/alpha1-client.log

if [[ ${GITHUB_ACTIONS:-false} == true ]]; then
    xvfb-run -a ./gradlew alpha1DedicatedCheck -Palpha1DedicatedCheck "$@" --no-daemon --no-configuration-cache
fi
