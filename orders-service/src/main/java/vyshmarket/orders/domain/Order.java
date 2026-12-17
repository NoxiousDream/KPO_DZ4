package vyshmarket.orders.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Order(
        UUID id,
        String userId,
        BigDecimal amount,
        String description,
        OrderStatus status,
        String failureReason,
        UUID paymentId,
        Instant createdAt
) {
}