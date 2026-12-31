#!/usr/bin/env bash
# 単一の .html を PR の Artifacts タブへ公開する（GitHub Pull Request Artifacts）。
# 使い方: GH_TOKEN=... PR=<番号> publish-pr-artifact.sh <file>...
set -uo pipefail
status=0
for f in "$@"; do
  [ -f "$f" ] || { echo "skip: $f が無い"; continue; }
  name="$(basename "$f")"
  if gh pr-artifact --help >/dev/null 2>&1; then
    gh pr-artifact publish "$PR" "$f" --name "$name" || status=1
  else
    gh api --method PUT "repos/${GITHUB_REPOSITORY}/pulls/${PR}/artifacts/${name}" \
      -H "Content-Type: text/html; charset=utf-8" --input "$f" || status=1
  fi
done
exit $status
