#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
USER="pay-$(date +%s)"
H="X-User-Id: $USER"
JSON="Content-Type: application/json"

echo "=== 1. Счёт + пополнение на 1000"
curl -s -X POST "$BASE/api/accounts" -H "$H" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":1000.00}' | python3 -m json.tool

echo "=== 2. Заказ на 250"
RESP=$(curl -s -X POST "$BASE/api/orders" -H "$H" -H "$JSON" -d '{"amount":250.00,"description":"Наушники"}')
echo "$RESP" | python3 -m json.tool
OID=$(echo "$RESP" | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
sleep 2

echo "=== 3. Баланс (ожидаем 750.00)"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool

echo "=== 4. Платёж в БД (ожидаем SUCCEEDED)"
docker exec -i vyshmarket-pg-payments psql -U payments -d payments \
  -c "select order_id, amount, status, reason from payments where order_id='$OID'"

echo "=== 5. Inbox и Outbox"
docker exec -i vyshmarket-pg-payments psql -U payments -d payments \
  -c "select count(*) as inbox_rows from inbox"
docker exec -i vyshmarket-pg-payments psql -U payments -d payments \
  -c "select event_type, routing_key, status from outbox order by created_at desc limit 3"
