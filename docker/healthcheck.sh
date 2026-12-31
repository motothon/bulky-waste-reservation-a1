#!/usr/bin/env bash
# 使い方: healthcheck.sh <port>
# JRE イメージに curl が無いため、bash の /dev/tcp で /actuator/health を問い合わせ、"UP" を確かめる。
set -euo pipefail
port="${1:?port}"
exec 3<>"/dev/tcp/127.0.0.1/${port}"
printf 'GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n' >&3
grep -q '"status":"UP"' <&3
