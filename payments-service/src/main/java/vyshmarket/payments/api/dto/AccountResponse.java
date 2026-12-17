package vyshmarket.payments.api.dto;

import vyshmarket.payments.domain.Account;

import java.math.BigDecimal;

public record AccountResponse(String userId, BigDecimal balance, long version) {

    public static AccountResponse from(Account account) {
        return new AccountResponse(account.userId(), account.balance(), account.version());
    }
}