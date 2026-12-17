package vyshmarket.orders;

import org.junit.jupiter.api.Test;
import vyshmarket.orders.domain.Order;
import vyshmarket.orders.domain.OrderStatus;
import vyshmarket.orders.messaging.PaymentEvent;
import vyshmarket.orders.repo.InboxRepository;
import vyshmarket.orders.repo.OrderRepository;
import vyshmarket.orders.service.PaymentResultProcessor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PaymentResultProcessorTest {

    private static final String USER = "u-1";

    private final InboxRepository inbox = mock(InboxRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final PaymentResultProcessor processor = new PaymentResultProcessor(inbox, orders);

    private Order pending(UUID id) {
        return new Order(id, USER, new BigDecimal("250.00"), null,
                OrderStatus.PENDING_PAYMENT, null, null, Instant.now());
    }

    private PaymentEvent event(UUID orderId, UUID paymentId, String type, String reason) {
        return new PaymentEvent(UUID.randomUUID(), type, Instant.now(), orderId, USER,
                new BigDecimal("250.00"), paymentId, reason);
    }

    @Test
    void duplicateDeliveryDoesNotTouchOrder() {
        when(inbox.insertIfAbsent(any(), any())).thenReturn(false);

        processor.process(event(UUID.randomUUID(), UUID.randomUUID(), "PaymentSucceeded", null));

        verifyNoInteractions(orders);
    }

    @Test
    void succeededMarksOrderPaid() {
        UUID orderId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(orders.findById(orderId)).thenReturn(Optional.of(pending(orderId)));
        when(orders.markPaid(orderId, paymentId)).thenReturn(1);

        processor.process(event(orderId, paymentId, "PaymentSucceeded", null));

        verify(orders).markPaid(orderId, paymentId);
        verify(orders, never()).markPaymentFailed(any(), any(), any());
    }

    @Test
    void failedMarksOrderPaymentFailedWithReason() {
        UUID orderId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(orders.findById(orderId)).thenReturn(Optional.of(pending(orderId)));
        when(orders.markPaymentFailed(orderId, paymentId, "INSUFFICIENT_FUNDS")).thenReturn(1);

        processor.process(event(orderId, paymentId, "PaymentFailed", "INSUFFICIENT_FUNDS"));

        verify(orders).markPaymentFailed(orderId, paymentId, "INSUFFICIENT_FUNDS");
        verify(orders, never()).markPaid(any(), any());
    }

    @Test
    void terminalStateIsNotOverwritten() {
        UUID orderId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(orders.findById(orderId)).thenReturn(Optional.of(pending(orderId)));
        when(orders.markPaid(orderId, paymentId)).thenReturn(0);   // уже PAID

        assertDoesNotThrow(() -> processor.process(event(orderId, paymentId, "PaymentSucceeded", null)));
    }

    @Test
    void unknownOrderIsReported() {
        UUID orderId = UUID.randomUUID();
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(orders.findById(orderId)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> processor.process(event(orderId, UUID.randomUUID(), "PaymentSucceeded", null)));
    }

    @Test
    void unknownEventTypeIsReported() {
        UUID orderId = UUID.randomUUID();
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(orders.findById(orderId)).thenReturn(Optional.of(pending(orderId)));

        assertThrows(IllegalStateException.class,
                () -> processor.process(event(orderId, UUID.randomUUID(), "PaymentUnknown", null)));
    }
}