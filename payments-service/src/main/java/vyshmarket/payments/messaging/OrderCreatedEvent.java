package vyshmarket.payments.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Копия контракта Orders. Сервисы не делят общий jar:
 * контракт между ними — схема JSON, а не общий код.
 */
public record OrderCreatedEvent(
        UUID messageId,
        String eventType,
        Instant occurredAt,
        UUID orderId,
        String userId,
        BigDecimal amount
) {
}