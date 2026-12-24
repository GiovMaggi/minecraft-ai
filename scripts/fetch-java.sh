#!/usr/bin/env bash
# Puts the two Java downloads of the release into a folder. Uses this project's own release, or
# Adoptium (where they come from) while there is no release yet. Checks them either way.
set -euo pipefail
cd "$(dirname "$0")/.."
to=${1:?folder}
mkdir -p "$to"
version=$(sed -n 's/^VERSION=//p' minecraftai.sh)
own=https://github.com/GiovMaggi/minecraft-ai/releases/download/v$version
origin=https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2
linux=$(sed -n 's/^JAVA_FILE=//p' minecraftai.sh)
linux_sum=$(sed -n 's/^JAVA_SHA256=//p' minecraftai.sh)
windows=$(sed -n "s/^ *\$JavaFile = '\(.*\)'.*/\1/p" minecraftai.ps1)
windows_sum=$(sed -n "s/^ *\$JavaSha256 = '\(.*\)'.*/\1/p" minecraftai.ps1)
get() { # file sum
  if ! printf '%s  %s\n' "$2" "$to/$1" | sha256sum -c - >/dev/null 2>&1; then
    curl -fsSL --retry 3 -o "$to/$1.part" "$own/$1" || curl -fsSL --retry 3 -o "$to/$1.part" "$origin/$1"
    mv "$to/$1.part" "$to/$1"
  fi
  printf '%s  %s\n' "$2" "$to/$1" | sha256sum -c -
}
get "$linux" "$linux_sum"
get "$windows" "$windows_sum"
