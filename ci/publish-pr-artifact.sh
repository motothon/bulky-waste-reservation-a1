#!/usr/bin/env bash
# 単一の .html / .md を PR の Artifacts タブへ公開する（GitHub Pull Request Artifacts, 公開プレビューの REST API）。
# PUT /repos/{owner}/{repo}/pulls/{pull_number}/artifacts/{name} に JSON {"type","body","commit_oid"} を送る。
# 使い方: GH_TOKEN=... PR=<番号> HEAD_SHA=<コミット> publish-pr-artifact.sh <file>...
set -uo pipefail
status=0
for f in "$@"; do
  [ -f "$f" ] || { echo "skip: $f が無い"; continue; }
  name="$(basename "$f")"
  case "$f" in
    *.html) type=embedded_html ;;
    *) type=generic ;;
  esac
  python3 - "$f" "$type" "${HEAD_SHA:-}" > /tmp/pr-artifact.json <<'PY'
import json, sys
path, kind, sha = sys.argv[1], sys.argv[2], sys.argv[3]
payload = {"type": kind, "body": open(path, encoding="utf-8").read()}
if sha:
    payload["commit_oid"] = sha
print(json.dumps(payload))
PY
  if gh api --method PUT "repos/${GITHUB_REPOSITORY}/pulls/${PR}/artifacts/${name}" \
      -H "Accept: application/vnd.github+json" -H "X-GitHub-Api-Version: 2026-03-10" \
      --input /tmp/pr-artifact.json --jq '"公開しました: \(.name // "'"$name"'")"'; then
    :
  else
    status=1
  fi
done
exit $status
