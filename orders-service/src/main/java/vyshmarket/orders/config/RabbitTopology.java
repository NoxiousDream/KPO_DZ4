package vyshmarket.orders.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Топология — общий контракт инфраструктуры.
 * Объявления идемпотентны: сервисы стартуют в любом порядке и не теряют сообщения
 * из-за ещё не созданной очереди.
 */
@Configuration
public class RabbitTopology {

    public static final String ORDERS_EXCHANGE = "market.orders";
    public static final String PAYMENTS_EXCHANGE = "market.payments";
    public static final String DLX = "market.dlx";

    public static final String ORDER_CREATED_QUEUE = "payments.order-created";
    public static final String ORDER_CREATED_DLQ = "payments.order-created.dlq";
    public static final String PAYMENT_EVENTS_QUEUE = "orders.payment-events";
    public static final String PAYMENT_EVENTS_DLQ = "orders.payment-events.dlq";

    public static final String RK_ORDER_CREATED = "order.created";

    @Bean
    TopicExchange ordersExchange() {
        return new TopicExchange(ORDERS_EXCHANGE, true, false);
    }

    @Bean
    TopicExchange paymentsExchange() {
        return new TopicExchange(PAYMENTS_EXCHANGE, true, false);
    }

    @Bean
    DirectExchange deadLetterExchange() {
        return new DirectExchange(DLX, true, false);
    }

    @Bean
    Queue orderCreatedQueue() {
        return QueueBuilder.durable(ORDER_CREATED_QUEUE)
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey(ORDER_CREATED_DLQ)
                .build();
    }

    @Bean
    Queue orderCreatedDlq() {
        return QueueBuilder.durable(ORDER_CREATED_DLQ).build();
    }

    @Bean
    Queue paymentEventsQueue() {
        return QueueBuilder.durable(PAYMENT_EVENTS_QUEUE)
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey(PAYMENT_EVENTS_DLQ)
                .build();
    }

    @Bean
    Queue paymentEventsDlq() {
        return QueueBuilder.durable(PAYMENT_EVENTS_DLQ).build();
    }

    @Bean
    Binding orderCreatedBinding() {
        return BindingBuilder.bind(orderCreatedQueue()).to(ordersExchange()).with(RK_ORDER_CREATED);
    }

    @Bean
    Binding paymentEventsBinding() {
        return BindingBuilder.bind(paymentEventsQueue()).to(paymentsExchange()).with("payment.#");
    }

    @Bean
    Binding orderCreatedDlqBinding() {
        return BindingBuilder.bind(orderCreatedDlq()).to(deadLetterExchange()).with(ORDER_CREATED_DLQ);
    }

    @Bean
    Binding paymentEventsDlqBinding() {
        return BindingBuilder.bind(paymentEventsDlq()).to(deadLetterExchange()).with(PAYMENT_EVENTS_DLQ);
    }
}