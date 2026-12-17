package vyshmarket.payments.domain;

import java.math.BigDecimal;

/**
 * Счёт пользователя.
 * version — счётчик оптимистичной блокировки: именно он делает CAS возможным.
 */
public record Account(String userId, BigDecimal balance, long version) {
}