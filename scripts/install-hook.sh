#!/usr/bin/env bash
# Runs the CI before every push from this clone.
set -euo pipefail
cd "$(dirname "$0")/.."
hooks=$(git rev-parse --git-path hooks)
mkdir -p "$hooks"
if [ -e "$hooks/pre-push" ] && ! cmp -s scripts/pre-push "$hooks/pre-push" && ! grep -q "Install with scripts/install-hook.sh" "$hooks/pre-push"; then
  echo "There is already another pre-push hook: $hooks/pre-push. Combine the two by hand." >&2
  exit 1
fi
install -m 755 scripts/pre-push "$hooks/pre-push"
echo "Installed $hooks/pre-push"
