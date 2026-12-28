#!/usr/bin/env bash
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] || exit 2
dst="$GITHUB_WORKSPACE/build/alpha1ClientCheck/mods"
mkdir -p "$dst"
fetch() {
  local file="${1##*/}" tmp="$RUNNER_TEMP/${1##*/}"
  curl --fail --silent --show-error --proto '=https' --retry 2 "https://cdn.modrinth.com/data/$1" -o "$tmp"
  printf '%s  %s\n' "$2" "$tmp" | sha512sum --check
  mv "$tmp" "$dst/$file"
}
fetch Fsvx2bdR/versions/kMBO0X7s/ParCool-1.21.1-4.0.2.0.jar 9616bfac6f6385dbb4de46a2db1d0220911cf066559f10aa89b8391412dae9a15faa505626198981233dafd4dd7a37845003143b94eb618ca15643ea33b4fc9b
fetch qyVF9oeo/versions/FzWntP3D/sound-physics-remastered-neoforge-1.21.1-1.5.5.jar 970410d5b9eeaf2f821c5656a7ccd546c3bc8f84b914e8f502e7e71d4ee1ab4f527c12e13398508b75cdd78cf4ce457ff751651330c330e344d74c947bdf9567
