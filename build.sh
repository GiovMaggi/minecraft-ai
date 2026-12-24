#!/usr/bin/env bash
# Builds minecraft-ai.jar. The result is the same byte for byte on every computer with JDK 25.
set -euo pipefail
cd "$(dirname "$0")"
out=${1:-minecraft-ai.jar}
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
javac --release 25 -encoding UTF-8 -Xlint:all -Werror -g:none -d "$work" src/mcai/*.java
jar --create --file "$out" --main-class mcai.Main --date 2026-01-01T00:00:00Z -C "$work" mcai
echo "Built $out"
