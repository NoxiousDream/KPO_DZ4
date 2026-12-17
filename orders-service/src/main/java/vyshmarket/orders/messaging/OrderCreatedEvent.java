package vyshmarket.orders.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Контракт события Orders → Payments. messageId — ключ дедупликации на стороне Payments. */
public record OrderCreatedEvent(
        UUID messageId,
        String eventType,
        Instant occurredAt,
        UUID orderId,
        String userId,
        BigDecimal amount
) {
    public static OrderCreatedEvent of(UUID messageId, UUID orderId, String userId,
                                       BigDecimal amount, Instant occurredAt) {
        return new OrderCreatedEvent(messageId, "OrderCreated", occurredAt, orderId, userId, amount);
    }
}