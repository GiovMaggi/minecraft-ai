#!/usr/bin/env bash
# Compiles the tests into the given folder.
set -euo pipefail
cd "$(dirname "$0")/.."
javac --release 25 -encoding UTF-8 -Xlint:all -Werror -d "${1:?folder}" src/mcai/*.java test/*.java
