#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
gretl_home="${GRETL_HOME:-$PWD/build/gretl}"
gretl="$gretl_home/bin/gretl"
lib="$gretl_home/lib/*"
[[ -x "$gretl" ]] || { echo "Missing $gretl. Run ./gradlew installGretl first." >&2; exit 1; }

mkdir -p build
out=$(mktemp -d "$PWD/build/m1.XXXXXX")
echo "Model reports and transfer: $out"
java -cp "$lib" ch.interlis.ili2c.Main --ilidirs model model/SO_AGI_Legal_20261222.ili
java -cp "$lib" tests/model/ModelChecks.java > "$out/model.log" 2>&1 || {
    tail -15 "$out/model.log" >&2
    exit 1
}
grep '^Model checks passed' "$out/model.log"

M1_PASS=$(openssl rand -hex 24)
export M1_PASS
container=$(POSTGRES_PASSWORD="$M1_PASS" docker run --rm -d \
    -p 127.0.0.1::5432 -e POSTGRES_PASSWORD -e POSTGRES_DB=m1 sogis/postgis:16-3.4)
trap 'docker rm -f "$container" >/dev/null 2>&1 || true' EXIT
for ((attempt=0; attempt<90; attempt++)); do
    if docker exec "$container" pg_isready -q -h 127.0.0.1 -U postgres -d m1; then break; fi
    sleep 1
done
docker exec "$container" psql -X -U postgres -d m1 -v ON_ERROR_STOP=1 \
    -c 'CREATE EXTENSION IF NOT EXISTS "uuid-ossp"'
port=$(docker port "$container" 5432/tcp)
sed "s/127.0.0.1:5432/$port/" tests/model/runtime.example.json > "$out/runtime.json"
"$gretl" run tests/model/job.groovy --config "$out/runtime.json" \
    --param dbSchema=m1_demo --param transfer="$out/all.xtf" > "$out/job.log" 2>&1 || {
    grep -E 'ERROR |Message:|Cause:' "$out/job.log" | cut -c1-400 | tail -15 >&2
    exit 1
}
tail -1 "$out/job.log"
