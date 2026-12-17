#!/usr/bin/env bash
set -uo pipefail
BASE="http://localhost:8080"
USER="u-$(date +%s)"
H="X-User-Id: $USER"
JSON="Content-Type: application/json"

echo "=== 1. Создаём счёт ($USER)"
curl -s -X POST "$BASE/api/accounts" -H "$H" | python3 -m json.tool
echo "=== 2. Пополняем на 500"
curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":500.00}' | python3 -m json.tool
echo "=== 3. Баланс"
curl -s "$BASE/api/accounts/balance" -H "$H" | python3 -m json.tool
echo "=== 4. Повторное создание → 409"
curl -s -o /dev/null -w "%{http_code}\n" -X POST "$BASE/api/accounts" -H "$H"
echo "=== 5. Без X-User-Id → 400"
curl -s -o /dev/null -w "%{http_code}\n" "$BASE/api/accounts/balance"
echo "=== 6. Несуществующий счёт → 404"
curl -s -o /dev/null -w "%{http_code}\n" "$BASE/api/accounts/balance" -H "X-User-Id: nobody-$(date +%s)"
echo "=== 7. Отрицательная сумма → 400"
curl -s -X POST "$BASE/api/accounts/deposit" -H "$H" -H "$JSON" -d '{"amount":-5}' | python3 -m json.tool
