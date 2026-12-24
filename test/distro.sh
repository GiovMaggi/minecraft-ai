#!/usr/bin/env bash
# The whole run on one Linux distribution, as a normal user, from the files people download.
set -euo pipefail
# shellcheck disable=SC1091 # only there when it runs
. /etc/os-release
echo "Testing on $PRETTY_NAME"
useradd -m tester
cp -R "$LOCALCI_ARTIFACTS/release" "$LOCALCI_ARTIFACTS/classes" minecraftai.sh /home/tester/
chown -R tester: /home/tester
release=/home/tester/release
classes=/home/tester/classes
# shellcheck disable=SC2016 # expands in the inner shell
as() { chroot --userspec=tester:tester / env HOME=/home/tester USER=tester sh -c 'cd "$HOME" && exec env "$@"' sh "$@"; } # in every image, unlike su and runuser

echo "== refuses to run as root"
if sh minecraftai.sh version >/tmp/root.txt 2>&1; then echo "it ran as root"; exit 1; fi
grep -q "not as root" /tmp/root.txt

echo "== the one-line command, from the downloads alone"
cd /home/tester
# shellcheck disable=SC2002 # the pipe is the point: this is how people run it
cat minecraftai.sh | as MINECRAFT_AI_ASSETS="file://$release" sh -s -- version | tee /tmp/piped.txt
grep -q '^minecraft-ai [0-9]' /tmp/piped.txt
# Without a terminal it must explain itself instead of hanging.
# shellcheck disable=SC2002
cat minecraftai.sh | as MINECRAFT_AI_ASSETS="file://$release" timeout 60 sh >/tmp/noprism.txt 2>&1 </dev/stdin && exit 1
grep -q "Prism Launcher was not found" /tmp/noprism.txt

echo "== named commands on PATH"
as SHELL=/bin/bash MINECRAFT_AI_ASSETS="file://$release" sh minecraftai.sh install
as bash -ic 'minecraftai version' 2>/dev/null | grep -q '^minecraft-ai '
as SHELL=/bin/bash MINECRAFT_AI_ASSETS="file://$release" sh minecraftai.sh install
[ "$(grep -c '^# Minecraft AI command path$' /home/tester/.bashrc)" -eq 1 ]
as PATH="/home/tester/.local/bin:$PATH" minecraftkill | grep -q 'Nothing is running'
for name in minecraftswitchcodex minecraftswitchclaude; do
  if as PATH="/home/tester/.local/bin:$PATH" "$name" >/tmp/provider.txt; then exit 1; fi
  grep -q 'is not installed or on PATH' /tmp/provider.txt
done


echo "== the whole run"
java=$(echo /home/tester/.local/share/minecraft-ai/java-*/bin/java)
as LC_ALL=C.UTF-8 "$java" -cp "$classes" mcai.EndToEnd /home/tester/.local/share/minecraft-ai/app-* "$release" "$classes"
