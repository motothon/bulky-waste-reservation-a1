#!/usr/bin/env bash
# PR #1 の実験を再現する: 使い捨ての PostgreSQL 19 にマイグレーションを流し、Exp.java を動かす。
set -euo pipefail
cd "$(dirname "$0")/../.."
docker rm -f exp-pg >/dev/null 2>&1 || true
docker run -d --name exp-pg -e POSTGRES_PASSWORD=exp -e POSTGRES_DB=exp -p 25432:5432 postgres:19 >/dev/null
until MSYS_NO_PATHCONV=1 docker exec exp-pg pg_isready -U postgres -d exp >/dev/null 2>&1; do sleep 1; done
sleep 2
for f in app/src/main/resources/db/migration/V*.sql; do MSYS_NO_PATHCONV=1 docker exec -i exp-pg psql -q -v ON_ERROR_STOP=1 -U postgres -d exp < "$f"; done
./mvnw -q -B -pl app dependency:build-classpath -Dmdep.outputFile=target/exp-cp.txt >/dev/null
CP="$(cat app/target/exp-cp.txt)"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
for e in slot event refund; do "$JAVA" -cp "$CP" experiments/pr1/Exp.java "$e"; done
"$JAVA" -Duser.timezone=America/New_York -cp "$CP" experiments/pr1/Exp.java time
docker rm -f exp-pg >/dev/null
