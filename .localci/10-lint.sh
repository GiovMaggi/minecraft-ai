#!/bin/bash
# localci.containerfile: lint.Containerfile
# localci.timeout: 10m
# Checks the scripts, the bundled files and the project's text.
set -euo pipefail
shellcheck minecraftai.sh build.sh scripts/*.sh scripts/pre-push test/*.sh .localci/*.sh
(cd vendor && sha256sum --quiet -c SHA256SUMS)
(cd vendor && diff <(find . -type f ! -name SHA256SUMS -printf '%P\n' | LC_ALL=C sort) <(cut -c67- SHA256SUMS))
for file in assets/*.json vendor/prism/*.json; do jq empty "$file"; done
version=$(sed -n 's/^VERSION=//p' minecraftai.sh)
grep -q "Version = '$version'" minecraftai.ps1
grep -q "VERSION = \"$version\"" src/mcai/Main.java
# The bot may only ever be reachable from this computer.
[ "$(jq -r .api.bindAddress assets/mindcraft.json)" = 127.0.0.1 ]
# No personal data, no secrets, no Windows line ends.
if grep -rnIP '/home/(?!tester)[a-z]+/|C:\\Users\\[A-Za-z]|gh[pousr]_[A-Za-z0-9]{20}|sk-[A-Za-z0-9-]{20}|BEGIN [A-Z ]*PRIVATE KEY' . --exclude-dir=.git --exclude-dir=licenses --exclude=10-lint.sh; then
  echo "Personal data or a secret in the project"; exit 1
fi
if grep -rlI $'\r' . --exclude-dir=.git --exclude-dir=licenses; then echo "Windows line ends"; exit 1; fi
echo "Everything is in order"
