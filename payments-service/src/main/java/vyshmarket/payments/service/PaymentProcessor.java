package vyshmarket.payments.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vyshmarket.payments.config.RabbitTopology;
import vyshmarket.payments.domain.Account;
import vyshmarket.payments.domain.Payment;
import vyshmarket.payments.domain.PaymentStatus;
import vyshmarket.payments.error.ConcurrentUpdateException;
import vyshmarket.payments.messaging.OrderCreatedEvent;
import vyshmarket.payments.messaging.OutboxMessage;
import vyshmarket.payments.messaging.PaymentEvent;
import vyshmarket.payments.repo.AccountRepository;
import vyshmarket.payments.repo.InboxRepository;
import vyshmarket.payments.repo.OutboxRepository;
import vyshmarket.payments.repo.PaymentRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Обработка OrderCreated.
 *
 * Атомарная единица работы = ОДНА транзакция:
 *   inbox + списание (CAS) + payments + outbox.
 *
 * Если процесс упадёт в середине — откатится ВСЁ, включая запись в inbox,
 * и повторная доставка обработается как впервые. Если упадёт после коммита,
 * но до ack — повторная доставка упрётся в inbox и деньги не спишутся второй раз.
 */
@Service
public class PaymentProcessor {

    private static final Logger log = LoggerFactory.getLogger(PaymentProcessor.class);
    private static final int MAX_CAS_ATTEMPTS = 5;

    private final InboxRepository inbox;
    private final PaymentRepository payments;
    private final AccountRepository accounts;
    private final OutboxRepository outbox;
    private final ObjectMapper objectMapper;

    public PaymentProcessor(InboxRepository inbox,
                            PaymentRepository payments,
                            AccountRepository accounts,
                            OutboxRepository outbox,
                            ObjectMapper objectMapper) {
        this.inbox = inbox;
        this.payments = payments;
        this.accounts = accounts;
        this.outbox = outbox;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void process(OrderCreatedEvent event) {
        // Слой 1: дедупликация доставки
        if (!inbox.insertIfAbsent(event.messageId(), event.eventType())) {
            log.info("Дубль доставки messageId={} — деньги не трогаем", event.messageId());
            return;
        }

        // Слой 2: дедупликация бизнес-операции (другое сообщение по тому же заказу)
        if (payments.findByOrderId(event.orderId()).isPresent()) {
            log.info("Заказ {} уже обработан — повторное списание запрещено", event.orderId());
            return;
        }

        // Слой 3: атомарное списание
        String failureReason = tryDebit(event.userId(), event.amount());

        UUID paymentId = UUID.randomUUID();
        Instant now = Instant.now();
        PaymentStatus status = failureReason == null ? PaymentStatus.SUCCEEDED : PaymentStatus.FAILED;

        payments.insert(new Payment(paymentId, event.orderId(), event.userId(),
                event.amount(), status, failureReason, now));

        PaymentEvent paymentEvent = status == PaymentStatus.SUCCEEDED
                ? PaymentEvent.succeeded(UUID.randomUUID(), event.orderId(), event.userId(),
                event.amount(), paymentId, now)
                : PaymentEvent.failed(UUID.randomUUID(), event.orderId(), event.userId(),
                event.amount(), paymentId, failureReason, now);

        String routingKey = status == PaymentStatus.SUCCEEDED ? "payment.succeeded" : "payment.failed";

        outbox.insert(new OutboxMessage(paymentEvent.messageId(), event.orderId(),
                paymentEvent.eventType(), routingKey, toJson(paymentEvent), 0));

        log.info("Заказ {}: {} (paymentId={})", event.orderId(), status, paymentId);
    }

    /**
     * Списание через CAS внутри текущей транзакции.
     * Изоляция READ COMMITTED: повторное чтение видит свежий закоммиченный баланс,
     * поэтому ретраи имеют смысл.
     *
     * @return null — списали; иначе код причины отказа
     */
    private String tryDebit(String userId, BigDecimal amount) {
        if (accounts.find(userId).isEmpty()) {
            return "ACCOUNT_NOT_FOUND";
        }

        for (int attempt = 1; attempt <= MAX_CAS_ATTEMPTS; attempt++) {
            Account current = accounts.find(userId)
                    .orElseThrow(() -> new IllegalStateException("Счёт исчез во время оплаты: " + userId));

            if (current.balance().compareTo(amount) < 0) {
                return "INSUFFICIENT_FUNDS";
            }

            BigDecimal newBalance = current.balance().subtract(amount);
            int rows = accounts.compareAndSetBalance(userId, current.version(), newBalance);
            if (rows == 1) {
                return null;
            }
            log.debug("CAS-конфликт по счёту {} (попытка {}), повторяем", userId, attempt);
        }

        // Бросаем — транзакция откатится целиком, сообщение будет обработано заново
        throw new ConcurrentUpdateException(
                "Не удалось списать " + amount + " со счёта " + userId + " за " + MAX_CAS_ATTEMPTS + " попыток");
    }

    private String toJson(PaymentEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Не удалось сериализовать платёжное событие", e);
        }
    }
}