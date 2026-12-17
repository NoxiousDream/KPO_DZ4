#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
JSON="Content-Type: application/json"
U="out-$(date +%s)"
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

echo "=== 1. Счёт и 1000 на балансе"
curl -s -X POST "$BASE/api/accounts" -H "$H" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":1000.00}' > /dev/null

echo "=== 2. Останавливаем Payments"
docker compose stop payments-service

echo "=== 3. Заказ всё равно создаётся"
OID=$(curl -s -X POST "$BASE/api/orders" -H "$H" -H "$JSON" -d '{"amount":250.00}' \
  | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
sleep 2
echo "статус: $(status_of "$OID" "$U")   (ожидаем PENDING_PAYMENT)"

echo "=== 4. Событие лежит в durable-очереди"
curl -s -u market:market "http://localhost:15672/api/queues/%2F/payments.order-created" \
  | python3 -c "import sys,json;print('messages_ready =', json.load(sys.stdin).get('messages_ready',0))"

echo "=== 5. Поднимаем Payments"
docker compose start payments-service
wait_healthy vyshmarket-payments

echo "=== 6. Оплата догоняет сама"
s=""
for _ in $(seq 1 30); do
  s=$(status_of "$OID" "$U"); [ "$s" = "PAID" ] && break; sleep 1
done
echo "статус: $s   (ожидаем PAID)"
echo "Баланс (ожидаем 750.00):"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool
