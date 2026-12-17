package vyshmarket.orders.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import vyshmarket.orders.domain.Order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record OrderResponse(
        UUID id,
        String userId,
        BigDecimal amount,
        String description,
        String status,
        String failureReason,
        UUID paymentId,
        Instant createdAt
) {
    public static OrderResponse from(Order order) {
        return new OrderResponse(order.id(), order.userId(), order.amount(), order.description(),
                order.status().name(), order.failureReason(), order.paymentId(), order.createdAt());
    }
}