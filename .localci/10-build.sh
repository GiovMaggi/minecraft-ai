#!/bin/bash
# localci.containerfile: build.Containerfile
# localci.timeout: 15m
# Builds, runs the unit tests, and packs what people download.
set -euo pipefail
./build.sh /tmp/built.jar
cmp /tmp/built.jar minecraft-ai.jar || { echo "minecraft-ai.jar is not what the source builds. Run ./build.sh and commit it."; exit 1; }
mkdir -p "$LOCALCI_ARTIFACTS/classes" "$LOCALCI_ARTIFACTS/release"
test/build.sh "$LOCALCI_ARTIFACTS/classes"
java -cp "$LOCALCI_ARTIFACTS/classes" mcai.UnitTests
scripts/fetch-java.sh /cache/minecraft-ai
cp /cache/minecraft-ai/OpenJDK25U-jre_x64_* "$LOCALCI_ARTIFACTS/release/"
scripts/package.sh "$LOCALCI_ARTIFACTS/release"
ls -l "$LOCALCI_ARTIFACTS/release"
