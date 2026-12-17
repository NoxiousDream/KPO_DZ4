package vyshmarket.orders.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Копия контракта Payments. Общий jar не используем:
 * контракт между сервисами — схема JSON, а не общий код.
 */
public record PaymentEvent(
        UUID messageId,
        String eventType,
        Instant occurredAt,
        UUID orderId,
        String userId,
        BigDecimal amount,
        UUID paymentId,
        String reason
) {
}