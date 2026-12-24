#!/usr/bin/env bash
# Packs the files people download. Needs a JDK (jar makes the zip).
set -euo pipefail
cd "$(dirname "$0")/.."
to=$(mkdir -p "${1:?folder}" && cd "$1" && pwd)
version=$(sed -n 's/^VERSION=//p' minecraftai.sh)
name=minecraft-ai-$version
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir "$work/$name"
cp -R minecraft-ai.jar minecraftai.sh minecraftai.ps1 assets vendor LICENSE NOTICE.md README.md "$work/$name/"
chmod -R u=rwX,go=rX "$work/$name"
tar --sort=name --owner=0 --group=0 --numeric-owner --mtime=2026-01-01T00:00:00Z -C "$work" -cf - "$name" | gzip -n9 > "$to/$name.tar.gz"
(cd "$work" && jar --create --no-manifest --date 2026-01-01T00:00:00Z --file "$to/$name.zip" "$name")
echo "Packed $name"
