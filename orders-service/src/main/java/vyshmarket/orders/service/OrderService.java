package vyshmarket.orders.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vyshmarket.orders.domain.Order;
import vyshmarket.orders.domain.OrderStatus;
import vyshmarket.orders.error.NotFoundException;
import vyshmarket.orders.error.ValidationException;
import vyshmarket.orders.messaging.OrderCreatedEvent;
import vyshmarket.orders.messaging.OutboxMessage;
import vyshmarket.orders.config.RabbitTopology;
import vyshmarket.orders.repo.OrderRepository;
import vyshmarket.orders.repo.OutboxRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {

    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000.00");

    private final OrderRepository orders;
    private final OutboxRepository outbox;
    private final ObjectMapper objectMapper;

    public OrderService(OrderRepository orders, OutboxRepository outbox, ObjectMapper objectMapper) {
        this.orders = orders;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
    }

    /**
     * Заказ и событие — в ОДНОЙ транзакции.
     * Либо закоммитилось и то и другое, либо ничего. Промежуточного состояния
     * «заказ есть, а событие потеряно» не существует.
     */
    @Transactional
    public Order createOrder(String userId, BigDecimal amount, String description) {
        String user = requireUserId(userId);
        BigDecimal value = validateAmount(amount);

        UUID orderId = UUID.randomUUID();
        Instant now = Instant.now();

        Order order = new Order(orderId, user, value, normalizeDescription(description),
                OrderStatus.PENDING_PAYMENT, null, null, now);
        orders.insert(order);

        UUID messageId = UUID.randomUUID();
        OrderCreatedEvent event = OrderCreatedEvent.of(messageId, orderId, user, value, now);
        outbox.insert(new OutboxMessage(messageId, orderId, event.eventType(),
                RabbitTopology.RK_ORDER_CREATED, toJson(event), 0));

        return order;
    }

    @Transactional(readOnly = true)
    public List<Order> listOrders(String userId) {
        return orders.findByUser(requireUserId(userId));
    }

    /** Чужой заказ отдаём как 404 — не раскрываем факт его существования. */
    @Transactional(readOnly = true)
    public Order getOrder(String userId, UUID orderId) {
        String user = requireUserId(userId);
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new NotFoundException("Заказ " + orderId + " не найден"));
        if (!order.userId().equals(user)) {
            throw new NotFoundException("Заказ " + orderId + " не найден");
        }
        return order;
    }

    private String toJson(OrderCreatedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Не удалось сериализовать событие OrderCreated", e);
        }
    }

    private static String requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new ValidationException("Заголовок X-User-Id обязателен");
        }
        return userId.trim();
    }

    private static BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null) {
            throw new ValidationException("Не указана сумма заказа");
        }
        if (amount.signum() <= 0) {
            throw new ValidationException("Сумма заказа должна быть больше нуля");
        }
        if (amount.scale() > 2) {
            throw new ValidationException("Не больше двух знаков после запятой");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new ValidationException("Сумма заказа слишком большая");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        String trimmed = description.trim();
        return trimmed.length() > 255 ? trimmed.substring(0, 255) : trimmed;
    }
}