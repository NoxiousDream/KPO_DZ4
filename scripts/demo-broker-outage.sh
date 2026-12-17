#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
JSON="Content-Type: application/json"
U="brk-$(date +%s)"
H="X-User-Id: $U"

wait_healthy() {
  for _ in $(seq 1 60); do
    [ "$(docker inspect -f '{{.State.Health.Status}}' "$1" 2>/dev/null)" = "healthy" ] && return 0
    sleep 2
  done
  echo "не дождался healthy: $1"; return 1
}

status_of() {
  curl -s "$BASE/api/orders/$1" -H "X-User-Id: $2" \
    | python3 -c "import sys,json;print(json.load(sys.stdin)['status'])"
}

curl -s -X POST "$BASE/api/accounts" -H "$H" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":1000.00}' > /dev/null

echo "=== 1. Останавливаем брокер"
docker compose stop rabbitmq

echo "=== 2. Заказ всё равно создаётся (Outbox спасает)"
OID=$(curl -s -X POST "$BASE/api/orders" -H "$H" -H "$JSON" -d '{"amount":250.00}' \
  | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
sleep 3
docker exec -i vyshmarket-pg-orders psql -U orders -d orders \
  -c "select status, attempts from outbox where aggregate_id='$OID'"
echo "(ожидаем NEW, attempts растёт — relay ретраит)"

echo "=== 3. Поднимаем брокер"
docker compose start rabbitmq
wait_healthy vyshmarket-rabbit
sleep 5

docker exec -i vyshmarket-pg-orders psql -U orders -d orders \
  -c "select status, published_at from outbox where aggregate_id='$OID'"
echo "(ожидаем SENT)"

echo "=== 4. Оплата проходит"
s=""
for _ in $(seq 1 30); do
  s=$(status_of "$OID" "$U"); [ "$s" = "PAID" ] && break; sleep 1
done
echo "статус: $s   (ожидаем PAID)"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool
