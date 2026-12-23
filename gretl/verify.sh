#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${GRETL_HOME:?Set GRETL_HOME to the installed gretl-runtime directory}"
gretl="$GRETL_HOME/bin/gretl"
lib="$GRETL_HOME/lib/*"
[[ -x "$gretl" ]] || { echo "Missing $gretl" >&2; exit 1; }

mkdir -p build
out=$(mktemp -d "$PWD/build/m1.XXXXXX")
echo "M1 reports and transfer: $out"
java -cp "$lib" ch.interlis.ili2c.Main --ilidirs model model/SO_AGI_Legal_20261222.ili
java -cp "$lib" gretl/ModelChecks.java > "$out/model.log" 2>&1 || {
    tail -15 "$out/model.log" >&2
    exit 1
}
grep -E '^(Role key |Model checks passed)' "$out/model.log"

M1_PASS=$(openssl rand -hex 24)
export M1_PASS
container=$(POSTGRES_PASSWORD="$M1_PASS" docker run --rm -d --platform linux/amd64 \
    -p 127.0.0.1::5432 -e POSTGRES_PASSWORD -e POSTGRES_DB=m1 postgis/postgis:18-3.6)
trap 'docker rm -f "$container" >/dev/null 2>&1 || true' EXIT
for ((attempt=0; attempt<90; attempt++)); do
    if docker exec "$container" pg_isready -q -h 127.0.0.1 -U postgres -d m1; then break; fi
    sleep 1
done
docker exec "$container" psql -X -U postgres -d m1 -v ON_ERROR_STOP=1 \
    -c 'CREATE EXTENSION IF NOT EXISTS "uuid-ossp"'
port=$(docker port "$container" 5432/tcp)
sed "s/127.0.0.1:5432/$port/" gretl/runtime.example.json > "$out/runtime.json"
"$gretl" run gretl/job.groovy --config "$out/runtime.json" \
    --param dbSchema=m1_demo --param transfer="$out/all.xtf" > "$out/job.log" 2>&1 || {
    grep -E 'ERROR |Message:|Cause:' "$out/job.log" | cut -c1-400 | tail -15 >&2
    exit 1
}
tail -1 "$out/job.log"
