# ВышМаркет — асинхронное межсервисное взаимодействие

ДЗ №4 по курсу «Конструирование программного обеспечения», ФКН ВШЭ.

Маркетплейс, в котором **создание заказа асинхронно запускает оплату**, а брокер может доставить событие дважды — но деньги списываются **ровно один раз за заказ**. Параллельные операции по балансу не ломают учёт. Остатки на складе в этом релизе не моделируются.

Ключевая гарантия: **at-least-once доставка + effectively exactly-once обработка**.

---

## 1. Быстрый старт

### Требования

- Docker + Docker Compose v2;
- для локального режима дополнительно JDK 21 (Gradle идёт через wrapper 8.10.2).

### Запуск всей системы одной командой

```bash
docker compose up --build -d
docker compose ps          # ждём 6 контейнеров Up (healthy)
```

Поднимается: RabbitMQ, два PostgreSQL, Orders, Payments, Gateway.

| Адрес | Что |
|---|---|
| http://localhost:8080 | API Gateway — единая точка входа |
| http://localhost:8081/swagger-ui.html | Swagger Orders |
| http://localhost:8082/swagger-ui.html | Swagger Payments |
| http://localhost:15672 | RabbitMQ management (market / market) |
| localhost:5433 / localhost:5434 | PostgreSQL Orders / Payments |

### Локальный режим разработки

```bash
docker compose up -d rabbitmq pg-orders pg-payments   # только инфраструктура
./gradlew :orders-service:bootRun
./gradlew :payments-service:bootRun
./gradlew :gateway:bootRun
```

Конфигурация сервисов читает адреса из env с дефолтами на `localhost`, поэтому один и тот же код работает и локально, и в контейнерах.

### Тесты

```bash
./gradlew test        # 30 тестов
```

---

## 2. Архитектура

### Разделение ответственности

| Сервис | Порт | Ответственность | Своя БД |
|---|---|---|---|
| **Gateway** | 8080 | **только routing** (`/api/orders/**` → Orders, `/api/accounts/**` → Payments). Ни БД, ни брокера, ни бизнес-логики | нет |
| **Orders Service** | 8081 | создание заказа, список, статус. Transactional **Outbox**, **Inbox** для платёжных событий | PostgreSQL `orders` |
| **Payments Service** | 8082 | счёт, пополнение, баланс. Transactional **Inbox + Outbox**, списание денег | PostgreSQL `payments` |

Gateway реализован на Spring Cloud Gateway: маршруты описаны в `application.yml`, Java-кода — только точка входа. Это буквально «отвечает только за routing» из ТЗ.

**Базы раздельные.** У каждого бизнес-сервиса свой контейнер PostgreSQL со своей схемой. Общей БД нет — это не «два процесса над одной базой».

**Сервисы не ходят друг к другу по HTTP.** Единственная связь — события через RabbitMQ. Контракт между ними — схема JSON, а не общий jar: классы событий и Outbox-механика продублированы осознанно, чтобы сервисы деплоились независимо.

### Сценарий создания заказа (пошагово)

```
Клиент ──POST /api/orders (X-User-Id)──► Gateway ──► Orders
                                                     │
                    ┌──────────── ОДНА транзакция Orders ────────────┐
                    │ INSERT orders(status = PENDING_PAYMENT)        │
                    │ INSERT outbox(OrderCreated, messageId = uuid)  │
                    └────────────────── COMMIT ──────────────────────┘
                                                     │
Клиент ◄──202 Accepted {orderId, status: PENDING_PAYMENT}──┘   ← синхронная часть закончилась

Orders.OutboxRelay ──publish + confirm──► [market.orders] ──► payments.order-created
                                                                     │
                    ┌──────────── ОДНА транзакция Payments ──────────┐
                    │ INSERT inbox(message_id) ON CONFLICT DO NOTHING│
                    │   → 0 строк? дубль → COMMIT + ack, деньги целы │
                    │ CAS: UPDATE accounts SET balance = balance-amt,│
                    │      version = version+1                       │
                    │      WHERE user_id = ? AND version = ?         │
                    │ INSERT payments(order_id UNIQUE, status)       │
                    │ INSERT outbox(PaymentSucceeded | PaymentFailed)│
                    └────────────────── COMMIT ──────────────────────┘
                                                     │ ack только после коммита
Payments.OutboxRelay ──► [market.payments] ──► orders.payment-events
                                                     │
                    ┌──────────── ОДНА транзакция Orders ────────────┐
                    │ INSERT inbox(message_id) ON CONFLICT DO NOTHING│
                    │ UPDATE orders SET status = PAID | PAYMENT_FAILED│
                    │   WHERE id = ? AND status = 'PENDING_PAYMENT'  │
                    └────────────────── COMMIT + ack ────────────────┘

Клиент ──GET /api/orders/{id}──► PAID / PAYMENT_FAILED(failureReason)
```

