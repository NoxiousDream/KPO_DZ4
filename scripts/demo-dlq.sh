#!/usr/bin/env bash
set -uo pipefail
echo "=== Публикуем мусор в market.payments"
curl -s -u market:market -H 'Content-Type: application/json' \
  -X POST "http://localhost:15672/api/exchanges/%2F/market.payments/publish" \
  -d '{"properties":{"content_type":"application/json"},"routing_key":"payment.succeeded","payload":"this-is-not-json","payload_encoding":"string"}' > /dev/null
sleep 4
echo "=== Сообщений в DLQ (ожидаем >= 1):"
curl -s -u market:market "http://localhost:15672/api/queues/%2F/orders.payment-events.dlq" \
  | python3 -c "import sys,json;print(json.load(sys.stdin).get('messages',0))"
echo "=== Основная очередь не заблокирована (ожидаем 0):"
curl -s -u market:market "http://localhost:15672/api/queues/%2F/orders.payment-events" \
  | python3 -c "import sys,json;print(json.load(sys.stdin).get('messages_ready',0))"
