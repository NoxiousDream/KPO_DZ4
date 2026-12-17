package vyshmarket.payments;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import vyshmarket.payments.domain.Account;
import vyshmarket.payments.error.AccountAlreadyExistsException;
import vyshmarket.payments.error.ConcurrentUpdateException;
import vyshmarket.payments.error.NotFoundException;
import vyshmarket.payments.error.ValidationException;
import vyshmarket.payments.repo.AccountRepository;
import vyshmarket.payments.service.AccountService;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AccountServiceTest {

    private static final String USER = "u-1";

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);

    private AccountService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        // Транзакция не нужна: просто выполняем колбэк, чтобы проверить логику ретраев
        when(tx.execute(any())).thenAnswer(invocation ->
                ((TransactionCallback<Object>) invocation.getArgument(0))
                        .doInTransaction(mock(TransactionStatus.class)));
        service = new AccountService(accounts, tx);
    }

    @Test
    void createsAccountWithZeroBalance() {
        when(accounts.insertIfAbsent(USER)).thenReturn(true);
        when(accounts.find(USER)).thenReturn(Optional.of(new Account(USER, new BigDecimal("0.00"), 0)));

        Account account = service.createAccount(USER);

        assertEquals(0, account.balance().compareTo(BigDecimal.ZERO));
        assertEquals(0, account.version());
    }

    @Test
    void duplicateAccountIsRejected() {
        when(accounts.insertIfAbsent(USER)).thenReturn(false);

        assertThrows(AccountAlreadyExistsException.class, () -> service.createAccount(USER));
        verify(accounts, never()).find(USER);
    }

    @Test
    void depositSucceedsOnFirstAttempt() {
        when(accounts.find(USER)).thenReturn(Optional.of(new Account(USER, new BigDecimal("100.00"), 3)));
        when(accounts.compareAndSetBalance(eq(USER), eq(3L), any())).thenReturn(1);

        Account result = service.deposit(USER, new BigDecimal("100.00"));

        assertEquals(new BigDecimal("200.00"), result.balance());
        assertEquals(4, result.version());
        verify(accounts, times(1)).compareAndSetBalance(eq(USER), anyLong(), any());
    }

    @Test
    void depositRetriesWhenVersionChanged() {
        // первая попытка sees version=3, но конкурент уже сделал version=4
        when(accounts.find(USER)).thenReturn(
                Optional.of(new Account(USER, new BigDecimal("100.00"), 3)),
                Optional.of(new Account(USER, new BigDecimal("150.00"), 4)));
        when(accounts.compareAndSetBalance(eq(USER), eq(3L), any())).thenReturn(0);
        when(accounts.compareAndSetBalance(eq(USER), eq(4L), any())).thenReturn(1);

        Account result = service.deposit(USER, new BigDecimal("100.00"));

        assertEquals(new BigDecimal("250.00"), result.balance());
        assertEquals(5, result.version());
        verify(accounts, times(2)).compareAndSetBalance(eq(USER), anyLong(), any());
    }

    @Test
    void depositGivesUpAfterMaxAttempts() {
        when(accounts.find(USER)).thenReturn(Optional.of(new Account(USER, new BigDecimal("100.00"), 3)));
        when(accounts.compareAndSetBalance(eq(USER), anyLong(), any())).thenReturn(0);

        assertThrows(ConcurrentUpdateException.class, () -> service.deposit(USER, new BigDecimal("100.00")));
        verify(accounts, times(10)).compareAndSetBalance(eq(USER), anyLong(), any());
    }

    @Test
    void depositRejectsNonPositiveAmount() {
        assertThrows(ValidationException.class, () -> service.deposit(USER, new BigDecimal("0")));
        assertThrows(ValidationException.class, () -> service.deposit(USER, new BigDecimal("-5")));
        verify(accounts, never()).compareAndSetBalance(any(), anyLong(), any());
    }

    @Test
    void depositOnMissingAccountIsReported() {
        when(accounts.find(USER)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.deposit(USER, new BigDecimal("100.00")));
    }
}