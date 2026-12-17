package vyshmarket.orders.domain;

public enum OrderStatus {
    /** Заказ создан, оплата ещё не подтверждена. */
    PENDING_PAYMENT,
    PAID,
    PAYMENT_FAILED
}