Все остальные сценарии (создать счёт, пополнить, посмотреть баланс, список заказов, статус) — **синхронные**, как требует ТЗ.

---

## 3. API

Все запросы идут через Gateway. Заголовок **`X-User-Id` обязателен** (инфраструктура компании уже аутентифицировала пользователя).

| Метод | Путь | Ответ |
|---|---|---|
| POST | `/api/accounts` | `201` `{userId, balance, version}` |
| POST | `/api/accounts/deposit` `{amount}` | `200` `{userId, balance, version}` |
| GET | `/api/accounts/balance` | `200` `{userId, balance, version}` |
| POST | `/api/orders` `{amount, description?}` | **`202`** `{id, status: PENDING_PAYMENT, …}` + `Location` |
| GET | `/api/orders` | `200` список заказов пользователя |
| GET | `/api/orders/{id}` | `200` `{status, failureReason?, paymentId?, …}` / `404` |

Статусы заказа: `PENDING_PAYMENT → PAID | PAYMENT_FAILED`.
Причины отказа: `INSUFFICIENT_FUNDS`, `ACCOUNT_NOT_FOUND`.

`202 Accepted`, а не `201`: ресурс создан, но обработка (оплата) ещё не завершена — это ровно семантика 202.

Чужой заказ отдаётся как `404`, а не `403`: не раскрываем факт существования.

Единый формат ошибки:

```json
{"timestamp":"…","status":404,"error":"ORDER_NOT_FOUND","service":"orders-service",
 "message":"Заказ … не найден","hint":"Проверьте идентификатор заказа","path":"/api/orders/…"}
```

### События

```json
// order.created
{"messageId":"uuid","eventType":"OrderCreated","occurredAt":"…",
 "orderId":"uuid","userId":"u-1","amount":250.00}

// payment.succeeded / payment.failed
{"messageId":"uuid","eventType":"PaymentFailed","occurredAt":"…",
 "orderId":"uuid","userId":"u-1","amount":250.00,"paymentId":"uuid",
 "reason":"INSUFFICIENT_FUNDS"}
```

`messageId` — ключ дедупликации. Он равен `outbox.id`, поэтому его легко найти в БД при разборе инцидента.

### Топология RabbitMQ

| Exchange | Routing key | Queue | DLQ |
|---|---|---|---|
| `market.orders` (topic) | `order.created` | `payments.order-created` | `payments.order-created.dlq` |
| `market.payments` (topic) | `payment.succeeded`, `payment.failed` | `orders.payment-events` (binding `payment.#`) | `orders.payment-events.dlq` |
| `market.dlx` (direct) | имя DLQ | обе `.dlq` | — |

Очереди durable, сообщения persistent. Топологию объявляет каждый сервис (`RabbitTopology`), объявления идемпотентны — сервисы стартуют в любом порядке и не теряют сообщения из-за ещё не созданной очереди.

---

## 4. Exactly-once при списании: три слоя

| Слой | Где в коде | Что отсекает |
|---|---|---|
| **1. Transactional Inbox** | `payments/repo/InboxRepository.insertIfAbsent` → `INSERT … ON CONFLICT (message_id) DO NOTHING`; вызывается первой строкой `PaymentProcessor.process` | повторную **доставку** того же сообщения (redelivery после падения до ack) |
| **2. Бизнес-ключ** | `PaymentProcessor`: `payments.findByOrderId(...)` + `UNIQUE(order_id)` в `schema.sql` | **другое** сообщение по тому же заказу (повторная публикация с новым `messageId`) |
| **3. CAS** | `AccountRepository.compareAndSetBalance` | потерянные обновления при параллельных списаниях и пополнениях |

Плюс `CHECK (balance >= 0)` в схеме как последний предохранитель.

**Почему это работает, а не «повезло».** Атомарная единица работы — одна локальная транзакция:

```
inbox + списание + payments + outbox   →   COMMIT   →   ack
```

