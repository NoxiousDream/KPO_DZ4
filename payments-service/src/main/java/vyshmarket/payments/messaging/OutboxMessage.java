package vyshmarket.payments.messaging;

import java.util.UUID;

/** Строка Outbox. id одновременно является messageId события — ключом идемпотентности. */
public record OutboxMessage(
        UUID id,
        UUID aggregateId,
        String eventType,
        String routingKey,
        String payload,
        int attempts
) {
}