#!/usr/bin/env bash
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] || exit 2
export LIBGL_ALWAYS_SOFTWARE=true ALSOFT_DRIVERS=null
export AF_PROFILE="${1:?select baseline or optimized}"
case "$AF_PROFILE" in
  baseline) dir=build/alpha1ClientCheck; opts=() ;;
  optimized) dir=build/performanceClientCheck; opts=(-PperformanceCheck) ;;
  *) exit 2 ;;
esac
mkdir -p "$dir/config"
printf '%s\n' 'alpha1Outbreak = true' 'infection = true' > "$dir/config/afterfall-common.toml"
printf '%s\n' 'onboardAccessibility:false' 'tutorialStep:none' 'pauseOnLostFocus:false' 'renderDistance:4' 'simulationDistance:5' 'enableVsync:false' > "$dir/options.txt"
log="build/$AF_PROFILE.log"
timeout --kill-after=20s 6m xvfb-run -a ./gradlew runClient -Palpha1ClientCheck "${opts[@]}" --no-daemon --no-configuration-cache | tee "$log"
for marker in 'AF_CLIENT PASS saved and rejoined' 'AF_PROFILE seconds=' 'AF_OPS PASS' 'AF_ARMOR PASS' 'AF_WORN PASS' 'AF_SCREEN PASS' 'AF_AMMO PASS' 'AF_ROUTE PASS' 'AF_PLANNING chunks=384' 'AF_HUD PASS' 'AF_LOAD reads=128' 'AF_MODELS PASS' 'AF_ROUTE profile=crowd' "AF_PERF $AF_PROFILE verified"; do
  grep -Fq "$marker" "$log" || { echo "Missing check: $marker"; exit 1; }
done
