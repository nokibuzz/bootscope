#!/usr/bin/env bash
# Records real Actuator responses from faulty-shop as unit-test fixtures.
# Usage: scripts/record-fixtures.sh <scenario>   (faulty-shop must be running on :8080)
# Scenario names match faulty-shop faults (healthy, deadlock, error-storm, ...). Synthetic data only.
set -euo pipefail
SCENARIO="$1"
BASE="${BASE:-http://localhost:8080}"
OUT="bootscope-core/src/test/resources/fixtures/$SCENARIO"
TMP="$(mktemp)"
mkdir -p "$OUT/metrics"
curl -s "$BASE/actuator/health" > "$OUT/health.json"
curl -s -H 'Accept: application/json' "$BASE/actuator/threaddump" > "$OUT/threaddump.json"
for ep in flyway mappings scheduledtasks info loggers sbom/application env/shop.checkout.timeout-ms env/spring.datasource.password; do
  f=$(printf '%s' "$ep" | tr '/' '_')
  code=$(curl -s -o "$TMP" -w '%{http_code}' "$BASE/actuator/$ep")
  [ "$code" = "200" ] && cp "$TMP" "$OUT/$f.json"
done
# Last 256 KiB of the log file, as Bootscope reads it (HTTP Range).
curl -s -H 'Range: bytes=-262144' "$BASE/actuator/logfile" > "$OUT/logfile.txt" || true
METRICS=(
  "jvm.memory.used?tag=area:heap" "jvm.memory.max?tag=area:heap" "jvm.gc.pause" "jvm.gc.overhead"
  "process.uptime" "process.cpu.usage" "jvm.threads.live" "jvm.threads.peak"
  "jvm.threads.states?tag=state:blocked" "jvm.threads.states?tag=state:waiting"
  "http.server.requests" "http.server.requests?tag=outcome:SERVER_ERROR" "http.server.requests.active"
  "tomcat.threads.busy" "tomcat.threads.config.max" "executor.active"
  "executor.active?tag=name:checkout" "executor.pool.max?tag=name:checkout" "executor.queued?tag=name:checkout"
  "hikaricp.connections.active" "hikaricp.connections.max" "hikaricp.connections.pending"
  "kafka.consumer.fetch.manager.records.lag.max"
)
for m in "${METRICS[@]}"; do
  code=$(curl -s -o "$TMP" -w '%{http_code}' "$BASE/actuator/metrics/$m")
  if [ "$code" = "200" ]; then
    # File name = MetricQuery.key() with '?', ':' made file-system safe.
    f=$(printf '%s' "$m" | sed 's/?tag=/__/; s/:/=/g')
    cp "$TMP" "$OUT/metrics/$f.json"
  fi
done
# Fixtures are public: replace the local home directory (it shows up in diskSpace details).
grep -rl "$HOME" "$OUT" | while read -r f; do sed -i.bak "s#$HOME[^\"]*#/home/demo/faulty-shop#g" "$f" && rm -f "$f.bak"; done || true
echo "recorded $SCENARIO -> $OUT ($(ls "$OUT/metrics" | wc -l | tr -d ' ') metrics)"
