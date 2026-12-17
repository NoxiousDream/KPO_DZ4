#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
USER="u-$(date +%s)"
H="X-User-Id: $USER"
JSON="Content-Type: application/json"

echo "=== 1. Создаём заказ на 250.00 (ожидаем PENDING_PAYMENT)"
RESP=$(curl -s -X POST "$BASE/api/orders" -H "$H" -H "$JSON" -d '{"amount":250.00,"description":"Наушники"}')
echo "$RESP" | python3 -m json.tool
OID=$(echo "$RESP" | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")

echo "=== 2. Статус заказа"
curl -s "$BASE/api/orders/$OID" -H "$H" | python3 -m json.tool

echo "=== 3. Список заказов"
curl -s "$BASE/api/orders" -H "$H" | python3 -m json.tool

echo "=== 4. Outbox: ожидаем SENT и заполненный published_at"
docker exec -i vyshmarket-pg-orders psql -U orders -d orders \
  -c "select id, event_type, status, attempts, published_at from outbox order by created_at desc limit 3"

echo "=== 5. Чужой заказ → 404"
curl -s -o /dev/null -w "%{http_code}\n" "$BASE/api/orders/$OID" -H "X-User-Id: stranger"

echo "=== 6. Нулевая сумма → 400"
curl -s -X POST "$BASE/api/orders" -H "$H" -H "$JSON" -d '{"amount":0}' | python3 -m json.tool
