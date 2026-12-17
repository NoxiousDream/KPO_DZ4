package vyshmarket.payments.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Исходящее событие Payments → Orders. */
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
    public static PaymentEvent succeeded(UUID messageId, UUID orderId, String userId,
                                         BigDecimal amount, UUID paymentId, Instant occurredAt) {
        return new PaymentEvent(messageId, "PaymentSucceeded", occurredAt, orderId, userId, amount, paymentId, null);
    }

    public static PaymentEvent failed(UUID messageId, UUID orderId, String userId,
                                      BigDecimal amount, UUID paymentId, String reason, Instant occurredAt) {
        return new PaymentEvent(messageId, "PaymentFailed", occurredAt, orderId, userId, amount, paymentId, reason);
    }
}