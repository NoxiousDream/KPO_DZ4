package vyshmarket.orders;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vyshmarket.orders.domain.Order;
import vyshmarket.orders.domain.OrderStatus;
import vyshmarket.orders.error.NotFoundException;
import vyshmarket.orders.error.ValidationException;
import vyshmarket.orders.messaging.OutboxMessage;
import vyshmarket.orders.repo.OrderRepository;
import vyshmarket.orders.repo.OutboxRepository;
import vyshmarket.orders.service.OrderService;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OrderServiceTest {

    private static final String USER = "u-1";

    private final OrderRepository orders = mock(OrderRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private final OrderService service = new OrderService(orders, outbox, objectMapper);

    @Test
    void createsOrderAndOutboxMessageTogether() {
        Order order = service.createOrder(USER, new BigDecimal("250.00"), "Наушники");

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        ArgumentCaptor<OutboxMessage> outboxCaptor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(orders).insert(orderCaptor.capture());
        verify(outbox).insert(outboxCaptor.capture());

        assertEquals(OrderStatus.PENDING_PAYMENT, orderCaptor.getValue().status());
        assertEquals(order.id(), outboxCaptor.getValue().aggregateId());
        assertEquals("order.created", outboxCaptor.getValue().routingKey());
        assertTrue(outboxCaptor.getValue().payload().contains(order.id().toString()));
        assertTrue(outboxCaptor.getValue().payload().contains("250.00"));
        assertEquals(order.id(), order.id());
    }

    @Test
    void rejectsNonPositiveAmount() {
        assertThrows(ValidationException.class, () -> service.createOrder(USER, BigDecimal.ZERO, null));
        assertThrows(ValidationException.class, () -> service.createOrder(USER, new BigDecimal("-1"), null));

        verify(orders, never()).insert(any());
        verify(outbox, never()).insert(any());
    }

    @Test
    void rejectsBlankUser() {
        assertThrows(ValidationException.class, () -> service.createOrder("  ", new BigDecimal("10.00"), null));
        verifyNoInteractions(orders, outbox);
    }

    @Test
    void foreignOrderIsNotFound() {
        UUID id = UUID.randomUUID();
        when(orders.findById(id)).thenReturn(Optional.of(
                new Order(id, "someone-else", new BigDecimal("10.00"), null,
                        OrderStatus.PENDING_PAYMENT, null, null, Instant.now())));

        assertThrows(NotFoundException.class, () -> service.getOrder(USER, id));
    }

    @Test
    void missingOrderIsNotFound() {
        UUID id = UUID.randomUUID();
        when(orders.findById(id)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.getOrder(USER, id));
    }

    @Test
    void ownOrderIsReturned() {
        UUID id = UUID.randomUUID();
        Order stored = new Order(id, USER, new BigDecimal("10.00"), null,
                OrderStatus.PENDING_PAYMENT, null, null, Instant.now());
        when(orders.findById(id)).thenReturn(Optional.of(stored));

        assertEquals(stored, service.getOrder(USER, id));
    }
}