- Падение **до** коммита → откатилось всё, включая запись в inbox → сообщение придёт снова и обработается как впервые.
- Падение **после** коммита, но до ack → сообщение придёт снова, но упрётся в inbox → деньги не тронутся.

Промежуточного состояния «сообщение помечено обработанным, а деньги не списаны» не существует.

На стороне Orders симметрично: `orders/repo/InboxRepository` + условный `UPDATE … WHERE status = 'PENDING_PAYMENT'` (`OrderRepository.markPaid` / `markPaymentFailed`) — терминальное состояние не перетирается даже событием с новым `messageId`.

### CAS над балансом

```sql
UPDATE accounts
   SET balance = :newBalance, version = version + 1, updated_at = now()
 WHERE user_id = :userId AND version = :expectedVersion
```

`0` обновлённых строк = кто-то успел раньше → повторяем попытку на свежих данных.

Два режима:

- **Пополнение** (`AccountService.deposit`): цикл CAS, каждая попытка в **своей** транзакции через `TransactionTemplate`, до 10 попыток с джиттером. Если бы весь цикл был в одной транзакции, повторное чтение не увидело бы чужой коммит и ретраи крутились бы вхолостую.
- **Списание** (`PaymentProcessor.tryDebit`): CAS **внутри** транзакции сообщения, до 5 попыток. Изоляция `READ COMMITTED` — повторное чтение видит свежий закоммиченный баланс. Если попытки исчерпаны — исключение, вся транзакция откатывается, сообщение будет обработано заново.

Деньги — `BigDecimal` ↔ `NUMERIC(18,2)`. `double` в деньгах теряет копейки.

**Нехватка денег — успешная обработка, а не ошибка.** Фиксируем `FAILED`-платёж, публикуем `PaymentFailed` и подтверждаем сообщение. Иначе заказ завис бы навсегда, а сообщение крутилось бы в ретраях.

---

## 5. At-least-once доставка

### Отправка: Outbox + publisher confirms

`OutboxRelay` (в обоих сервисах):

1. `claimBatch` — `SELECT … FOR UPDATE SKIP LOCKED`, перевод строк в `SENDING` с `locked_until`. Второй инстанс не возьмёт те же строки; зависшие после падения поднимаются по истечении лока.
2. Публикация **вне транзакции БД** (долгий сетевой I/O не держит блокировки и соединения пула).
3. `CorrelationData.getFuture().get(5s)` — ждём confirm брокера.
4. `SENT` ставится **только после ack**. Nack/таймаут/исключение → строка возвращается в `NEW` и будет отправлена снова.

Порог попыток настраивается: `outbox.max-attempts` (по умолчанию 1000 ≈ 8 минут недоступности брокера при опросе раз в 500 мс). После исчерпания строка помечается `FAILED` для ручного разбора.

### Приём: ack после коммита + retry + DLQ

```yaml
spring.rabbitmq.listener.simple:
  acknowledge-mode: auto            # Spring ack ПОСЛЕ успешного возврата листенера
  default-requeue-rejected: false   # после ретраев → DLQ, а не бесконечный цикл
  retry: { enabled: true, max-attempts: 3, initial-interval: 500ms, multiplier: 2, max-interval: 5s }
```

Важный нюанс для защиты: **`AUTO` у Spring ≠ `autoAck` у RabbitMQ**. Spring подтверждает сообщение только после того, как метод листенера вернулся без исключения, то есть после коммита нашей транзакции. Если процесс упал между коммитом и ack — сообщение будет доставлено снова, и его отсечёт Inbox.

Некорректный JSON → `AmqpRejectAndDontRequeueException` → reject без requeue → DLX → `.dlq`. Основная очередь не блокируется.

Дубли при таком дизайне **возможны и безопасны** — за это и отвечает идемпотентная обработка.

---

## 6. Отказоустойчивость: что при падении чего

| Что упало | Что видит клиент | Где данные | Восстановление |
|---|---|---|---|
| **Payments** | заказ `202 PENDING_PAYMENT`; `GET /balance` → 503 от шлюза | событие в durable `payments.order-created` | после старта оплата догоняет автоматически |
| **Orders** | `POST /orders` → 503; ранее созданные заказы **оплачиваются** | платёж прошёл, событие ждёт в `orders.payment-events` | после старта статус обновится |
| **RabbitMQ** | заказ `202 PENDING_PAYMENT` | строка в `outbox` со статусом `NEW`, relay ретраит | после старта `SENT` → оплата проходит |
| **PostgreSQL Orders** | `POST /orders` → 500 | ничего не создано (транзакция откатилась) | повторить запрос |
| **PostgreSQL Payments** | заказ создаётся, оплата не идёт | retry 3 → `payments.order-created.dlq` | ручной разбор DLQ (осознанное ограничение) |
| **Gateway** | всё недоступно | данные целы в БД и очередях | после старта всё догоняет |

