package vyshmarket.payments.repo;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import vyshmarket.payments.domain.Account;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@Repository
public class AccountRepository {

    private static final RowMapper<Account> MAPPER = (rs, i) -> new Account(
            rs.getString("user_id"),
            rs.getBigDecimal("balance"),
            rs.getLong("version"));

    private final NamedParameterJdbcTemplate jdbc;

    public AccountRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Account> find(String userId) {
        List<Account> rows = jdbc.query(
                "SELECT user_id, balance, version FROM accounts WHERE user_id = :userId",
                new MapSqlParameterSource("userId", userId),
                MAPPER);
        return rows.stream().findFirst();
    }

    /** Идемпотентное создание: 0 строк = счёт уже был. */
    public boolean insertIfAbsent(String userId) {
        int inserted = jdbc.update("""
                INSERT INTO accounts (user_id, balance, version)
                VALUES (:userId, 0, 0)
                ON CONFLICT (user_id) DO NOTHING
                """, new MapSqlParameterSource("userId", userId));
        return inserted == 1;
    }

    /**
     * Compare-And-Swap над балансом.
     * Условие version = :expectedVersion проверяется самой БД внутри UPDATE,
     * поэтому «прочитал-посчитал-записал» не может потерять чужое изменение.
     *
     * @return 1 — обновили; 0 — версия уехала, нужен ретрай на свежих данных
     */
    public int compareAndSetBalance(String userId, long expectedVersion, BigDecimal newBalance) {
        return jdbc.update("""
                UPDATE accounts
                   SET balance    = :newBalance,
                       version    = version + 1,
                       updated_at = now()
                 WHERE user_id = :userId
                   AND version = :expectedVersion
                """,
                new MapSqlParameterSource()
                        .addValue("userId", userId)
                        .addValue("newBalance", newBalance)
                        .addValue("expectedVersion", expectedVersion));
    }
}