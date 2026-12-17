package vyshmarket.orders.repo;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;
import vyshmarket.orders.domain.Order;
import vyshmarket.orders.domain.OrderStatus;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OrderRepository {

    private static final RowMapper<Order> MAPPER = (rs, i) -> new Order(
            rs.getObject("id", UUID.class),
            rs.getString("user_id"),
            rs.getBigDecimal("amount"),
            rs.getString("description"),
            OrderStatus.valueOf(rs.getString("status")),
            rs.getString("failure_reason"),
            rs.getObject("payment_id", UUID.class),
            rs.getTimestamp("created_at").toInstant());

    private static final String COLUMNS =
            "id, user_id, amount, description, status, failure_reason, payment_id, created_at";

    private final NamedParameterJdbcTemplate jdbc;

    public OrderRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Order order) {
        SqlParameterSource params = new MapSqlParameterSource()
                .addValue("id", order.id())
                .addValue("userId", order.userId())
                .addValue("amount", order.amount())
                .addValue("description", order.description(), Types.VARCHAR)
                .addValue("status", order.status().name())
                .addValue("failureReason", order.failureReason(), Types.VARCHAR)
                .addValue("paymentId", order.paymentId(), Types.OTHER)
                .addValue("createdAt", Timestamp.from(order.createdAt()));

        jdbc.update("""
                INSERT INTO orders (id, user_id, amount, description, status,
                                    failure_reason, payment_id, created_at, updated_at)
                VALUES (:id, :userId, :amount, :description, :status,
                        :failureReason, :paymentId, :createdAt, :createdAt)
                """, params);
    }

    public Optional<Order> findById(UUID id) {
        return jdbc.query("SELECT " + COLUMNS + " FROM orders WHERE id = :id",
                        new MapSqlParameterSource("id", id), MAPPER)
                .stream().findFirst();
    }

    public List<Order> findByUser(String userId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM orders WHERE user_id = :userId ORDER BY created_at DESC",
                new MapSqlParameterSource("userId", userId), MAPPER);
    }

    /**
     * Условный апдейт: статус меняется ТОЛЬКО из PENDING_PAYMENT.
     * 0 строк = заказ уже в терминальном состоянии (или отсутствует) — трогать не нужно.
     */
    public int markPaid(UUID orderId, UUID paymentId) {
        return jdbc.update("""
                UPDATE orders
                   SET status = 'PAID',
                       payment_id = :paymentId,
                       failure_reason = NULL,
                       updated_at = now()
                 WHERE id = :orderId
                   AND status = 'PENDING_PAYMENT'
                """,
                new MapSqlParameterSource()
                        .addValue("orderId", orderId)
                        .addValue("paymentId", paymentId));
    }

    public int markPaymentFailed(UUID orderId, UUID paymentId, String reason) {
        return jdbc.update("""
                UPDATE orders
                   SET status = 'PAYMENT_FAILED',
                       payment_id = :paymentId,
                       failure_reason = :reason,
                       updated_at = now()
                 WHERE id = :orderId
                   AND status = 'PENDING_PAYMENT'
                """,
                new MapSqlParameterSource()
                        .addValue("orderId", orderId)
                        .addValue("paymentId", paymentId)
                        .addValue("reason", reason, Types.VARCHAR));
    }
}