Пока брокер лежит, `docker compose ps` показывает Orders/Payments как `unhealthy` (health включает rabbit-компонент), но **HTTP-API продолжает работать** и заказы создаются. Это ожидаемо и хорошо демонстрирует, что health-check и работоспособность бизнес-сценария — разные вещи.

---

## 7. Схема БД

**Payments** (`payments-service/src/main/resources/schema.sql`)

| Таблица | Ключевое |
|---|---|
| `accounts` | `user_id` PK, `balance NUMERIC(18,2) CHECK (balance >= 0)`, `version BIGINT` — счётчик для CAS |
| `payments` | `id` PK, **`order_id UNIQUE`**, `status`, `reason` — второй слой exactly-once |
| `inbox` | **`message_id` PK** — дедупликация доставки |
| `outbox` | `id` PK, `status` (`NEW/SENDING/SENT/FAILED`), `attempts`, `locked_until`, `published_at` |

**Orders** (`orders-service/src/main/resources/schema.sql`)

| Таблица | Ключевое |
|---|---|
| `orders` | `id` PK, `user_id`, `amount CHECK (amount > 0)`, `status`, `failure_reason`, `payment_id` |
| `inbox` | `message_id` PK |
| `outbox` | как в Payments |

DDL идемпотентен (`CREATE TABLE IF NOT EXISTS`), выполняется при старте через `spring.sql.init.mode=always`.

---

## 8. Демонстрации

Все скрипты запускаются из корня проекта: `bash scripts/<имя>.sh`. Система должна быть поднята.

| Скрипт | Что показывает | Ожидаемый результат |
|---|---|---|
| `demo-accounts.sh` | синхронные сценарии счёта + ошибки | `0 → 500`, коды `409/400/404/400` |
| `demo-concurrent.sh` | **20 параллельных пополнений по 100** | баланс ровно `2000.00`, `version = 20` |
| `demo-orders.sh` | заказ + Outbox | `202 PENDING_PAYMENT`, `outbox.status = SENT` |
| `demo-payment.sh` | списание | баланс `750.00`, `payments.status = SUCCEEDED` |
| `demo-duplicate.sh` | **повторная доставка `OrderCreated`** | баланс не изменился, `payments` по заказу ровно 1 |
| `demo-e2e.sh` | сквозной сценарий | `PAID` / `INSUFFICIENT_FUNDS` / `ACCOUNT_NOT_FOUND` |
| `demo-payment-duplicate.sh` | **повторная доставка `PaymentSucceeded`** | статус и `paymentId` не изменились, `inbox` не вырос |
| `demo-dlq.sh` | ядовитое сообщение | ≥1 в `orders.payment-events.dlq`, основная очередь пуста |
| `demo-outage.sh` | **падение Payments** | заказ висит `PENDING`, сообщение в очереди, после старта `PAID` |
| `demo-broker-outage.sh` | **падение RabbitMQ** | заказ создан, `outbox.NEW`, после старта `SENT` → `PAID` |

Дубликаты публикуются через management API RabbitMQ (`POST /api/exchanges/%2F/<exchange>/publish`) с тем же payload — это честная эмуляция at-least-once, а не вызов внутреннего метода.

### Postman и Swagger

- `postman/vyshmarket.postman_collection.json` — все 6 бизнес-API через Gateway, ошибки и ожидание терминального статуса (три запроса сами повторяются до 20 раз с паузой 500 мс).
- Swagger UI: http://localhost:8081/swagger-ui.html и http://localhost:8082/swagger-ui.html.

### Персистентность

```bash
docker compose down     # БЕЗ -v: контейнеры удаляются, volumes остаются
docker compose up -d
```

Заказы, счета и платежи на месте. `docker compose down -v` — полный сброс данных.

---

## 9. Тесты

`./gradlew test` — **30 тестов**.

**Payments (14)**

