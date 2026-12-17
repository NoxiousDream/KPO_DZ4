package vyshmarket.payments;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vyshmarket.payments.domain.Account;
import vyshmarket.payments.domain.Payment;
import vyshmarket.payments.domain.PaymentStatus;
import vyshmarket.payments.error.ConcurrentUpdateException;
import vyshmarket.payments.messaging.OrderCreatedEvent;
import vyshmarket.payments.messaging.OutboxMessage;
import vyshmarket.payments.repo.AccountRepository;
import vyshmarket.payments.repo.InboxRepository;
import vyshmarket.payments.repo.OutboxRepository;
import vyshmarket.payments.repo.PaymentRepository;
import vyshmarket.payments.service.PaymentProcessor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentProcessorTest {

    private static final String USER = "u-1";

    private final InboxRepository inbox = mock(InboxRepository.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private final PaymentProcessor processor =
            new PaymentProcessor(inbox, payments, accounts, outbox, objectMapper);

    private OrderCreatedEvent event() {
        return new OrderCreatedEvent(UUID.randomUUID(), "OrderCreated", Instant.now(),
                UUID.randomUUID(), USER, new BigDecimal("250.00"));
    }

    private void newMessage() {
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(payments.findByOrderId(any())).thenReturn(Optional.empty());
    }

    @Test
    void duplicateDeliveryDoesNotTouchMoney() {
        when(inbox.insertIfAbsent(any(), any())).thenReturn(false);

        processor.process(event());

        verifyNoInteractions(accounts, payments, outbox);
    }

    @Test
    void anotherMessageForSameOrderDoesNotDebitTwice() {
        OrderCreatedEvent event = event();
        when(inbox.insertIfAbsent(any(), any())).thenReturn(true);
        when(payments.findByOrderId(event.orderId())).thenReturn(Optional.of(
                new Payment(UUID.randomUUID(), event.orderId(), USER, event.amount(),
                        PaymentStatus.SUCCEEDED, null, Instant.now())));

        processor.process(event);

        verify(accounts, never()).compareAndSetBalance(any(), anyLong(), any());
        verify(payments, never()).insert(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void successfulDebitPublishesPaymentSucceeded() {
        OrderCreatedEvent event = event();
        newMessage();
        when(accounts.find(USER)).thenReturn(Optional.of(new Account(USER, new BigDecimal("1000.00"), 7)));
        when(accounts.compareAndSetBalance(eq(USER), eq(7L), any())).thenReturn(1);

        processor.process(event);

        verify(accounts).compareAndSetBalance(USER, 7L, new BigDecimal("750.00"));

        ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(payments).insert(paymentCaptor.capture());
        assertEquals(PaymentStatus.SUCCEEDED, paymentCaptor.getValue().status());
        assertNull(paymentCaptor.getValue().reason());

        ArgumentCaptor<OutboxMessage> outboxCaptor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).insert(outboxCaptor.capture());
        assertEquals("payment.succeeded", outboxCaptor.getValue().routingKey());
        assertTrue(outboxCaptor.getValue().payload().contains("PaymentSucceeded"));
        assertTrue(outboxCaptor.getValue().payload().contains(event.orderId().toString()));
    }

    @Test
    void insufficientFundsIsProcessedNotRetried() {
        newMessage();
        when(accounts.find(USER)).thenReturn(Optional.of(new Account(USER, new BigDecimal("100.00"), 0)));

        processor.process(event());

        verify(accounts, never()).compareAndSetBalance(any(), anyLong(), any());

        ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(payments).insert(paymentCaptor.capture());
        assertEquals(PaymentStatus.FAILED, paymentCaptor.getValue().status());
        assertEquals("INSUFFICIENT_FUNDS", paymentCaptor.getValue().reason());

        ArgumentCaptor<OutboxMessage> outboxCaptor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).insert(outboxCaptor.capture());
        assertEquals("payment.failed", outboxCaptor.getValue().routingKey());
        assertTrue(outboxCaptor.getValue().payload().contains("INSUFFICIENT_FUNDS"));
    }

    @Test
    void missingAccountPublishesFailed() {
        newMessage();
        when(accounts.find(USER)).thenReturn(Optional.empty());

        processor.process(event());

        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(outbox).insert(captor.capture());
        assertTrue(captor.getValue().payload().contains("ACCOUNT_NOT_FOUND"));
    }

    @Test
    void casConflictIsRetriedInsideTransaction() {
        newMessage();
        when(accounts.find(USER)).thenReturn(
                Optional.of(new Account(USER, new BigDecimal("1000.00"), 3)),
                Optional.of(new Account(USER, new BigDecimal("1000.00"), 3)),
                Optional.of(new Account(USER, new BigDecimal("900.00"), 4)));
        when(accounts.compareAndSetBalance(eq(USER), eq(3L), any())).thenReturn(0);
        when(accounts.compareAndSetBalance(eq(USER), eq(4L), any())).thenReturn(1);

        processor.process(event());

        verify(accounts).compareAndSetBalance(USER, 4L, new BigDecimal("650.00"));
        verify(payments).insert(any());
    }

    @Test
    void casExhaustionRollsBackByThrowing() {
        newMessage();
        when(accounts.find(USER)).thenReturn(Optional.of(new Account(USER, new BigDecimal("1000.00"), 3)));
        when(accounts.compareAndSetBalance(eq(USER), anyLong(), any())).thenReturn(0);

        assertThrows(ConcurrentUpdateException.class, () -> processor.process(event()));

        verify(payments, never()).insert(any());
        verifyNoInteractions(outbox);
    }
}