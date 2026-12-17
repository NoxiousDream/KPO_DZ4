#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
JSON="Content-Type: application/json"
U="pdup-$(date +%s)"

curl -s -X POST "$BASE/api/accounts" -H "X-User-Id: $U" > /dev/null
curl -s -X POST "$BASE/api/accounts/deposit" -H "X-User-Id: $U" -H "$JSON" -d '{"amount":1000.00}' > /dev/null
OID=$(curl -s -X POST "$BASE/api/orders" -H "X-User-Id: $U" -H "$JSON" -d '{"amount":250.00}' \
  | python3 -c "import sys,json;print(json.load(sys.stdin)['id'])")
sleep 2

echo "=== Статус до дубля:"
curl -s "$BASE/api/orders/$OID" -H "X-User-Id: $U" | python3 -c "import sys,json;d=json.load(sys.stdin);print(d['status'], d['paymentId'])"
BEFORE=$(docker exec -i vyshmarket-pg-orders psql -U orders -d orders -t -A -c "select count(*) from inbox")

PAYLOAD=$(docker exec -i vyshmarket-pg-payments psql -U payments -d payments -t -A \
  -c "select payload from outbox where aggregate_id='$OID' and event_type='PaymentSucceeded' limit 1")

echo "=== Публикуем ТО ЖЕ PaymentSucceeded повторно"
BODY=$(python3 - "$PAYLOAD" <<'PY'
import json, sys
print(json.dumps({"properties":{"content_type":"application/json"},
                  "routing_key":"payment.succeeded",
                  "payload":sys.argv[1], "payload_encoding":"string"}))
PY
)
curl -s -u market:market -H 'Content-Type: application/json' \
  -X POST "http://localhost:15672/api/exchanges/%2F/market.payments/publish" -d "$BODY" > /dev/null
sleep 2

echo "=== Статус после дубля (должен совпадать):"
curl -s "$BASE/api/orders/$OID" -H "X-User-Id: $U" | python3 -c "import sys,json;d=json.load(sys.stdin);print(d['status'], d['paymentId'])"
AFTER=$(docker exec -i vyshmarket-pg-orders psql -U orders -d orders -t -A -c "select count(*) from inbox")
echo "inbox до=$BEFORE после=$AFTER (должны совпадать)"
