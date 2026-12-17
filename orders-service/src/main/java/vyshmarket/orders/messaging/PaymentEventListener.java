package vyshmarket.orders.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import vyshmarket.orders.config.RabbitTopology;
import vyshmarket.orders.service.PaymentResultProcessor;

import java.nio.charset.StandardCharsets;

/**
 * Один листенер на обе очереди-события: payment.succeeded и payment.failed
 * связаны с orders.payment-events через binding payment.#
 *
 * ack-after-commit: Spring подтверждает сообщение после успешного возврата метода,
 * то есть после коммита транзакции процессора.
 */
@Component
public class PaymentEventListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventListener.class);

    private final ObjectMapper objectMapper;
    private final PaymentResultProcessor processor;

    public PaymentEventListener(ObjectMapper objectMapper, PaymentResultProcessor processor) {
        this.objectMapper = objectMapper;
        this.processor = processor;
    }

    @RabbitListener(queues = RabbitTopology.PAYMENT_EVENTS_QUEUE)
    public void onPaymentEvent(Message message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);

        PaymentEvent event;
        try {
            event = objectMapper.readValue(body, PaymentEvent.class);
        } catch (JsonProcessingException e) {
            log.error("Некорректное платёжное событие, отправляем в DLQ: {}", body);
            throw new AmqpRejectAndDontRequeueException("Не удалось разобрать PaymentEvent", e);
        }

        processor.process(event);
    }
}