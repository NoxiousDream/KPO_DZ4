package vyshmarket.payments.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vyshmarket.payments.domain.Account;
import vyshmarket.payments.error.AccountAlreadyExistsException;
import vyshmarket.payments.error.ConcurrentUpdateException;
import vyshmarket.payments.error.NotFoundException;
import vyshmarket.payments.error.ValidationException;
import vyshmarket.payments.repo.AccountRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Синхронные сценарии счёта.
 *
 * Пополнение = цикл CAS, каждая попытка в СВОЕЙ транзакции:
 * если бы весь цикл был в одной транзакции, повторное чтение внутри неё
 * не увидело бы чужой коммит и ретраи крутились бы вхолостую.
 */
@Service
public class AccountService {

    private static final Logger log = LoggerFactory.getLogger(AccountService.class);
    private static final int MAX_CAS_ATTEMPTS = 10;
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000000.00");

    private final AccountRepository accounts;
    private final TransactionTemplate tx;

    public AccountService(AccountRepository accounts, TransactionTemplate tx) {
        this.accounts = accounts;
        this.tx = tx;
    }

    public Account createAccount(String userId) {
        String id = requireUserId(userId);
        if (!accounts.insertIfAbsent(id)) {
            throw new AccountAlreadyExistsException("Счёт пользователя " + id + " уже существует");
        }
        return accounts.find(id)
                .orElseThrow(() -> new NotFoundException("Счёт пользователя " + id + " не найден"));
    }

    public Account getAccount(String userId) {
        String id = requireUserId(userId);
        return accounts.find(id)
                .orElseThrow(() -> new NotFoundException("Счёт пользователя " + id + " не найден"));
    }

    public Account deposit(String userId, BigDecimal amount) {
        String id = requireUserId(userId);
        BigDecimal value = validateAmount(amount);

        for (int attempt = 1; attempt <= MAX_CAS_ATTEMPTS; attempt++) {
            Account updated = tx.execute(status -> {
                Account current = accounts.find(id)
                        .orElseThrow(() -> new NotFoundException("Счёт пользователя " + id + " не найден"));

                BigDecimal newBalance = current.balance().add(value);
                int rows = accounts.compareAndSetBalance(id, current.version(), newBalance);
                if (rows == 0) {
                    return null;                       // конкурент успел раньше — повторяем
                }
                return new Account(id, newBalance, current.version() + 1);
            });

            if (updated != null) {
                log.debug("Пополнение {} на {} удалось с попытки {}", id, value, attempt);
                return updated;
            }
            sleepBackoff(attempt);
        }

        throw new ConcurrentUpdateException(
                "Не удалось пополнить счёт " + id + " за " + MAX_CAS_ATTEMPTS
                        + " попыток: слишком много параллельных операций");
    }

    private static void sleepBackoff(int attempt) {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextInt(1, 6) * (long) attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ConcurrentUpdateException("Пополнение прервано");
        }
    }

    private static String requireUserId(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new ValidationException("Заголовок X-User-Id обязателен");
        }
        return userId.trim();
    }

    private static BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null) {
            throw new ValidationException("Не указана сумма пополнения");
        }
        if (amount.signum() <= 0) {
            throw new ValidationException("Сумма должна быть больше нуля");
        }
        if (amount.scale() > 2) {
            throw new ValidationException("Не больше двух знаков после запятой");
        }
        if (amount.compareTo(MAX_AMOUNT) > 0) {
            throw new ValidationException("Сумма слишком большая");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}