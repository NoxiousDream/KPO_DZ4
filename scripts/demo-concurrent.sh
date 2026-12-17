#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
USER="race-$(date +%s)"
H="X-User-Id: $USER"
JSON="Content-Type: application/json"
N=20

curl -s -X POST "$BASE/api/accounts" -H "$H" > /dev/null
echo "Запускаем $N параллельных пополнений по 100.00…"
for i in $(seq 1 $N); do
  curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":100.00}' -o /dev/null &
done
wait
echo "Ожидаем balance = 2000.00 и version = $N"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool
