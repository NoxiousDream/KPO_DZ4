package vyshmarket.orders.repo;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.UUID;

/**
 * Transactional Inbox на стороне Orders.
 * Вставка идёт в одной транзакции со сменой статуса заказа.
 */
@Repository
public class InboxRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public InboxRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return true — событие новое; false — дубль доставки, обрабатывать не нужно
     */
    public boolean insertIfAbsent(UUID messageId, String eventType) {
        int inserted = jdbc.update("""
                INSERT INTO inbox (message_id, event_type, received_at)
                VALUES (:messageId, :eventType, now())
                ON CONFLICT (message_id) DO NOTHING
                """,
                new MapSqlParameterSource()
                        .addValue("messageId", messageId)
                        .addValue("eventType", eventType));
        return inserted == 1;
    }
}