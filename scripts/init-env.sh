#!/usr/bin/env bash
# 秘密の値を乱数で作り、コミットしないファイル .env に書き出す（既にあれば何もしない）。
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -f .env ]; then
  echo ".env は既にあります（変更しません）"
  exit 0
fi
rand() { openssl rand -hex 24; }
umask 077
{
  echo "POSTGRES_PASSWORD=$(rand)"
  echo "PAYMENT_WEBHOOK_SECRET=$(rand)"
  echo "INITIAL_ACCOUNT_PASSWORD=$(rand)"
  echo "APP_CLOCK_START_AT="
  echo "APP_CLOCK_FROZEN=false"
} > .env
echo ".env を作りました（コミット対象外）"
