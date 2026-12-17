package vyshmarket.payments.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import vyshmarket.payments.config.RabbitTopology;
import vyshmarket.payments.service.PaymentProcessor;

import java.nio.charset.StandardCharsets;

/**
 *_ack-after-commit: Spring подтверждает сообщение только после успешного
 * возврата метода, то есть после коммита транзакции процессора.
 * Исключение → retry (3 попытки) → DLQ, очередь не блокируется.
 */
@Component
public class OrderCreatedListener {

    private static final Logger log = LoggerFactory.getLogger(OrderCreatedListener.class);

    private final ObjectMapper objectMapper;
    private final PaymentProcessor processor;

    public OrderCreatedListener(ObjectMapper objectMapper, PaymentProcessor processor) {
        this.objectMapper = objectMapper;
        this.processor = processor;
    }

    @RabbitListener(queues = RabbitTopology.ORDER_CREATED_QUEUE)
    public void onOrderCreated(Message message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);

        OrderCreatedEvent event;
        try {
            event = objectMapper.readValue(body, OrderCreatedEvent.class);
        } catch (JsonProcessingException e) {
            log.error("Некорректное событие, отправляем в DLQ: {}", body);
            throw new AmqpRejectAndDontRequeueException("Не удалось разобрать OrderCreated", e);
        }

        processor.process(event);
    }
}