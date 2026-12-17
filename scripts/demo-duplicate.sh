#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
USER="dup-$(date +%s)"
H="X-User-Id: $USER"
JSON="Content-Type: application/json"

curl -s -X POST "$BASE/api/accounts" -H "$H" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":1000.00}' > /dev/null

RESP=$(curl -s -X POST "$BASE/api/orders" -H "$H" -H "$JSON" -d '{"amount":250.00}')
OID=$(echo "$RESP" | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
sleep 2

echo "=== Баланс после первой доставки (ожидаем 750.00)"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool

PAYLOAD=$(docker exec -i vyshmarket-pg-orders psql -U orders -d orders -t -A \
  -c "select payload from outbox where aggregate_id='$OID'")

echo "=== Публикуем ТО ЖЕ событие повторно (тот же messageId)"
BODY=$(python3 - "$PAYLOAD" <<'PY'
import json, sys
print(json.dumps({
    "properties": {"content_type": "application/json"},
    "routing_key": "order.created",
    "payload": sys.argv[1],
    "payload_encoding": "string"
}))
PY
)
curl -s -u market:market -H 'Content-Type: application/json' \
  -X POST "http://localhost:15672/api/exchanges/%2F/market.orders/publish" -d "$BODY"
echo
sleep 2

echo "=== Баланс после дубля (ожидаем ТЕ ЖЕ 750.00)"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool

echo "=== Списаний по заказу (ожидаем ровно 1)"
docker exec -i vyshmarket-pg-payments psql -U payments -d payments \
  -c "select count(*) from payments where order_id='$OID'"
