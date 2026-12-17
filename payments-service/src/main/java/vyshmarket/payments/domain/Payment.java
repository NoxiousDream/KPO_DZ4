package vyshmarket.payments.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Факт оплаты заказа. В схеме стоит UNIQUE(order_id):
 * второй записи по тому же заказу не будет, даже если Inbox почему-то пропустил дубль.
 */
public record Payment(
        UUID id,
        UUID orderId,
        String userId,
        BigDecimal amount,
        PaymentStatus status,
        String reason,
        Instant createdAt
) {
}