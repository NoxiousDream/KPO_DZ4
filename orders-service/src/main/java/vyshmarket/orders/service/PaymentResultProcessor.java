package vyshmarket.orders.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vyshmarket.orders.domain.Order;
import vyshmarket.orders.messaging.PaymentEvent;
import vyshmarket.orders.repo.InboxRepository;
import vyshmarket.orders.repo.OrderRepository;

/**
 * Обработка PaymentSucceeded / PaymentFailed.
 *
 * Одна транзакция: inbox + смена статуса.
 * Падение до коммита → откат целиком, событие придёт снова и обработается впервые.
 * Падение после коммита, но до ack → повторная доставка упрётся в inbox.
 */
@Service
public class PaymentResultProcessor {

    private static final Logger log = LoggerFactory.getLogger(PaymentResultProcessor.class);

    private final InboxRepository inbox;
    private final OrderRepository orders;

    public PaymentResultProcessor(InboxRepository inbox, OrderRepository orders) {
        this.inbox = inbox;
        this.orders = orders;
    }

    @Transactional
    public void process(PaymentEvent event) {
        // Слой 1: дедупликация доставки
        if (!inbox.insertIfAbsent(event.messageId(), event.eventType())) {
            log.info("Дубль доставки messageId={} — статус заказа не трогаем", event.messageId());
            return;
        }

        Order order = orders.findById(event.orderId())
                .orElseThrow(() -> new IllegalStateException(
                        "Заказ " + event.orderId() + " не найден для платёжного события " + event.messageId()));

        // Слой 2: терминальное состояние не перетирается
        int updated;
        if ("PaymentSucceeded".equals(event.eventType())) {
            updated = orders.markPaid(order.id(), event.paymentId());
        } else if ("PaymentFailed".equals(event.eventType())) {
            updated = orders.markPaymentFailed(order.id(), event.paymentId(), event.reason());
        } else {
            throw new IllegalStateException("Неизвестный тип платёжного события: " + event.eventType());
        }

        if (updated == 0) {
            log.info("Заказ {} уже в состоянии {} — событие проигнорировано", order.id(), order.status());
        } else {
            log.info("Заказ {} → {} ({})", order.id(), event.eventType(), event.reason());
        }
    }
}