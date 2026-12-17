package vyshmarket.payments.repo;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import vyshmarket.payments.messaging.OutboxMessage;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public class OutboxRepository {

    private static final RowMapper<OutboxMessage> MAPPER = (rs, i) -> new OutboxMessage(
            rs.getObject("id", UUID.class),
            rs.getObject("aggregate_id", UUID.class),
            rs.getString("event_type"),
            rs.getString("routing_key"),
            rs.getString("payload"),
            rs.getInt("attempts"));

    private final NamedParameterJdbcTemplate jdbc;

    public OutboxRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Вызывается внутри той же транзакции, что и вставка заказа. */
    public void insert(OutboxMessage message) {
        jdbc.update("""
                INSERT INTO outbox (id, aggregate_id, event_type, routing_key, payload, status, created_at)
                VALUES (:id, :aggregateId, :eventType, :routingKey, :payload, 'NEW', now())
                """,
                new MapSqlParameterSource()
                        .addValue("id", message.id())
                        .addValue("aggregateId", message.aggregateId())
                        .addValue("eventType", message.eventType())
                        .addValue("routingKey", message.routingKey())
                        .addValue("payload", message.payload()));
    }

    /**
     * Забираем пачку под блокировкой строк.
     * SKIP LOCKED — второй инстанс сервиса не возьмёт те же строки.
     * Зависшие SENDING (процесс упал между claim и confirm) поднимаем по истечении лока.
     */
    @Transactional
    public List<OutboxMessage> claimBatch(int limit, Duration lock) {
        List<OutboxMessage> batch = jdbc.query("""
                SELECT id, aggregate_id, event_type, routing_key, payload, attempts
                  FROM outbox
                 WHERE status = 'NEW'
                    OR (status = 'SENDING' AND locked_until < now())
                 ORDER BY created_at
                 LIMIT :limit
                 FOR UPDATE SKIP LOCKED
                """, new MapSqlParameterSource("limit", limit), MAPPER);

        Timestamp lockedUntil = Timestamp.from(Instant.now().plus(lock));
        for (OutboxMessage message : batch) {
            jdbc.update("""
                    UPDATE outbox
                       SET status = 'SENDING',
                           attempts = attempts + 1,
                           locked_until = :lockedUntil
                     WHERE id = :id
                    """, new MapSqlParameterSource()
                    .addValue("id", message.id())
                    .addValue("lockedUntil", lockedUntil));
        }
        return batch;
    }

    public void markSent(UUID id) {
        jdbc.update("UPDATE outbox SET status = 'SENT', published_at = now(), locked_until = NULL WHERE id = :id",
                new MapSqlParameterSource("id", id));
    }

    /** Возвращаем в очередь на следующую итерацию. */
    public void release(UUID id) {
        jdbc.update("UPDATE outbox SET status = 'NEW', locked_until = NULL WHERE id = :id",
                new MapSqlParameterSource("id", id));
    }

    public void markFailed(UUID id) {
        jdbc.update("UPDATE outbox SET status = 'FAILED', locked_until = NULL WHERE id = :id",
                new MapSqlParameterSource("id", id));
    }
}