- `AccountServiceTest` (7): создание счёта, дубликат, CAS с первой попытки, **ретрай при смене версии**, исчерпание попыток, невалидная сумма, отсутствующий счёт.
- `PaymentProcessorTest` (7): **дубль доставки не трогает деньги**, **другое сообщение по тому же заказу не списывает**, успешное списание → `PaymentSucceeded`, нехватка денег → `PaymentFailed`, отсутствие счёта, CAS-конфликт с ретраем, исчерпание CAS → исключение (откат).

**Orders (16)**

- `OrderServiceTest` (6): заказ и Outbox создаются вместе, валидация, чужой/отсутствующий заказ → 404.
- `OutboxRelayTest` (4): `SENT` **только после confirm**, nack → возврат в очередь, исключение → возврат, исчерпание попыток → `FAILED`.
- `PaymentResultProcessorTest` (6): дубль доставки игнорируется, `PAID`, `PAYMENT_FAILED` с причиной, терминальное состояние не перетирается, неизвестный заказ/тип события → исключение.

Тесты юнитовые (Mockito), без БД и брокера — быстрые и детерминированные. Корректность CAS под реальной конкуренцией и идемпотентность при реальной доставке проверяются живыми скриптами `demo-concurrent.sh`, `demo-duplicate.sh`, `demo-payment-duplicate.sh`.

---

## 10. Осознанные ограничения и точки развития

1. **Нет автоматического ре-паблиша из DLQ.** Ядовитые и неуспешные сообщения уходят в `.dlq` и требуют ручного разбора. Развитие: админ-эндпоинт переотправки.
2. **Один терминальный платёж на заказ.** Пересдачи/повторные попытки оплаты не моделируются — по ТЗ фокус на заказе и успехе/неуспехе. Развитие: снять `UNIQUE(order_id)`, ввести `attempt_no` и правило выбора.
3. **Outbox на polling**, а не CDC. Проще и достаточно; при росте нагрузки — Debezium/логическая репликация.
4. **`X-User-Id` доверенный.** По ТЗ инфраструктура уже аутентифицировала пользователя; своей авторизации нет.
5. **Код Outbox/Inbox продублирован** в двух сервисах. Осознанно: независимый деплой важнее DRY; контракт — схема JSON.
6. **Confirm ≠ routing.** Publisher confirm подтверждает приём брокером; при отсутствующей очереди сообщение может быть возвращено. У нас топологию объявляет сам сервис до публикации, поэтому маршрут существует; `publisher-returns: true` включён для наблюдаемости.
7. **Остатки на складе не моделируются** — прямое требование ТЗ.

---

## 11. Структура репозитория

```text
KPO_DZ4/
├── settings.gradle / build.gradle / gradle wrapper 8.10.2
├── Dockerfile                 ← один на три сервиса, ARG MODULE
├── docker-compose.yml         ← rabbit + 2×postgres + 3 сервиса
├── .dockerignore / .gitignore / README.md
├── postman/vyshmarket.postman_collection.json
├── scripts/                   ← 10 демонстрационных скриптов
├── gateway/                   ← Spring Cloud Gateway, только YAML-роуты
├── orders-service/
│   └── src/main/java/vyshmarket/orders/
│       ├── config/    RabbitTopology, OpenApiConfig
│       ├── domain/    Order, OrderStatus
│       ├── repo/      OrderRepository, OutboxRepository, InboxRepository
│       ├── messaging/ OrderCreatedEvent, PaymentEvent, OutboxMessage,
│       │              OutboxRelay, PaymentEventListener
│       ├── service/   OrderService, PaymentResultProcessor
│       ├── api/       OrderController + dto
│       └── error/     ApiExceptionHandler + исключения
└── payments-service/
    └── src/main/java/vyshmarket/payments/
        ├── config/    RabbitTopology, OpenApiConfig
        ├── domain/    Account, Payment, PaymentStatus
        ├── repo/      AccountRepository, PaymentRepository,
        │              InboxRepository, OutboxRepository
        ├── messaging/ OrderCreatedEvent, PaymentEvent, OutboxMessage,
        │              OutboxRelay, OrderCreatedListener
        ├── service/   AccountService (CAS), PaymentProcessor (exactly-once)
        ├── api/       AccountController + dto
        └── error/     ApiExceptionHandler + исключения
```

Сервисы **stateless**: файловых volume у них нет, всё состояние в PostgreSQL. Поэтому в Dockerfile нет entrypoint-скриптов с `chown` — только `USER app`.

---

## 12. Соответствие критериям

