#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
JSON="Content-Type: application/json"

status_of() {
  curl -s "$BASE/api/orders/$1" -H "X-User-Id: $2" \
    | python3 -c "import sys,json;print(json.load(sys.stdin)['status'])"
}

wait_for() {
  oid="$1"; user="$2"; expect="$3"; s=""
  for _ in $(seq 1 20); do
    s=$(status_of "$oid" "$user")
    [ "$s" = "$expect" ] && break
    sleep 0.5
  done
  echo "$s"
}

echo "########## 1. УСПЕШНАЯ ОПЛАТА"
U="e2e-$(date +%s)"
curl -s -X POST "$BASE/api/accounts" -H "X-User-Id: $U" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "X-User-Id: $U" -H "$JSON" -d '{"amount":1000.00}' > /dev/null
OID=$(curl -s -X POST "$BASE/api/orders" -H "X-User-Id: $U" -H "$JSON" \
  -d '{"amount":250.00,"description":"Наушники"}' | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
echo "Статус (ожидаем PAID): $(wait_for "$OID" "$U" PAID)"
curl -s "$BASE/api/orders/$OID" -H "X-User-Id: $U" | python3 -m json.tool
echo "Баланс (ожидаем 750.00):"
curl -s "$BASE/api/accounts/balance" -H "X-User-Id: $U" | python3 -m json.tool

echo "########## 2. НЕХВАТКА ДЕНЕГ"
P="poor-$(date +%s)"
curl -s -X POST "$BASE/api/accounts" -H "X-User-Id: $P" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "X-User-Id: $P" -H "$JSON" -d '{"amount":100.00}' > /dev/null
OID2=$(curl -s -X POST "$BASE/api/orders" -H "X-User-Id: $P" -H "$JSON" -d '{"amount":500.00}' \
  | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
echo "Статус (ожидаем PAYMENT_FAILED): $(wait_for "$OID2" "$P" PAYMENT_FAILED)"
curl -s "$BASE/api/orders/$OID2" -H "X-User-Id: $P" | python3 -m json.tool
echo "Баланс не тронут (ожидаем 100.00):"
curl -s "$BASE/api/accounts/balance" -H "X-User-Id: $P" | python3 -m json.tool

echo "########## 3. СЧЁТА НЕТ"
G="ghost-$(date +%s)"
OID3=$(curl -s -X POST "$BASE/api/orders" -H "X-User-Id: $G" -H "$JSON" -d '{"amount":10.00}' \
  | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
echo "Статус (ожидаем PAYMENT_FAILED): $(wait_for "$OID3" "$G" PAYMENT_FAILED)"
curl -s "$BASE/api/orders/$OID3" -H "X-User-Id: $G" | python3 -m json.tool

echo "########## 4. Inbox и статусы в БД"
docker exec -i vyshmarket-pg-orders psql -U orders -d orders \
  -c "select status, count(*) from orders group by status"
docker exec -i vyshmarket-pg-orders psql -U orders -d orders \
  -c "select count(*) as inbox_rows from inbox"
