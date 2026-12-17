package vyshmarket.orders.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vyshmarket.orders.config.RabbitTopology;
import vyshmarket.orders.repo.OutboxRepository;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Публикует Outbox в брокер.
 * SENT ставится ТОЛЬКО после publisher confirm — иначе событие осталось бы
 * помеченным отправленным, не доехав до брокера.
 * Сетевой вызов происходит ВНЕ транзакции БД.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH_SIZE = 50;
    private static final Duration LOCK = Duration.ofSeconds(30);
    private static final long CONFIRM_TIMEOUT_SECONDS = 5;

    private final OutboxRepository outbox;
    private final RabbitTemplate rabbit;
    private final int maxAttempts;

    public OutboxRelay(OutboxRepository outbox,
                       RabbitTemplate rabbit,
                       @Value("${outbox.max-attempts:1000}") int maxAttempts) {
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.maxAttempts = maxAttempts;
    }

    @Scheduled(fixedDelayString = "${outbox.poll-interval-ms:500}")
    public void publishPending() {
        List<OutboxMessage> batch = outbox.claimBatch(BATCH_SIZE, LOCK);
        for (OutboxMessage message : batch) {
            publishOne(message);
        }
    }

    private void publishOne(OutboxMessage message) {
        try {
            CorrelationData correlation = new CorrelationData(message.id().toString());

            rabbit.convertAndSend(
                    RabbitTopology.ORDERS_EXCHANGE,
                    message.routingKey(),
                    message.payload(),
                    amqp -> {
                        amqp.getMessageProperties().setMessageId(message.id().toString());
                        amqp.getMessageProperties().setContentType("application/json");
                        amqp.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        amqp.getMessageProperties().setHeader("eventType", message.eventType());
                        return amqp;
                    },
                    correlation);

            CorrelationData.Confirm confirm = correlation.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            if (confirm != null && confirm.isAck()) {
                outbox.markSent(message.id());
                log.debug("Outbox {} отправлен ({})", message.id(), message.eventType());
            } else {
                retryOrFail(message, "брокер ответил nack");
            }
        } catch (Exception ex) {
            retryOrFail(message, ex.getMessage());
        }
    }

    private void retryOrFail(OutboxMessage message, String reason) {
        if (message.attempts() >= maxAttempts) {
            outbox.markFailed(message.id());
            log.error("Outbox {} помечен FAILED после {} попыток: {}", message.id(), message.attempts(), reason);
        } else {
            outbox.release(message.id());
            log.warn("Outbox {} не отправлен (попытка {}): {}", message.id(), message.attempts(), reason);
        }
    }
}