| Критерий | Баллы | Где закрыт |
|---|---|---|
| Функциональность | 2 | 3 API счёта + 3 API заказов, асинхронная оплата, статусы и причины отказа |
| Архитектурное проектирование | 5 | раздельные сервисы и БД; Outbox в Orders; Inbox+Outbox в Payments; CAS; три слоя идемпотентности; at-least-once (confirms + ack-after-commit); DLQ |
| Postman / Swagger | 0.5 | коллекция на все API + Swagger в обоих сервисах |
| Dockerfile + compose | 0.5 | один Dockerfile с `ARG MODULE`, `docker compose up --build`, healthcheck и `depends_on: service_healthy` |
| README | 2 | сценарий обмена, паттерны отказоустойчивости, таблица отказов, слои идемпотентности |

---

## 13. Роль ИИ

> Раздел заполнен честно; формулировки ниже нужно адаптировать под свой реальный вклад.

**Что делал ИИ-ассистент:**

- предложил декомпозицию на сервисы и схему асинхронного обмена по тексту ТЗ;
- помог сформулировать контракты событий и структуру таблиц Inbox/Outbox;
- сгенерировал первые версии репозиториев, процессоров, relay, листенеров и тестов;
- помог оформить README и Postman-коллекцию.

**Что делал я:**

- выбрал брокер (RabbitMQ вместо Kafka — проще confirms/manual-ack/DLQ и есть UI для демонстрации дублей) и раздельный PostgreSQL на сервис;
- принял решение упростить модель: убрал ledger-таблицу и `Idempotency-Key`, оставив CAS + `UNIQUE(order_id)` как достаточные гарантии;
- собрал проект с нуля в IntelliJ IDEA, разобрался с версиями (Gradle 8.10.2 под Spring Boot plugin 3.3.5);
- нашёл и починил проблему с порогом попыток Outbox: при 10 попытках и опросе раз в 500 мс событие умирало за 5 секунд недоступности брокера — сделал порог настраиваемым (`outbox.max-attempts`);
- запускал и проверял каждый шаг: тесты, скрипты конкуренции, дублей, отказов Payments и RabbitMQ;
- проверял в БД, что списание по заказу ровно одно, а баланс после 20 параллельных пополнений равен 2000;
- разобрал код и могу объяснить: почему inbox и списание в одной транзакции, почему `SENT` только после confirm, чем Spring `AUTO`-ack отличается от RabbitMQ `autoAck`, зачем CAS и почему ретраи пополнения вынесены из транзакции.

---

## 14. Короткий FAQ для защиты

**Почему Outbox, если можно отправить в брокер сразу после INSERT?**
Между коммитом и отправкой процесс может упасть — заказ останется без оплаты навсегда. Outbox делает эти два факта одним атомарным.

**Почему `SENT` только после confirm?**
Иначе пометим отправленным то, что брокер не принял, и событие потеряется.

**Зачем второй слой идемпотентности, если есть Inbox?**
Inbox защищает от повтора *доставки* (тот же `messageId`). Если кто-то опубликует событие с **новым** `messageId` по тому же заказу, Inbox пропустит — тогда спасает `UNIQUE(order_id)` и проверка `findByOrderId`.

**Почему нехватка денег — не ошибка?**
Это валидный исход бизнес-операции. Публикуем `PaymentFailed` и ack'аем, иначе заказ завис бы навсегда.

**Где здесь CAS и почему не `balance = balance + amount`?**
Атомарный инкремент тоже корректен, но ТЗ просит Compare-And-Swap: мы явно фиксируем версию, на основе которой считали новый баланс, и БД отклоняет запись, если состояние ушло вперёд. Видно в `AccountRepository.compareAndSetBalance`.

**Почему ретраи пополнения — вне транзакции, а списания — внутри?**
Пополнение — самостоятельная операция, каждой попытке нужна свежая картина мира. Списание обязано быть атомарным с inbox/outbox, поэтому CAS крутится внутри той же транзакции под `READ COMMITTED`.

**Что если CAS не сошёлся 5 раз?**
Исключение → откат всей транзакции (включая inbox) → Spring ретраит → после 3 попыток сообщение в DLQ. Деньги не тронуты.

**Как добавить новое правило обработки платежа?**
Новый метод/компонент рядом с `PaymentProcessor`; контракты событий и Outbox не меняются. Новое событие — новый routing key и binding, существующие консьюмеры не ломаются.