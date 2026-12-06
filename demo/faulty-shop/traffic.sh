#!/usr/bin/env bash
# Simulated customer traffic for faulty-shop: N parallel loops calling checkout and stock.
# Usage: ./traffic.sh [base-url] [clients]   (Ctrl+C to stop)
set -euo pipefail
BASE="${1:-http://localhost:8080}"
CLIENTS="${2:-30}"
PIDS=()
cleanup() { kill "${PIDS[@]}" 2>/dev/null || true; }
trap cleanup INT TERM EXIT
for _ in $(seq "$CLIENTS"); do
  (
    while true; do
      curl -s -o /dev/null -m 90 -X POST "$BASE/api/checkout" || true
      curl -s -o /dev/null -m 10 -X POST "$BASE/api/orders?sku=sku-$((RANDOM % 3 + 1))&qty=1" || true
      curl -s -o /dev/null -m 10 "$BASE/api/stock" || true
      sleep 0.2
    done
  ) &
  PIDS+=($!)
done
echo "traffic: $CLIENTS clients -> $BASE (Ctrl+C to stop)"
wait
