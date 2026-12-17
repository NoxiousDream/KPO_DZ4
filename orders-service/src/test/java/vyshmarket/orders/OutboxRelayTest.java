package vyshmarket.orders;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import vyshmarket.orders.messaging.OutboxMessage;
import vyshmarket.orders.messaging.OutboxRelay;
import vyshmarket.orders.repo.OutboxRepository;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxRelayTest {

    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OutboxRelay relay = new OutboxRelay(outbox, rabbit, 10);

    private OutboxMessage message(int attempts) {
        return new OutboxMessage(UUID.randomUUID(), UUID.randomUUID(),
                "OrderCreated", "order.created", "{}", attempts);
    }

    private void brokerAnswers(Boolean ack) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, null));
            return null;
        }).when(rabbit).convertAndSend(anyString(), anyString(), anyString(),
                any(MessagePostProcessor.class), any(CorrelationData.class));
    }

    @Test
    void marksSentOnlyAfterBrokerConfirm() {
        OutboxMessage message = message(1);
        when(outbox.claimBatch(anyInt(), any(Duration.class))).thenReturn(List.of(message));
        brokerAnswers(true);

        relay.publishPending();

        verify(outbox).markSent(message.id());
        verify(outbox, never()).release(any());
    }

    @Test
    void releasesMessageWhenBrokerNacks() {
        OutboxMessage message = message(1);
        when(outbox.claimBatch(anyInt(), any(Duration.class))).thenReturn(List.of(message));
        brokerAnswers(false);

        relay.publishPending();

        verify(outbox).release(message.id());
        verify(outbox, never()).markSent(any());
    }

    @Test
    void releasesMessageWhenPublishThrows() {
        OutboxMessage message = message(1);
        when(outbox.claimBatch(anyInt(), any(Duration.class))).thenReturn(List.of(message));
        doThrow(new RuntimeException("broker down")).when(rabbit)
                .convertAndSend(anyString(), anyString(), anyString(),
                        any(MessagePostProcessor.class), any(CorrelationData.class));

        relay.publishPending();

        verify(outbox).release(message.id());
        verify(outbox, never()).markSent(any());
    }

    @Test
    void marksFailedAfterTooManyAttempts() {
        OutboxMessage message = message(10);
        when(outbox.claimBatch(anyInt(), any(Duration.class))).thenReturn(List.of(message));
        brokerAnswers(false);

        relay.publishPending();

        verify(outbox).markFailed(message.id());
        verify(outbox, never()).markSent(any());
    }
}